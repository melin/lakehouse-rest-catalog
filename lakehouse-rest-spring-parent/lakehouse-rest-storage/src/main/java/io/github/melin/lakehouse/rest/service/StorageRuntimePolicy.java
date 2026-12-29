package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.support.StorageConfigs;
import io.github.melin.lakehouse.rest.support.StorageAuthentication;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.CredentialManagerType;
import io.github.melin.lakehouse.rest.support.FileIoType;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 存储相关配置的解析与自检：把 {@code lakehouse.rest.storage.*}、
 * {@code lakehouse.rest.credential-manager.type}、{@code lakehouse.rest.file-io.type}
 * 解析成可直接使用的对象，并在启动时把非法取值挡下来。
 *
 * <p><b>为什么集中在一处。</b>这些配置项分散在四处，但它们的错误形态是同一种：
 * 取值非法、引用了不存在的实现。若在每个使用点各自解析，非法配置只会在
 * 第一次真的走到那条路径时才暴露，而「第一次走到」在生产环境里可能是上线后
 * 某个低频操作。放在启动路径上解析一次，问题在服务起不来的时候就暴露。
 *
 * <p>顺带把生效值打进日志：配置项有默认值，光看配置文件看不出实际用的是哪个。
 * 排查「明明配了却不生效」时，第一件事就是确认生效值。
 */
@Component
public class StorageRuntimePolicy {

    private static final Logger log = LoggerFactory.getLogger(StorageRuntimePolicy.class);

    private final FileIoType fileIo;
    private final RestServerProperties properties;

    private final StorageCredentialManager credentialManager;

    private final CatalogRepository catalogs;
    private final StorageRealmGuard realmGuard;

    public StorageRuntimePolicy(RestServerProperties properties, List<StorageCredentialManager> managers,
                                CatalogRepository catalogs) {
        this(properties, managers, catalogs, () -> {
            if (io.github.melin.lakehouse.rest.config.RequestContext.managedRealm().isPresent()) {
                throw ApiException.forbidden("Realm verification unavailable");
            }
        });
    }

    @org.springframework.beans.factory.annotation.Autowired
    public StorageRuntimePolicy(RestServerProperties properties, List<StorageCredentialManager> managers,
                                CatalogRepository catalogs, StorageRealmGuard realmGuard) {
        this.realmGuard = realmGuard;
        this.properties = properties;
        this.catalogs = catalogs;
        this.fileIo = FileIoType.require(properties.getFileIo().getType());
        this.credentialManager = selectCredentialManager(properties, managers);
        logEffective(properties);
    }

    /** 仅供先读取进程内缓存的路径使用。签发前及返回前仍须调用 requireCurrent。 */
    public void requireCacheAccess(CatalogEntity catalog) {
        checkAccess(catalog);
    }

    public void requireCurrent(CatalogEntity catalog) {
        if (checkAccess(catalog) && !catalogs.activeCredentialVersion(catalog.getId(),
                catalog.getEntityVersion(), catalog.getCredentialEpoch())) {
            throw ApiException.forbidden("Static credentials are disabled or catalog configuration has changed");
        }
    }

    // 返回是否还需从业务库校验目录版本和作废代数。
    private boolean checkAccess(CatalogEntity catalog) {
        realmGuard.requireActiveRealm();
        var config = StorageConfigs.of(catalog);
        StorageAuthentication.checkEndpoints(config, properties);
        boolean platform = config != null && StorageAuthentication.workload(config);
        // 仅检查签发器会漏掉命中缓存的请求。平台角色撤权和目录版本变化也要即时生效。
        if (platform) StorageAuthentication.check(config, properties);
        if (catalog.isStaticCredentialsDisabled()) {
            throw ApiException.forbidden("Static credentials are disabled or catalog configuration has changed");
        }
        return platform || StorageConfigs.hasCredentials(config);
    }

