package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.StorageDtos.HuaweiObsStorageConfigInfo;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 用平台 IAM 令牌换取 OBS 委托会话。令牌文件和 IAM 地址不接受目录参数。 */
@Component
@RequiredArgsConstructor
public class ObsAgencyCredentialProvider implements CredentialProvider {
    private static final URI IAM = URI.create("https://iam.myhuaweicloud.com/v3.0/OS-CREDENTIAL/securitytokens");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final RestServerProperties properties;

    @Override
    public String name() {
        return VendedStorageCredential.PROVIDER_OBS_AGENCY;
    }

    @Override
    public Optional<VendedStorageCredential> vend(CredentialContext context) {
        if (!(context.storage() instanceof HuaweiObsStorageConfigInfo obs)
                || !"OBS_AGENCY".equals(obs.authMethod())) return Optional.empty();
        var scopes = context.scopes();
        if (scopes.size() != 1 || scopes.get(0).bucketRoot()) {
            throw ApiException.badRequest("OBS agency requires a single non-root scope");
        }
        var policy = policy(scopes.get(0), context.allowWrite());
        if (Json.write(policy).length() > 2048) throw ApiException.badRequest("OBS session policy too long");
        long seconds = RealmStorageBoundary.lifetime(
                Math.max(900, Math.min(3600, properties.getCredential().getTtlSeconds())), 900);
        var role = Map.of("domain_id", obs.domainId(), "agency_name", obs.agencyName(), "duration_seconds", seconds);
        var identity = Map.of("methods", List.of("assume_role"), "assume_role", role, "policy", policy);
        String body = Json.write(Map.of("auth", Map.of("identity", identity)));
        try {
            // 不缓存用户令牌，每次换票都能看到部署方原子替换的文件。
            var file = Path.of(properties.getStorage().getAuthentication().getObsIamTokenFile());
            String token = Files.readString(file).strip();
            if (token.isBlank() || token.chars().anyMatch(Character::isWhitespace)) throw unavailable();
            var request = HttpRequest.newBuilder(IAM).timeout(Duration.ofSeconds(15))
                    .header("X-Auth-Token", token).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            Instant start = Instant.now();
            var response = send(request);
            if (response.statusCode() / 100 != 2) throw unavailable();
            var data = (Map<?, ?>) ((Map<?, ?>) Json.read(response.body())).get("credential");
            Instant expiry = Instant.parse(field(data, "expires_at"));
            long remaining = Duration.between(Instant.now(), expiry).toSeconds();
            if (remaining <= 0 || expiry.isAfter(start.plusSeconds(seconds + 30))) throw unavailable();
            var keys = Map.of("fs.obs.access.key", field(data, "access"),
                    "fs.obs.secret.key", field(data, "secret"), "fs.obs.session.token", field(data, "securitytoken"),
                    "fs.obs.endpoint", obs.endpoint(), "fs.obs.impl", "org.apache.hadoop.fs.obs.OBSFileSystem",
                    "fs.obs.impl.disable.cache", "true", "fs.obs.connection.ssl.enabled", "true",
                    "fs.obs.validate.certificate", "true", "fs.obs.strict.hostname.verification", "true");
            if (keys.containsValue(token)) throw unavailable();
            return Optional.of(new VendedStorageCredential(keys, remaining, obs.storageType(),
                    VendedStorageCredential.SOURCE_OBS_AGENCY, name(), expiry.toEpochMilli()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception failure) {
            // 解析异常可能包含整个 IAM 响应体，禁止记录原文。
            throw unavailable();
        }
    }

    HttpResponse<String> send(HttpRequest request) throws java.io.IOException, InterruptedException {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String field(Map<?, ?> data, String name) {
        if (data.get(name) instanceof String value && !value.isBlank()) return value;
        throw unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(503, null, null, "OBS agency credential exchange failed");
    }

    private static Map<String, Object> policy(CredentialScope scope, boolean write) {
        String prefix = scope.readPrefixes().get(0);
        if (!prefix.matches("[A-Za-z0-9_./=-]+")) throw ApiException.badRequest("Invalid OBS prefix");
        String bucket = "obs:*:*:bucket:" + scope.bucket();
        String object = "obs:*:*:object:" + scope.bucket() + "/" + prefix + "/*";
        // OBSA 初始化需要桶元数据。列目录单独约束前缀，不授予整桶列举权限。
        return Map.of("Version", "1.1", "Statement", List.of(
                Map.of("Effect", "Allow", "Action", List.of("obs:bucket:HeadBucket", "obs:bucket:GetBucketLocation"),
                        "Resource", List.of(bucket)),
                Map.of("Effect", "Allow", "Action", List.of("obs:bucket:ListBucket"), "Resource", List.of(bucket),
                        "Condition", Map.of("StringLike", Map.of("obs:prefix", List.of(prefix + "/*")))),
                Map.of("Effect", "Allow", "Resource", List.of(object), "Action", write
                        ? List.of("obs:object:GetObject", "obs:object:PutObject", "obs:object:DeleteObject",
                                "obs:object:AbortMultipartUpload", "obs:object:ListMultipartUploadParts")
                        : List.of("obs:object:GetObject"))));
    }
}
