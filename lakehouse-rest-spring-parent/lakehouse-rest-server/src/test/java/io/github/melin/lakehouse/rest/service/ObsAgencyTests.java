package io.github.melin.lakehouse.rest.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.DatabaseEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.dto.StorageDtos.StorageConfigInfo;
import io.github.melin.lakehouse.rest.support.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.paimon.fs.Path;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/** 只在带 OBS 插件的构建中执行。生产 IAM 和对象地址在测试传输层替换成回环地址。 */
@EnabledIf("hasConnector")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:obs-agency;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.credential.providers=obs-agency",
        "lakehouse.rest.storage.authentication.allow-workload-identity=true"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ObsAgencyTests {
    static boolean hasConnector() { return StorageAuthentication.obsAvailable(); }
    static final String ROOT = "obs://warehouse/team";
    static final String GRANT = "obs:0123456789abcdef0123456789abcdef:reader";
    static final String CONFIG = """
            {"storageType":"OBS","storageVendor":"OBS","authMethod":"OBS_AGENCY",
             "allowedLocations":["obs://warehouse/team"],"endpoint":"obs.cn-north-4.myhuaweicloud.com",
             "domainId":"0123456789abcdef0123456789abcdef","agencyName":"reader"}
            """;
    @Autowired MockMvc mvc;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
    @Autowired StorageRuntimePolicy policy;
    @Autowired StorageFileIoFactory files;
    @Autowired RestServerProperties properties;
    @MockitoSpyBean ObsAgencyCredentialProvider provider;
    @TempDir java.nio.file.Path tmp;
    private HttpServer server;
    private String base;
    private java.nio.file.Path source;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> reads = new CopyOnWriteArrayList<>();
    private volatile long expires;
    private final List<String> writes = new CopyOnWriteArrayList<>();
    private volatile String mode = "ok";

    @BeforeEach
    void setup() throws Exception {
        source = Files.writeString(tmp.resolve("iam"), "fixture-iam");
        var rules = properties.getStorage().getAuthentication();
        rules.setObsIamTokenFile(source.toString());
        rules.setRoleLocations(Map.of(GRANT, List.of(ROOT + "/")));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", this::respond);
        server.start();
        var http = HttpClient.newHttpClient();
        doAnswer(call -> {
            HttpRequest original = call.getArgument(0);
            assertEquals("https://iam.myhuaweicloud.com/v3.0/OS-CREDENTIAL/securitytokens", original.uri().toString());
            var local = HttpRequest.newBuilder(original, (k, v) -> true)
                    .uri(URI.create(base + original.uri().getPath())).build();
            return http.send(local, HttpResponse.BodyHandlers.ofString());
        }).when(provider).send(any());
    }

    @AfterEach void stop() { if (server != null) server.stop(0); }

    private void respond(HttpExchange x) throws IOException {
        String method = x.getRequestMethod();
        String path = x.getRequestURI().getPath();
        String result = "";
        int status = 200;
        if (path.equals("/v3.0/OS-CREDENTIAL/securitytokens")) {
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(body);
            var identity = Json.readTree(body).path("auth").path("identity");
            var role = identity.path("assume_role");
            long ttl = role.path("duration_seconds").asLong();
            if (!method.equals("POST") || !Files.readString(source).equals(x.getRequestHeaders().getFirst("X-Auth-Token"))
                    || !role.path("agency_name").asString().equals("reader")
                    || !GRANT.contains(role.path("domain_id").asString()) || ttl < 900 || ttl > 3600
                    || !identity.path("methods").get(0).asString().equals("assume_role") || mode.equals("denied")) {
                status = 403;
                result = "sensitive fixture-iam";
            } else {
                var deadline = Instant.now().plusSeconds(mode.equals("expired") ? -5 : mode.equals("short") ? 3 : ttl);
                expires = deadline.toEpochMilli();
                result = Json.write(Map.of("credential", Map.of("access", "issued-id", "secret", "issued-secret",
                        "securitytoken", mode.equals("missing") ? "" : "session-" + requests.size(),
                        "expires_at", deadline.toString())));
            }
        } else {
            String token = x.getRequestHeaders().getFirst("x-obs-security-token");
            // SDK 在 IP 地址的路径式访问中会使用兼容签名，令牌内容仍须与当前票完全一致。
            if (token == null) token = x.getRequestHeaders().getFirst("x-amz-security-token");
            String auth = x.getRequestHeaders().getFirst("Authorization");
            if (System.currentTimeMillis() >= expires || auth == null || !auth.contains("issued-id") || token == null
                    || !token.equals("session-" + requests.size())) {
                status = 403;
            } else if (path.endsWith("/team/t/upload") && (method.equals("PUT") || method.equals("DELETE"))) {
                if (!requests.get(requests.size() - 1).contains("PutObject")) status = 403;
                else {
                    writes.add(method);
                    x.getRequestBody().readAllBytes();
                    if (method.equals("DELETE")) status = 204;
                }
            } else if (path.endsWith("/team/t/probe") && method.equals("GET")) {
                reads.add(token);
                result = "obs-ok";
            }
            x.getResponseHeaders().set("x-obs-request-id", "fixture");
            x.getResponseHeaders().set("Last-Modified", "Thu, 01 Jan 2026 00:00:00 GMT");
            x.getResponseHeaders().set("Content-Type", "application/octet-stream");
            x.getResponseHeaders().set("ETag", "fixture");
            if (method.equals("HEAD")) x.getResponseHeaders().set("Content-Length", "6");
        }
        byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, method.equals("HEAD") || status == 204 ? -1 : bytes.length);
        try (var out = x.getResponseBody()) { if (!method.equals("HEAD")) out.write(bytes); }
    }

    private void register(CatalogEntity catalog) {
        var database = new DatabaseEntity();
        database.setId("db-" + catalog.getId());
        database.setCatalogId(catalog.getId());
        database.setName("db");
        database.setLocation(catalog.getWarehouse());
        database.markCreated("test", System.currentTimeMillis());
        databases.saveAndFlush(database);
        var table = new TableEntity();
        table.setId("t-" + catalog.getId());
        table.setCatalogId(catalog.getId());
        table.setDatabaseId(database.getId());
        table.setTableType(catalog.getCatalogFormat());
        table.setName("t");
        table.setPath(catalog.getWarehouse() + "/t");
        table.markCreated("test", System.currentTimeMillis());
        tables.saveAndFlush(table);
    }


    @Test
    void protocolsAndStoredCatalog() throws Exception {
        for (String format : List.of("PAIMON", "ICEBERG", "LANCE")) {
            String name = "obs-" + format.toLowerCase(java.util.Locale.ROOT);
            var created = mvc.perform(post("/api/management/v1/catalogs").contentType("application/json").content("""
                    {"catalog":{"name":"%s","type":"INTERNAL","catalogFormat":"%s","storageConfigInfo":%s}}
                    """.formatted(name, format, CONFIG))).andReturn().getResponse();
            if (format.equals("LANCE")) {
                assertEquals(400, created.getStatus());
                assertTrue(created.getContentAsString().contains("Lance"));
                continue;
            }
            assertEquals(201, created.getStatus(), created.getContentAsString());
            var catalog = catalogs.findByPrefix(name).orElseThrow();
            assertEquals(Json.read(CONFIG, StorageConfigInfo.class), catalog.getStorageConfig());
            assertFalse(StorageConfigs.hasCredentials(catalog.getStorageConfig()));
            register(catalog);
            var response = mvc.perform(get("/v1/" + name + (format.equals("PAIMON")
                    ? "/databases/db/tables/t/token" : "/namespaces/db/tables/t/credentials")))
                    .andReturn().getResponse();
            assertEquals(200, response.getStatus(), response.getContentAsString());
            assertTrue(response.getContentAsString().contains("fs.obs.session.token"));
            assertTrue(response.getContentAsString().contains("lakehouse.session.expires-at-ms"));
            assertEquals(format.equals("PAIMON"), response.getContentAsString().contains("lakehouse.session.id"));
            assertEquals(format.equals("PAIMON"), response.getContentAsString().contains("lakehouse.session.principal"));
            assertFalse(response.getContentAsString().contains("fixture-iam"));
            assertTrue(requests.get(requests.size() - 1).contains("object:warehouse/team/t/*"));
            assertTrue(files.catalogOptionsFor(catalog, false).containsKey("fs.obs.session.token"));
            properties.getStorage().getAuthentication().setRoleLocations(Map.of());
            assertThrows(ApiException.class, () -> files.catalogOptionsFor(catalog, false));
            properties.getStorage().getAuthentication().setRoleLocations(Map.of(GRANT, List.of(ROOT + "/")));
        }
    }

    @Test
    void scopedExchangeAndRotation() throws Exception {
        var config = Json.read(CONFIG, StorageConfigInfo.class);
        var manager = policy.credentialManager();
        var rules = properties.getStorage().getAuthentication();
        rules.setTenantRoles(Map.of("another-realm", List.of(GRANT)));
        assertThrows(ApiException.class, () -> manager.vend(config, "t", ROOT + "/t"));
        rules.setTenantRoles(Map.of());
        assertTrue(requests.isEmpty());
        assertEquals(CatalogCredentialSource.Mode.VENDED, CatalogCredentialSource.of(config, properties).mode());
        var keys = manager.vendForCatalog(config, "a", List.of(ROOT), false);
        assertTrue(keys.shortLived());
        assertFalse(keys.carriesLongTermKeyPair());
        assertTrue(requests.get(0).contains("object:warehouse/team/*"));
        assertFalse(requests.get(0).contains("PutObject"));
        assertTrue(requests.get(0).contains("obs:prefix"));
        Files.writeString(source, "rotated-iam");
        manager.vend(config, "t", ROOT + "/t", true);
        assertTrue(requests.get(1).contains("PutObject"));
        for (String invalid : List.of("denied", "expired", "missing")) {
            mode = invalid;
            var failure = assertThrows(ApiException.class, () -> manager.vend(config, "t", ROOT + "/t"));
            assertEquals(503, failure.getStatus());
            assertFalse(failure.getMessage().contains("fixture-iam"));
        }
        mode = "ok";
        assertTrue(manager.vend(config, "t", ROOT + "/t").shortLived());
    }

    @Test
    void rejectsInvalidDraftsBeforeNetwork() {
        for (String bad : List.of(CONFIG.replace("team", "team-other"), CONFIG.replace("reader", "other"),
                CONFIG.replace("team", "team/../a"), CONFIG.replace("team", "team/*"),
                CONFIG.replace("myhuaweicloud.com", "invalid"),
                CONFIG.replace("{", "{\"accessKeyId\":\"hidden\","),
                CONFIG.replace("{", "{\"stsUnavailable\":true,"))) {
            assertThrows(ApiException.class, () -> StorageAuthentication.checkDraft(
                    Json.read(bad, StorageConfigInfo.class), null, properties));
        }
        assertThrows(ApiException.class, () -> policy.credentialManager().vend(
                Json.read(CONFIG, StorageConfigInfo.class), "t", ROOT + "-other/t"));
        assertTrue(requests.isEmpty());
    }

    @Test
    void actualConnectorUsesEachSession() throws Exception {
        var config = Json.read(CONFIG, StorageConfigInfo.class);
        String tablePath = ROOT + "/t";
        var manager = policy.credentialManager();
        read(manager.vendForCatalog(config, "a", List.of(ROOT), false).token());
        read(manager.vend(config, "t", tablePath, false).token());
        assertEquals(List.of("session-1", "session-2"), reads);
    }

    @Test
    void renewedCatalogSessionAndWrite() throws Exception {
        var created = mvc.perform(post("/api/management/v1/catalogs").contentType("application/json").content("""
                {"catalog":{"name":"obs-renew","type":"INTERNAL","storageConfigInfo":%s}}
                """.formatted(CONFIG))).andReturn().getResponse();
        assertEquals(201, created.getStatus());
        var catalog = catalogs.findByPrefix("obs-renew").orElseThrow();
        mode = "short";
        read(files.catalogOptionsFor(catalog, false));
        Thread.sleep(Math.max(1, expires - System.currentTimeMillis() + 100));
        mode = "ok";
        read(files.catalogOptionsFor(catalog, false));
        assertEquals(List.of("session-1", "session-2"), reads);
        var path = new Path(ROOT + "/t/upload");
        try (var io = files.open(path, localOptions(files.catalogOptionsFor(catalog, true)))) {
            try (var output = io.newOutputStream(path, true)) {
                output.write("obs-ok".getBytes(StandardCharsets.UTF_8));
            }
            assertTrue(io.delete(path, false));
        }
        assertEquals(List.of("PUT", "DELETE"), writes);
    }

    private Map<String, String> localOptions(Map<String, String> issued) {
        assertEquals("true", issued.get("fs.obs.connection.ssl.enabled"));
        var options = new HashMap<>(issued);
        options.put("fs.obs.endpoint", base);
        options.put("fs.obs.connection.ssl.enabled", "false");
        options.put("fs.obs.attempts.maximum", "0");
        return options;
    }

    private void read(Map<String, String> issued) throws Exception {
        var options = localOptions(issued);
        var probe = new Path(ROOT + "/t/probe");
        try (var io = files.open(probe, options); var in = io.newInputStream(probe)) {
            assertEquals("obs-ok", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
