package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 只获取签发所需的源身份。禁止目录指定元数据地址、代理、重定向或凭据链回退。 */
@Component
class CloudWorkloadIdentity {
    private static final String ECS = "http://100.100.100.200/latest/";
    private static final String METADATA = "http://169.254.169.254/";
    private static final HttpClient CLIENT = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();

    OssStsSession aliyun(String provider) {
        try {
            Map<?, ?> values = switch (provider) {
                case "ACK_RRSA" -> rrsa();
                case "ECS_RAM" -> ecs();
                default -> throw unavailable();
            };
            Instant expiry = Instant.parse(field(values, "Expiration"));
            if (!expiry.isAfter(Instant.now().plusSeconds(30))) throw unavailable();
            return new OssStsSession(field(values, "AccessKeyId"), field(values, "AccessKeySecret"),
                    field(values, "SecurityToken"), expiry);
        } catch (Exception failure) {
            throw unavailable();
        }
    }

    private Map<?, ?> rrsa() throws Exception {
        // 每次重读挂载文件，以便 kubelet 轮换投射令牌。
        String token = Files.readString(Path.of(environment("ALIBABA_CLOUD_OIDC_TOKEN_FILE"))).strip();
        if (token.isEmpty()) throw unavailable();
        String form = AliyunRpcSignature.canonicalQuery(Map.of(
                "Action", "AssumeRoleWithOIDC", "Version", "2015-04-01", "Format", "JSON",
                "RoleArn", environment("ALIBABA_CLOUD_ROLE_ARN"), "RoleSessionName", "lakehouse-rrsa",
                "OIDCProviderArn", environment("ALIBABA_CLOUD_OIDC_PROVIDER_ARN"), "OIDCToken", token));
        var request = request("https://sts.aliyuncs.com/").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        return (Map<?, ?>) json(request).get("Credentials");
    }

    String environment(String name) {
        return System.getenv(name);
    }

    private Map<?, ?> ecs() {
        String token = send(request(ECS + "api/token").header("X-aliyun-ecs-metadata-token-ttl-seconds", "60")
                .PUT(HttpRequest.BodyPublishers.noBody()).build()).strip();
        if (token.isEmpty()) throw unavailable();
        String path = ECS + "meta-data/ram/security-credentials/";
        String header = "X-aliyun-ecs-metadata-token";
        String role = send(request(path).header(header, token).build()).strip();
        if (!role.matches("[A-Za-z0-9.@_-]{1,64}") || role.startsWith(".")) throw unavailable();
        return json(request(path + role).header(header, token).build());
    }

    String azure() {
        return bearer(request(METADATA + "metadata/identity/oauth2/token?api-version=2018-02-01"
                + "&resource=https%3A%2F%2Fstorage.azure.com%2F").header("Metadata", "true").build());
    }

    String gke() {
        return bearer(request(METADATA + "computeMetadata/v1/instance/service-accounts/default/token")
                .header("Metadata-Flavor", "Google").build());
    }

    private String bearer(HttpRequest request) {
        var body = json(request);
        try {
            if (!"Bearer".equalsIgnoreCase(field(body, "token_type"))
                    || Long.parseLong(String.valueOf(body.get("expires_in"))) <= 30) throw unavailable();
            return field(body, "access_token");
        } catch (RuntimeException failure) {
            throw unavailable();
        }
    }

    private static String field(Map<?, ?> body, String key) {
        if (body.get(key) instanceof String value && !value.isBlank() && value.chars().noneMatch(Character::isWhitespace)) {
            return value;
        }
        throw unavailable();
    }

    private static HttpRequest.Builder request(String uri) {
        return HttpRequest.newBuilder(URI.create(uri)).timeout(Duration.ofSeconds(10));
    }

    private Map<?, ?> json(HttpRequest request) {
        try {
            return (Map<?, ?>) Json.read(send(request));
        } catch (RuntimeException failure) {
            throw unavailable();
        }
    }

    String send(HttpRequest request) {
        try {
            var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) return response.body();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // HTTP 异常可能含地址或凭据，禁止透传。
        }
        throw unavailable();
    }

    static ApiException unavailable() {
        return new ApiException(503, null, null, "Cloud workload identity unavailable");
    }
}
