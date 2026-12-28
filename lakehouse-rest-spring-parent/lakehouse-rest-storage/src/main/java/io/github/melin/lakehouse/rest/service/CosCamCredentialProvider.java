package io.github.melin.lakehouse.rest.service;

import static io.github.melin.lakehouse.rest.support.Digests.sha256Hex;
import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.StorageDtos.TencentCosStorageConfigInfo;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.StorageAuthentication;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 平台临时身份只用于签署 AssumeRole，COSN 只接收受会话策略限制的目标角色票。 */
@Component
@RequiredArgsConstructor
public class CosCamCredentialProvider implements CredentialProvider {
    private static final URI STS = URI.create("https://sts.tencentcloudapi.com/");
    private static final String TYPE = "application/json; charset=utf-8";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final RestServerProperties properties;

    @Override
    public String name() {
        return VendedStorageCredential.PROVIDER_COS_CAM;
    }

    @Override
    public Optional<VendedStorageCredential> vend(CredentialContext context) {
        if (!(context.storage() instanceof TencentCosStorageConfigInfo cos)
                || !"CAM_ROLE".equals(cos.authMethod())) return Optional.empty();
        var scopes = context.scopes();
        if (scopes.size() != 1 || scopes.get(0).bucketRoot() || scopes.get(0).readPrefixes().size() != 1) {
            throw ApiException.badRequest("CAM requires a single non-root scope");
        }
        String policy = policy(scopes.get(0), cos.bucketRegion(), context.allowWrite());
        long seconds = RealmStorageBoundary.lifetime(
                Math.max(900, Math.min(3600, properties.getCredential().getTtlSeconds())), 900);
        String body = Json.write(Map.of("RoleArn", cos.roleArn(), "RoleSessionName",
                context.roleSessionName().replaceAll("[^a-zA-Z0-9_-]", "-"),
                "DurationSeconds", seconds, "Policy", URLEncoder.encode(policy, UTF_8)));
        try {
            var file = Path.of(properties.getStorage().getAuthentication().getCosCamCredentialsFile());
            var source = (Map<?, ?>) Json.read(Files.readString(file));
            Instant start = Instant.now();
            if (!expires(source).isAfter(start)) throw unavailable();
            var request = HttpRequest.newBuilder(STS).timeout(Duration.ofSeconds(15))
                    .header("Content-Type", TYPE).header("X-TC-Action", "AssumeRole")
                    .header("X-TC-Region", cos.bucketRegion())
                    .header("X-TC-Version", "2018-08-13").header("X-TC-Token", field(source, "Token"))
                    .header("X-TC-Timestamp", Long.toString(start.getEpochSecond()))
                    .header("Authorization", authorization(body, start, field(source, "TmpSecretId"),
                            field(source, "TmpSecretKey")))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = send(request);
            if (response.statusCode() != 200) throw unavailable();
            var result = (Map<?, ?>) ((Map<?, ?>) Json.read(response.body())).get("Response");
            if (result.containsKey("Error")) throw unavailable();
            Instant expiry = expires(result);
            long remaining = Duration.between(Instant.now(), expiry).toSeconds();
            if (remaining <= 0 || expiry.isAfter(start.plusSeconds(seconds + 30))) throw unavailable();
            var data = (Map<?, ?>) result.get("Credentials");
            var keys = Map.of("fs.cosn.userinfo.secretId", field(data, "TmpSecretId"),
                    "fs.cosn.userinfo.secretKey", field(data, "TmpSecretKey"),
                    StorageAuthentication.COS_TOKEN, field(data, "Token"),
                    "fs.cosn.credentials.provider", StorageAuthentication.COS_PROVIDER,
                    "fs.cosn.bucket.region", cos.bucketRegion(), "fs.cosn.useHttps", "true",
                    // 厂商默认的映射文件缓冲依赖 JDK 17 未开放的内部类。使用有上限的堆内缓冲池。
                    "fs.cosn.upload.buffer", "non_direct_memory", "fs.cosn.upload.buffer.size", "33554432",
                    "fs.cosn.impl", StorageAuthentication.COS_IMPL, "fs.cosn.impl.disable.cache", "true");
            if (keys.values().stream().anyMatch(source::containsValue)) throw unavailable();
            return Optional.of(new VendedStorageCredential(keys, remaining, cos.storageType(),
                    VendedStorageCredential.SOURCE_COS_CAM, name(), expiry.toEpochMilli()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (Exception failure) {
            // 源文件和 STS 响应都含有密钥，禁止把解析异常带出。
            throw unavailable();
        }
    }

    HttpResponse<String> send(HttpRequest request) throws java.io.IOException, InterruptedException {
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Instant expires(Map<?, ?> data) {
        return Instant.ofEpochSecond(((Number) data.get("ExpiredTime")).longValue());
    }

    private static String field(Map<?, ?> data, String name) {
        if (data.get(name) instanceof String value && !value.isBlank()) return value;
        throw unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(503, null, null, "COS CAM credential exchange failed");
    }

    // TC3 固定请求路径和头字段，签名中的日期必须和请求时间戳共用同一个 UTC 时刻。
    static String authorization(String body, Instant now, String id, String secret) throws GeneralSecurityException {
        String date = now.atZone(ZoneOffset.UTC).toLocalDate().toString();
        String scope = date + "/sts/tc3_request";
        String headers = "content-type;host;x-tc-action";
        String canonical = "POST\n/\n\ncontent-type:" + TYPE + "\nhost:" + STS.getHost()
                + "\nx-tc-action:assumerole\n\n" + headers + "\n" + sha256Hex(body);
        String message = "TC3-HMAC-SHA256\n" + now.getEpochSecond() + "\n" + scope + "\n" + sha256Hex(canonical);
        byte[] key = hmac(hmac(hmac(("TC3" + secret).getBytes(UTF_8), date), "sts"), "tc3_request");
        return "TC3-HMAC-SHA256 Credential=" + id + "/" + scope + ", SignedHeaders=" + headers
                + ", Signature=" + HexFormat.of().formatHex(hmac(key, message));
    }

    private static byte[] hmac(byte[] key, String text) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(text.getBytes(UTF_8));
    }

    private static String policy(CredentialScope scope, String region, boolean write) {
        String prefix = scope.readPrefixes().get(0);
        if (!prefix.matches("[A-Za-z0-9_./=-]+") || prefix.contains("..")) {
            throw ApiException.badRequest("Invalid COS prefix");
        }
        String bucket = scope.bucket();
        String resource = "qcs::cos:" + region + ":appid/" + bucket.substring(bucket.lastIndexOf('-') + 1)
                + ":" + bucket + "/";
        // cos:prefix 自身要求编码斜杠，整个 Policy 参数另按 STS 规范编码一次。
        String list = URLEncoder.encode(prefix + "/", UTF_8) + "*";
        String policy = Json.write(Map.of("version", "2.0", "statement", List.of(
                Map.of("effect", "allow", "action", List.of("name/cos:GetBucket"), "resource", List.of(resource + "*"),
                        "condition", Map.of("string_like", Map.of("cos:prefix", List.of(list)))),
                Map.of("effect", "allow", "resource", List.of(resource + prefix + "/*"), "action", write
                        ? List.of("name/cos:GetObject", "name/cos:HeadObject", "name/cos:PutObject",
                                "name/cos:DeleteObject", "name/cos:InitiateMultipartUpload", "name/cos:UploadPart",
                                "name/cos:CompleteMultipartUpload", "name/cos:AbortMultipartUpload", "name/cos:ListParts")
                        : List.of("name/cos:GetObject", "name/cos:HeadObject")))));
        if (policy.length() > 2048) throw ApiException.badRequest("COS session policy too long");
        return policy;
    }
}
