package io.github.melin.lakehouse.rest.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.startup.Tomcat;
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

/** 只在带 COS 插件的构建中执行。生产 STS 和对象地址在测试传输层替换成回环地址。 */
@EnabledIf("hasConnector")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cos-cam;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.credential.providers=cos-cam",
        "lakehouse.rest.storage.authentication.allow-workload-identity=true"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class CosCamTests {
    static boolean hasConnector() { return StorageAuthentication.cosAvailable(); }
    static final String ROOT = "cosn://warehouse-1250000000/team";
    static final String GRANT = "qcs::cam::uin/12345678:roleName/reader";
    static final String CONFIG = """
            {"storageType":"COS","storageVendor":"COS","authMethod":"CAM_ROLE",
             "allowedLocations":["cosn://warehouse-1250000000/team"],"endpoint":"cos.ap-guangzhou.myqcloud.com",
             "bucketRegion":"ap-guangzhou","roleArn":"qcs::cam::uin/12345678:roleName/reader"}
            """;
    @Autowired MockMvc mvc;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
    @Autowired StorageRuntimePolicy policy;
    @Autowired StorageFileIoFactory files;
    @Autowired RestServerProperties properties;
    @MockitoSpyBean CosCamCredentialProvider provider;
    @TempDir java.nio.file.Path tmp;
    private Tomcat server;
    private String base;
    private java.nio.file.Path source;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> reads = new CopyOnWriteArrayList<>();
    private volatile long expires;
    private final List<String> writes = new CopyOnWriteArrayList<>();
    private volatile String mode = "ok";

    private java.nio.file.Path writeSource(String token) throws IOException {
        return Files.writeString(tmp.resolve("source"), Json.write(Map.of("TmpSecretId", "source-id",
                "TmpSecretKey", "source-key", "Token", token, "ExpiredTime", Instant.now().getEpochSecond() + 3600)));
    }

    @BeforeEach
    void setup() throws Exception {
        source = writeSource("fixture-iam");
        var rules = properties.getStorage().getAuthentication();
        rules.setCosCamCredentialsFile(source.toString());
        rules.setRoleLocations(Map.of(GRANT, List.of(ROOT + "/")));
        // COS SDK 按原始大小写查 Content-Length。JDK HttpServer 会改写这个头。
        server = new Tomcat();
        server.setBaseDir(tmp.toString());
        server.setPort(0);
        server.getConnector().setProperty("address", "127.0.0.1");
        var app = server.addContext("", tmp.toString());
        Tomcat.addServlet(app, "fixture", new HttpServlet() {
            @Override
            protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
                respond(request, response);
            }
        });
        app.addServletMappingDecoded("/", "fixture");
        server.start();
        base = "http://127.0.0.1:" + server.getConnector().getLocalPort();
        var http = HttpClient.newHttpClient();
        doAnswer(call -> {
            HttpRequest original = call.getArgument(0);
            assertEquals("https://sts.tencentcloudapi.com/", original.uri().toString());
            var local = HttpRequest.newBuilder(original, (k, v) -> true)
                    .uri(URI.create(base + original.uri().getPath())).build();
            return http.send(local, HttpResponse.BodyHandlers.ofString());
        }).when(provider).send(any());
    }

    @AfterEach
    void stop() throws Exception {
        if (server != null) {
            server.stop();
            server.destroy();
        }
    }

    private void respond(HttpServletRequest x, HttpServletResponse response) throws IOException {
        String method = x.getMethod();
        String path = x.getRequestURI();
        String result = "";
        int status = 200;
        if (x.getHeader("X-TC-Action") != null) {
            String body = new String(x.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            var role = Json.readTree(body);
            requests.add(java.net.URLDecoder.decode(role.path("Policy").asString(), StandardCharsets.UTF_8));
            long ttl = role.path("DurationSeconds").asLong();
            if (!method.equals("POST") || !GRANT.equals(role.path("RoleArn").asString())
                    || !"AssumeRole".equals(x.getHeader("X-TC-Action"))
                    || !"ap-guangzhou".equals(x.getHeader("X-TC-Region"))
                    || !"2018-08-13".equals(x.getHeader("X-TC-Version"))
                    || !x.getHeader("Authorization").startsWith("TC3-HMAC-SHA256 Credential=source-id/")
                    || !Json.readTree(Files.readString(source)).path("Token").asString().equals(x.getHeader("X-TC-Token"))
                    || ttl < 900 || ttl > 3600 || mode.equals("denied")) {
                status = 403;
                result = "sensitive fixture-iam";
            } else if (mode.equals("error")) {
                result = Json.write(Map.of("Response", Map.of("Error", Map.of("Message", "fixture-iam"))));
            } else {
                var deadline = Instant.now().plusSeconds(mode.equals("expired") ? -5 : mode.equals("short") ? 3 : ttl);
                expires = deadline.getEpochSecond() * 1000;
                result = Json.write(Map.of("Response", Map.of("Credentials", Map.of("TmpSecretId", "issued-id",
                        "TmpSecretKey", "issued-secret", "Token", mode.equals("missing") ? "" : "session-" + requests.size()),
                        "ExpiredTime", deadline.getEpochSecond())));
            }
        } else {
            String token = x.getHeader("x-cos-security-token");
            String auth = x.getHeader("Authorization");
            if (System.currentTimeMillis() >= expires || auth == null || !auth.contains("issued-id") || token == null
                    || !token.equals("session-" + requests.size())) {
                status = 403;
            } else if (method.equals("GET") && path.equals("/")) {
                if (!"team/t/upload/".equals(x.getParameter("prefix"))) status = 403;
                result = "<ListBucketResult><Name>warehouse-1250000000</Name><Prefix>team/t/upload/</Prefix>"
                        + "<IsTruncated>false</IsTruncated></ListBucketResult>";
            } else if (method.equals("HEAD") && (path.endsWith("/upload/") ||
                    path.endsWith("/upload") && !writes.contains("PUT"))) {
                status = 404;
            } else if (path.endsWith("/team/t/upload") && (method.equals("PUT") || method.equals("DELETE"))) {
                if (!requests.get(requests.size() - 1).contains("PutObject")) status = 403;
                else {
                    writes.add(method);
                    byte[] content = x.getInputStream().readAllBytes();
                    if (method.equals("PUT") && !"cos-ok".equals(new String(content, StandardCharsets.UTF_8))) status = 400;
                    if (method.equals("DELETE")) status = 204;
                }
            } else if (path.endsWith("/team/t/probe") && method.equals("GET")) {
                reads.add(token);
                result = "cos-ok";
            }
            response.setHeader("x-cos-request-id", "fixture");
            // 固定对象 cos-ok 的 CRC64，上传完成后连接器会回查并校验。
            response.setHeader("x-cos-hash-crc64ecma", "1538690821932187858");
            response.setHeader("Last-Modified", "Thu, 01 Jan 2026 00:00:00 GMT");
            response.setHeader("Content-Type", "application/octet-stream");
            response.setHeader("ETag", "fixture");
            if (method.equals("HEAD")) response.setContentLength(status == 200 ? 6 : 0);
        }
        byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
        response.setStatus(status);
        if (!method.equals("HEAD") && status != 204) {
            response.setContentLength(bytes.length);
            response.getOutputStream().write(bytes);
        }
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
    void tc3SignatureUsesUtcDateAndExactJsonBytes() throws Exception {
        // 用独立的 Python hmac 实现计算的固定输入样例。
        assertEquals("TC3-HMAC-SHA256 Credential=source-id/2025-01-01/sts/tc3_request, "
                + "SignedHeaders=content-type;host;x-tc-action, Signature="
                + "dc84deb16b26468fff58cee0f0f1cc9a9e8dbea74cb537e89dc37f1fb9e2b758",
                CosCamCredentialProvider.authorization("{}", Instant.ofEpochSecond(1735689600), "source-id", "source-key"));
    }

    @Test
    void protocolsAndStoredCatalog() throws Exception {
        for (String format : List.of("PAIMON", "ICEBERG", "LANCE")) {
            String name = "cos-" + format.toLowerCase(java.util.Locale.ROOT);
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
            assertTrue(response.getContentAsString().contains("fs.cosn.userinfo.sessionToken"));
            assertTrue(response.getContentAsString().contains("lakehouse.session.expires-at-ms"));
            assertEquals(format.equals("PAIMON"), response.getContentAsString().contains("lakehouse.session.id"));
            assertEquals(format.equals("PAIMON"), response.getContentAsString().contains("lakehouse.session.principal"));
            assertFalse(response.getContentAsString().contains("fixture-iam"));
            assertTrue(requests.get(requests.size() - 1).contains("qcs::cos:ap-guangzhou:appid/1250000000:warehouse-1250000000/team/t/*"));
            var payload = Json.readTree(response.getContentAsString());
            var options = format.equals("PAIMON") ? payload.path("token")
                    : payload.path("storage-credentials").get(0).path("config");
            var keys = new HashMap<String, String>();
            options.properties().forEach(e -> keys.put(e.getKey(), e.getValue().asString()));
            if (format.equals("PAIMON")) {
                read(keys);
            } else {
                var conf = new org.apache.hadoop.conf.Configuration(false);
                localOptions(keys).forEach(conf::set);
                try (var io = new org.apache.iceberg.hadoop.HadoopFileIO(conf);
                     var in = io.newInputFile(ROOT + "/t/probe").newStream()) {
                    assertEquals("cos-ok", new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            assertTrue(files.catalogOptionsFor(catalog, false).containsKey("fs.cosn.userinfo.sessionToken"));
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
        assertTrue(requests.get(0).contains("qcs::cos:ap-guangzhou:appid/1250000000:warehouse-1250000000/team/*"));
        assertFalse(requests.get(0).contains("PutObject"));
        assertTrue(requests.get(0).contains("cos:prefix"));
        assertTrue(requests.get(0).contains("team%2F*"));
        writeSource("rotated-iam");
        manager.vend(config, "t", ROOT + "/t", true);
        assertTrue(requests.get(1).contains("PutObject"));
        for (String invalid : List.of("denied", "error", "expired", "missing")) {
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
                CONFIG.replace("CAM_ROLE", "ACCESS_KEY"), CONFIG.replace("roleName", "bad"),
                CONFIG.replace("{", "{\"useHttps\":false,"), CONFIG.replace("cos.ap-guangzhou", "cos.ap-shanghai"),
                CONFIG.replace("myqcloud.com", "invalid"),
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
    void sourceMustBePresentAndCurrent() throws Exception {
        var config = Json.read(CONFIG, StorageConfigInfo.class);
        Files.writeString(source, Json.write(Map.of("TmpSecretId", "fixture", "TmpSecretKey", "fixture",
                "Token", "expired", "ExpiredTime", 1)));
        assertThrows(ApiException.class, () -> policy.credentialManager().vend(config, "t", ROOT + "/t"));
        Files.delete(source);
        assertThrows(ApiException.class, () -> StorageAuthentication.check(config, properties));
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
                {"catalog":{"name":"cos-renew","type":"INTERNAL","storageConfigInfo":%s}}
                """.formatted(CONFIG))).andReturn().getResponse();
        assertEquals(201, created.getStatus());
        var catalog = catalogs.findByPrefix("cos-renew").orElseThrow();
        mode = "short";
        read(files.catalogOptionsFor(catalog, false));
        Thread.sleep(Math.max(1, expires - System.currentTimeMillis() + 100));
        mode = "ok";
        read(files.catalogOptionsFor(catalog, false));
        assertEquals(List.of("session-1", "session-2"), reads);
        var path = new Path(ROOT + "/t/upload");
        try (var io = files.open(path, localOptions(files.catalogOptionsFor(catalog, true)))) {
            try (var output = io.newOutputStream(path, true)) {
                output.write("cos-ok".getBytes(StandardCharsets.UTF_8));
            }
            assertTrue(io.delete(path, false));
        }
        assertEquals(List.of("PUT", "DELETE"), writes);
    }

    private Map<String, String> localOptions(Map<String, String> issued) {
        assertEquals("true", issued.get("fs.cosn.useHttps"));
        var options = new HashMap<>(issued);
        options.put("fs.cosn.http.proxy.ip", "127.0.0.1");
        options.put("fs.cosn.http.proxy.port", Integer.toString(server.getConnector().getLocalPort()));
        options.put("fs.cosn.useHttps", "false");
        options.put("fs.cosn.maxRetries", "0");
        options.put("fs.cosn.client.maxRetries", "0");
        return options;
    }

    private void read(Map<String, String> issued) throws Exception {
        var options = localOptions(issued);
        var probe = new Path(ROOT + "/t/probe");
        try (var io = files.open(probe, options); var in = io.newInputStream(probe)) {
            assertEquals("cos-ok", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
