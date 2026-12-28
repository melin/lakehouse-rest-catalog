package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.StorageDtos.GcpStorageConfigInfo;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import io.github.melin.lakehouse.rest.support.StorageConfigs;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import io.github.melin.lakehouse.rest.support.StorageAuthentication;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * GCS 的『真签发』：用服务端现有的访问令牌换一个「只能碰这张表」的令牌。
 *
 * <p>服务账号密钥和 GKE 元数据令牌都需经过 Google STS 收窄。
 * 缺失授权或交换失败时，显式配置不得回落到客户端的环境身份。
 *
 * <p><b>没有续期落点。</b>GCS 的 FileIO 不会自己再换一次票（设计 §9.4），
 * 所以票到期后长作业会开始 401/403，而「把 TTL 调大」被 3600 卡死。
 */
@Component
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class GcsDownscopedCredentialProvider implements CredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(GcsDownscopedCredentialProvider.class);

    /** downscoped token 的平台上限：1 小时。 */
    static final long MAX_TTL_SECONDS = 3600L;

    /** 低于这个值时交换没有意义（一次 loadTable 就可能跑完），按它兜底。 */
    static final long MIN_TTL_SECONDS = 60L;

    static final String KEY_TOKEN = "gcs.oauth2.token";
    static final String KEY_EXPIRES = "gcs.oauth2.token-expires-at";

    /** 令牌交换端点；私有化部署会把它代理掉，但那是部署级事实，不走 catalog。 */
    static final String DEFAULT_STS_ENDPOINT = "https://sts.googleapis.com";

    private final RestServerProperties properties;

    private final CredentialCipher cipher;

    private final GcsServiceAccountTokenSource tokenSource;

    private final GcsDownscopeClient client;

    private final CloudWorkloadIdentity workload;

    public GcsDownscopedCredentialProvider(RestServerProperties properties, CredentialCipher cipher,
            GcsServiceAccountTokenSource tokenSource, GcsDownscopeClient client) {
        this(properties, cipher, tokenSource, client, new CloudWorkloadIdentity());
    }

    @Override
    public String name() {
        return VendedStorageCredential.PROVIDER_GCS_DOWNSCOPE;
    }

    @Override
    public Optional<VendedStorageCredential> vend(CredentialContext context) {
        if (!(context.storage() instanceof GcpStorageConfigInfo gcs)) {
            return Optional.empty();
        }
        StorageConfigs.StorageSecrets serviceAccount = StorageConfigs.secrets(gcs, cipher);
        boolean platform = StorageAuthentication.workload(gcs);
        if (!platform && (serviceAccount == null || serviceAccount.secret() == null
                || serviceAccount.secret().isBlank())) {
            // 没有服务账号 = 这个 catalog 没要求服务端签票。退回「引擎用自己的 ADC」
            // 那一档，不是失败：绝大多数 GKE 部署就是靠 Workload Identity 直连的。
            return Optional.empty();
        }
        List<CredentialScope> scopes = context.scopes();
        if (scopes.isEmpty()) {
            log.warn("cannot derive a GCS scope from {} for {}; refusing to exchange an"
                    + " unbound token", context.scopePaths(), context.scopeId());
            return Optional.empty();
        }
        String options;
        try {
            options = GcsBoundary.json(scopes, context.allowWrite());
        } catch (IllegalArgumentException tooMany) {
            // 超过 10 条规则时 STS 会拒整份 boundary；在本地拒掉，日志里说清楚
            log.warn("{} spans {} locations, more than the {} rules a GCS credential access"
                            + " boundary accepts; not vending a downscoped token",
                    context.scopeId(), scopes.size(), GcsBoundary.MAX_RULES);
            return Optional.empty();
        }
        long ttl = clamp(properties.getCredential().getTtlSeconds());
        if (ttl != properties.getCredential().getTtlSeconds()) {
            log.info("clamped the GCS token lifetime from {}s to {}s for {} (downscoped tokens"
                            + " live at most {}s)",
                    properties.getCredential().getTtlSeconds(), ttl, context.scopeId(),
                    MAX_TTL_SECONDS);
        }
        if (scopes.stream().anyMatch(CredentialScope::bucketRoot)) {
            log.warn("{} sits at a bucket root; the GCS boundary can only cover the whole"
                    + " bucket: {}", context.scopeId(), scopes);
        }
        String source = platform ? workload.gke() : tokenSource.accessToken(serviceAccount.secret());
        GcsDownscopedToken token = client.downscope(new GcsDownscopeRequest(
                source, options, DEFAULT_STS_ENDPOINT));

        if (platform && (source.equals(token.accessToken()) || token.accessToken().isBlank()
                || token.expiresAt() == null || !token.expiresAt().isAfter(Instant.now()))) {
            throw CloudWorkloadIdentity.unavailable();
        }
        Map<String, String> keys = new LinkedHashMap<>();
        if (gcs.gcsServiceAccount() != null && !gcs.gcsServiceAccount().isBlank()) {
            // 定位信息照发：引擎要知道这是哪个服务账号在访问（它决定配额与审计归属）
            keys.put("gcs.service-account", gcs.gcsServiceAccount());
        }
        keys.put(KEY_TOKEN, token.accessToken());
        long expiresAt = expiresAt(token, ttl);
        keys.put(KEY_EXPIRES, Long.toString(expiresAt));

        long ttlSeconds = Math.max(1L, (expiresAt - System.currentTimeMillis()) / 1000L);
        log.info("vended provider={} credentials for {} (source token downscoped to {} rule(s),"
                        + " expiresIn={}s)",
                name(), context.scopeId(), scopes.size(), ttlSeconds);
        return Optional.of(new VendedStorageCredential(keys, ttlSeconds,
                gcs.storageType(), VendedStorageCredential.SOURCE_GCS_DOWNSCOPED, name(),
                expiresAt));
    }

    /**
     * 到期时刻：云给的就用它，没给就按 TTL 算。
     *
     * <p>两者都不能省：{@code gcs.oauth2.token-expires-at} 是发给引擎的**事实**，
     * 而 {@link VendedStorageCredential#expireTimeInMs()} 决定缓存复用窗口与
     * 「能不能续期」的判断。缺一个就会出现「票写着一小时后过期、缓存却当成两小时」。
     */
    private static long expiresAt(GcsDownscopedToken token, long ttl) {
        return token.expiresAt() != null
                ? token.expiresAt().toEpochMilli()
                : Instant.now().plus(Duration.ofSeconds(ttl)).toEpochMilli();
    }

    static long clamp(long requested) {
        return Math.min(MAX_TTL_SECONDS, Math.max(MIN_TTL_SECONDS, requested));
    }
}
