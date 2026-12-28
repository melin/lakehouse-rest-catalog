package io.github.melin.lakehouse.rest.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.dto.StorageDtos.StorageConfigInfo;
import io.github.melin.lakehouse.rest.support.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 仅在测试传输层把请求转到回环地址。生产端点不能由目录或环境变量覆盖。 */
class CloudWorkloadIdentityTests {
    private static final String RAM = "acs:ram::1234567890123456:role/team";
    private final RestServerProperties properties = new RestServerProperties();
    private final RestServerProperties.Authentication rules = properties.getStorage().getAuthentication();
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final HttpClient client = HttpClient.newHttpClient();
    private HttpServer server;
    private DefaultStorageCredentialManager manager;
    private volatile boolean deny;
    @TempDir Path directory;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        Files.writeString(directory.resolve("token"), "projected-jwt");
        var source = new CloudWorkloadIdentity() {
            @Override String environment(String name) {
                return switch (name) {
                    case "ALIBABA_CLOUD_OIDC_TOKEN_FILE" -> directory.resolve("token").toString();
                    case "ALIBABA_CLOUD_ROLE_ARN" -> "acs:ram::1234567890123456:role/pod";
                    case "ALIBABA_CLOUD_OIDC_PROVIDER_ARN" -> "acs:ram::1234567890123456:oidc-provider/test";
                    default -> throw new AssertionError(name);
                };
            }
            @Override String send(HttpRequest request) {
                return super.send(local(request));
            }
        };
        var sts = new HttpOssStsClient() {
            @Override HttpResponse<String> send(HttpRequest req) { return post(req); }
        };
        var azure = new HttpUserDelegationKeyClient() {
            @Override HttpResponse<String> send(HttpRequest req, String action) { return post(req); }
        };
        var google = new HttpGcsDownscopeClient() {
            @Override HttpResponse<String> send(HttpRequest req) { return post(req); }
        };
        properties.getCredential().setProviders(List.of("oss-sts", "azure-sas", "gcs-downscope"));
        var cipher = new CredentialCipher(properties);
        manager = new DefaultStorageCredentialManager(properties, cipher, List.of(
                new OssStsCredentialProvider(properties, cipher, sts, source),
                new AzureSasCredentialProvider(properties, cipher, azure, source),
                new GcsDownscopedCredentialProvider(properties, cipher, null, google, source)));
    }

    @AfterEach void stop() { server.stop(0); }

    private HttpRequest local(HttpRequest req) {
        URI uri = req.uri();
        return HttpRequest.newBuilder(req, (name, value) -> true)
                .uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + uri.getHost()
                        + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()))).build();
    }

    private HttpResponse<String> post(HttpRequest req) {
        try {
            return client.send(local(req), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().toString();
        String body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        var headers = exchange.getRequestHeaders();
        String method = exchange.getRequestMethod();
        String result = null;
        String expiry = Instant.now().plusSeconds(900).toString();
        if (path.equals("/sts.aliyuncs.com/") && method.equals("POST")) {
            String form = URLDecoder.decode(body, java.nio.charset.StandardCharsets.UTF_8);
            if (form.contains("Action=AssumeRoleWithOIDC") && form.contains("OIDCToken=projected-jwt")
                    && form.contains("OIDCProviderArn=acs:ram::") && form.contains(":role/pod")) {
                result = "{\"Credentials\":" + signer(expiry) + "}";
            } else if (form.contains("RoleArn=" + RAM) && form.contains("Signature=")
                    && form.contains("SecurityToken=source-session") && form.contains("AccessKeyId=source-ak")
                    && form.contains("Policy=") && form.contains("team/")) {
                result = "{\"Credentials\":{\"AccessKeyId\":\"target\",\"AccessKeySecret\":\"target-key\","
                        + "\"SecurityToken\":\"target-session\",\"Expiration\":\"" + expiry + "\"}}";
            }
        } else if (path.equals("/100.100.100.200/latest/api/token") && method.equals("PUT")
                && "60".equals(headers.getFirst("X-aliyun-ecs-metadata-token-ttl-seconds"))) {
            result = "imds-ticket";
        } else if (path.startsWith("/100.100.100.200/latest/meta-data/ram/security-credentials/")
                && "imds-ticket".equals(headers.getFirst("X-aliyun-ecs-metadata-token"))) {
            result = path.endsWith("/") ? "instance" : path.endsWith("/instance") ? signer(expiry) : null;
        } else if ((path.equals("/169.254.169.254/computeMetadata/v1/instance/service-accounts/default/token")
                && "Google".equals(headers.getFirst("Metadata-Flavor")))
                || (path.startsWith("/169.254.169.254/metadata/identity/oauth2/token?")
                && path.contains("storage.azure.com") && "true".equals(headers.getFirst("Metadata")))) {
            result = "{\"token_type\":\"Bearer\",\"access_token\":\"source-bearer\",\"expires_in\":\"1200\"}";
        } else if (path.equals("/sts.googleapis.com/v1/token") && body.contains("source-bearer")
                && body.contains("objectListPrefix") && body.contains("objects/team/")) {
            result = "{\"access_token\":\"narrow-token\",\"expires_in\":600}";
        } else if (path.equals("/acct.blob.core.windows.net/?restype=service&comp=userdelegationkey")
                && "Bearer source-bearer".equals(headers.getFirst("Authorization"))) {
            result = "<UserDelegationKey><SignedOid>oid</SignedOid><SignedTid>tenant</SignedTid>"
                    + "<SignedStart>2026-01-01T00:00:00Z</SignedStart><SignedExpiry>" + expiry
                    + "</SignedExpiry><SignedService>b</SignedService><SignedVersion>2020-12-06</SignedVersion>"
                    + "<Value>c2ltdWxhdGVk</Value></UserDelegationKey>";
        }
        seen.add(path);
        boolean failed = deny || result == null;
        byte[] bytes = (failed ? "rejected source-bearer" : result).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(failed ? 403 : 200, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }

    private String signer(String expiry) {
        return "{\"AccessKeyId\":\"source-ak\",\"AccessKeySecret\":\"source-sk\","
                + "\"SecurityToken\":\"source-session\",\"Expiration\":\"" + expiry + "\"}";
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACK_RRSA", "ECS_RAM", "AZURE_MANAGED_IDENTITY", "GKE_WORKLOAD_IDENTITY"})
    void exchangesOnlyForAuthorizedLocations(String provider) {
        boolean azure = provider.startsWith("AZURE");
        boolean google = provider.startsWith("GKE");
        String type = azure ? "AZURE" : google ? "GCS" : "OSS";
        String root = (azure ? "abfss://data@acct.dfs.core.windows.net" : google ? "gs://warehouse" : "oss://warehouse") + "/team/";
        String grant = azure || google ? provider : RAM;
        String method = azure ? "MANAGED_IDENTITY" : google ? "WORKLOAD_IDENTITY" : "ASSUME_ROLE";
        String info = "{\"storageType\":\"" + type + "\",\"storageVendor\":\"" + type + "\",\"allowedLocations\":[\""
                + root + "\"],\"authMethod\":\"" + method + "\"" + (grant.equals(RAM)
                ? ",\"credentialSource\":\"WORKLOAD_IDENTITY\",\"roleArn\":\"" + RAM
                + "\",\"endpoint\":\"oss-cn-hangzhou.aliyuncs.com\"" : "") + "}";
        var storage = Json.read(info, StorageConfigInfo.class);
        StorageConfigs.validate(storage);
        rules.setRoleLocations(Map.of(grant, List.of(root)));
        rules.setOssWorkloadProvider(provider);
        rules.setAzureManagedIdentity(azure);
        rules.setGkeWorkloadIdentity(google);
        assertThrows(ApiException.class, () -> StorageAuthentication.checkDraft(storage, null, properties));
        rules.setAllowWorkloadIdentity(true);
        StorageAuthentication.checkDraft(storage, null, properties);
        assertEquals(CatalogCredentialSource.Mode.VENDED, CatalogCredentialSource.of(storage, properties).mode());
        assertThrows(ApiException.class, () -> StorageAuthentication.check(
                Json.read(info.replace("/team/", "/team-other/"), StorageConfigInfo.class), properties));
        String extra = azure ? "tenantId" : google ? "serviceAccountJson" : "stsEndpoint";
        assertThrows(ApiException.class, () -> StorageAuthentication.check(
                Json.read(info.replace("{", "{\"" + extra + "\":\"hidden\","), StorageConfigInfo.class), properties));
        assertThrows(ApiException.class, () -> manager.vend(storage, "t", root + "../other"));
        assertTrue(seen.isEmpty());
        deny = true;
        ApiException failure = assertThrows(ApiException.class, () -> manager.vend(storage, "t", root + "orders"));
        assertEquals(503, failure.getStatus());
        assertFalse(failure.getMessage().contains("source-"));
        assertEquals(1, seen.size());
        deny = false;
        var issued = manager.vend(storage, "t", root + "orders", false);
        assertTrue(issued.shortLived());
        String token = issued.token().toString();
        assertFalse(token.contains("source-"));
        assertTrue(token.contains(azure ? "sr=d" : google ? "narrow-token" : "target-session"));
        assertTrue(manager.vendForCatalog(storage, "catalog", List.of(root), true).shortLived());
        int count = seen.size();
        rules.setRoleLocations(Map.of());
        assertThrows(ApiException.class, () -> manager.vend(storage, "t", root + "orders"));
        assertEquals(count, seen.size());
    }
}