    /** 本部署接入的存储实现。 */
    public FileIoType fileIo() {
        return fileIo;
    }

    /** 本部署使用的凭据下发策略。 */
    public StorageCredentialManager credentialManager() {
        return credentialManager;
    }

    /**
     * 校验该存储类型在本部署可用。
     *
     * @throws ApiException 400 本部署未接入该存储实现
     */
    public void requireSupported(StorageType type, String catalogName) {
        if (type == null) {
            return;
        }
        if (!fileIo.supports(type)) {
            throw ApiException.badRequest("storageType " + type.wireName()
                    + " is not available in this deployment: lakehouse.rest.file-io.type=" + fileIo.wireName()
                    + " supports " + fileIo.supportedStorageTypes().stream()
                    .map(StorageType::wireName).collect(Collectors.joining(", ")));
        }
        log.debug("catalog {} uses storageType {}, accepted by file-io.type={}",
                catalogName, type.wireName(), fileIo.wireName());
    }

    /**
     * 按配置取值挑出凭据管理器。
     *
     * <p>不用注入名字匹配：把实现标识写进 bean 名会让「改个常量名就悄悄换了实现」
     * 这种事发生。按 {@code type()} 的值匹配，标识由实现自己声明，改名会编译不过。
     */
    private static StorageCredentialManager selectCredentialManager(RestServerProperties properties,
                                                                   List<StorageCredentialManager> managers) {
        CredentialManagerType wanted = CredentialManagerType.require(properties.getCredentialManager().getType());
        return managers.stream()
                .filter(manager -> manager.type() == wanted)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "lakehouse.rest.credential-manager.type=" + wanted.wireName()
                                + " has no registered implementation"));
    }

    /**
     * 打印生效的存储运行时配置，并校验时长类取值。
     *
     * <p>负数时长不会被 Spring 的绑定拦下（{@code Duration} 不是 {@code Number}，
     * 用不上 {@code @Min}），但一个负的超时会让底层直接抛异常或立即超时，
     * 现象与配置写法完全对不上。这里在启动时拦下来。
     */
    private void logEffective(RestServerProperties properties) {
        RestServerProperties.Storage storage = properties.getStorage();
        Map<String, Duration> durations = new LinkedHashMap<>();
        durations.put("read-timeout", storage.getReadTimeout());
        durations.put("connect-timeout", storage.getConnectTimeout());
        durations.put("connection-acquisition-timeout", storage.getConnectionAcquisitionTimeout());
        durations.put("connection-max-idle-time", storage.getConnectionMaxIdleTime());
        durations.put("connection-time-to-live", storage.getConnectionTimeToLive());
        durations.forEach((name, value) -> {
            if (value != null && (value.isNegative() || value.isZero())) {
                throw new IllegalStateException(
                        "lakehouse.rest.storage." + name + " must be positive, got " + value);
            }
        });

        log.info("storage runtime: file-io.type={} (supports {}), credential-manager.type={}, "
                        + "credential-cache.max-entries={}, storage-credentials=per-catalog, "
                        + "credential-secret-key={}, providers={}, read-timeout={}, connect-timeout={}",
                fileIo.wireName(),
                fileIo.supportedStorageTypes().stream().map(StorageType::wireName).collect(Collectors.joining(",")),
                credentialManager.type().wireName(),
                properties.getStorageCredentialCache().getMaxEntries(),
                // 这一行以前会逐个打印 aws / gcp / obs / oss / cos 有没有配密钥。配置面删掉之后
                // 那些键不存在了，改为打印两件仍然与部署有关的事：库里能不能解密密文（加密密钥在本机配置里），
                // 以及启用了哪些签发档。凭据本身跟着 catalog 走，启动时无从统计，也不该统计。
                isBlank(storage.getCredentialSecretKey()) ? "absent" : "configured",
                properties.getCredential().getProviders(),
                storage.getReadTimeout(),
                storage.getConnectTimeout());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
