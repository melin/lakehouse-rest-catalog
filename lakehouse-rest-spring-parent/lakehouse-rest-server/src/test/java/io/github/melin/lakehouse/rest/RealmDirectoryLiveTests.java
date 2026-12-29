package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RealmTasks;
import io.github.melin.lakehouse.rest.service.SchedulerLease;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StorageRuntimePolicy;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.service.OptimizationJobService;
import io.github.melin.lakehouse.rest.support.OptimizationOptions.Action;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Jwt;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.JsonNode;

/** 仅由 scripts/test-coordination.sh directory 在一次性容器中运行。 */
@EnabledIfSystemProperty(named = "frs.directory", matches = "true")
class RealmDirectoryLiveTests {
    private static final String OPS = "/api/operations/v1/realms/";
    private static final String MGMT = "/api/management/v1/";
    private static final String INFO = MGMT + "server-info";
    private static final String LOGIN = "/api/console/v1/login";
    private static final String OAUTH = "/v1/oauth/tokens";
    private static final String DATA = "/v1/paimon/databases";
    private final String operator = secret();
    private final String readerSecret = secret();
    private final String suffix = secret().substring(0, 8);
    private final String reader = "reader" + suffix;
    private final String signing = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private final HttpClient http = HttpClient.newHttpClient();
    private CoordinationLiveTests.Store admin;
    private boolean mysql;
    private final BorrowTimes metrics = new BorrowTimes();
    @TempDir Path warehouse;

    private static String secret() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private class Store {
        final String key;
        final String db;
        final String host;
        final String gatewayKey = secret();
        final String password = secret();
        final String login = secret();
        final String storeId;
        String owner;
        final JdbcTemplate sql;

        Store(String key) throws Exception {
            this.key = key;
            host = key.toLowerCase(java.util.Locale.ROOT).replace('_', '-') + ".catalog.test";
            db = "r" + key.toLowerCase(java.util.Locale.ROOT) + suffix;
            try (var conn = admin.connect("realmops"); var statement = conn.createStatement()) {
                if (mysql) {
                    statement.execute("create database " + db);
                    statement.execute("create user '" + db + "'@'%' identified by '" + password + "'");
                    statement.execute("grant all on " + db + ".* to '" + db + "'@'%'");
                } else {
                    statement.execute("create role " + db + " login password '" + password + "'");
                    statement.execute("create database " + db + " owner " + db);
                    statement.execute("revoke connect on database " + db + " from public");
                }
            }
            var local = new CoordinationLiveTests.Store(admin.vendor(), admin.base(), db, password);
            local.migration(db, 23).migrate();
            var source = new DriverManagerDataSource(local.url(db), db, password);
            sql = new JdbcTemplate(source);
            storeId = sql.queryForObject("select instance_id from lakehouse_realm", String.class);
            if (!key.equals("OPS")) {
                new ResourceDatabasePopulator(new ClassPathResource("realm-member.sql"), new ClassPathResource("realm-work.sql")).execute(source);
            }
            fenceLegacyAccess();
            // 在已完成模式切换的旧库上升级，两个成员刻意复用相同目录 ID 和名称。
            String legacyStore = secretUuid();
            if (key.equals("OPS")) {
                new ResourceDatabasePopulator(new ClassPathResource("realm-control.sql")).execute(source);
                sql.update("insert into lakehouse_realm_directory "
                        + "(realm_id,instance_id,realm_key,store_id,state_value,realm_revision) "
                        + "values (7,?,'LEGACY',?,'PAUSED',9)", storeId, legacyStore);
                sql.update("insert into lakehouse_realm_route(realm_id,gateway_host) values (7,'legacy.catalog.test')");
            } else {
                sql.update("insert into lakehouse_catalog(id,prefix_value,entity_version,warehouse,catalog_type) "
                        + "values ('legacy','legacy',7,?,'INTERNAL')", warehouse.resolve(db).resolve("legacy").toUri().toString());
            }
            var upgrade = local.migration(db, 24);
            assertEquals(1, upgrade.migrate().migrationsExecuted);
            assertEquals(0, upgrade.migrate().migrationsExecuted);
            upgrade.validate();
            assertEquals(storeId, sql.queryForObject("select instance_id from lakehouse_realm", String.class));
            assertEquals(key.equals("OPS") ? "CONTROL_V2" : "MEMBER_V2",
                    sql.queryForObject("select state_value from lakehouse_realm", String.class));
            if (key.equals("OPS")) {
                assertEquals(legacyStore, sql.queryForObject("select d.store_id from lakehouse_realm_directory d "
                        + "join lakehouse_realm_route r on d.realm_id=r.realm_id where d.realm_id=7 "
                        + "and d.instance_id=? and d.realm_key='LEGACY' and d.state_value='PAUSED' "
                        + "and d.realm_revision=9 and r.gateway_host='legacy.catalog.test'", String.class, storeId));
                // 移除升级夹具，继续执行原有空注册库、创建和分页断言。
                assertEquals(1, sql.update("delete from lakehouse_realm_route where realm_id=7"));
                assertEquals(1, sql.update("delete from lakehouse_realm_directory where realm_id=7"));
            } else {
                assertEquals(0L, legacyEpoch());
            }
        }

        long legacyEpoch() {
            return sql.queryForObject("select credential_epoch from lakehouse_catalog "
                    + "where id='legacy' and entity_version=7", Long.class);
        }

        private void fenceLegacyAccess() throws Exception {
            String old = "old" + db;
            String password = secret();
            String mode = key.equals("OPS") ? "CONTROL_V2" : "MEMBER_V2";
            String script = new ClassPathResource("realm-cutover-" + admin.vendor() + ".sql")
                    .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                    .replace("REPLACE_UUID", storeId).replace("REPLACE_OLD", old).replace("REPLACE_MODE", mode);
            var legacy = new CoordinationLiveTests.Store(admin.vendor(), admin.base(), old, password);
            try (var conn = admin.connect(db); var st = conn.createStatement()) {
                if (mysql) {
                    st.execute("create user '" + old + "'@'%' identified by '" + password + "'");
                    st.execute("grant select on " + db + ".* to '" + old + "'@'%'");
                } else {
                    st.execute("create role " + old + " login password '" + password + "'");
                    st.execute("grant connect on database " + db + " to " + old);
                    st.execute("grant select on lakehouse_realm to " + old);
                }
                assertEquals(0, st.executeUpdate(script), "旧账号仍能建立新连接");
                try (var live = legacy.connect(db); var query = live.createStatement()) {
                    st.execute(mysql ? "alter user '" + old + "'@'%' account lock" : "alter role " + old + " nologin");
                    assertEquals(0, st.executeUpdate(script), "旧连接尚未退出");
                    try (var row = query.executeQuery("select state_value from lakehouse_realm")) {
                        assertTrue(row.next());
                        assertEquals("ACTIVE", row.getString(1));
                    }
                }
                assertThrows(SQLException.class, () -> { try (var ignored = legacy.connect(db)) {} });
                assertEquals(0, st.executeUpdate(script.replace(storeId, secretUuid())));
                assertEquals(1, st.executeUpdate(script));
                assertEquals(0, st.executeUpdate(script), "不能覆盖已切换库");
            }
            assertEquals(mode, sql.queryForObject("select state_value from lakehouse_realm", String.class));
            assertEquals(0, sql.queryForObject("select count(*) from lakehouse_realm where state_value='ACTIVE'",
                    Integer.class), "旧程序要求 ACTIVE 的启动条件必须失效");
        }

        void writeOrder(long value) throws Exception {
            var path = sql.queryForObject("select path_value from lakehouse_table where name='orders'", String.class);
            assertTrue(Path.of(URI.create(path)).normalize().startsWith(warehouse.resolve(db)));
            var table = org.apache.paimon.table.FileStoreTableFactory.create(
                    org.apache.paimon.fs.local.LocalFileIO.create(), new org.apache.paimon.fs.Path(path));
            var builder = table.newBatchWriteBuilder();
            try (var write = builder.newWrite()) {
                write.write(org.apache.paimon.data.GenericRow.of(value));
                var messages = write.prepareCommit();
                try (var commit = builder.newCommit()) {
                    commit.commit(messages);
                }
            }
        }

        void grantReader() throws SQLException {
            try (var conn = admin.connect(db); var st = conn.createStatement()) {
                if (mysql) {
                    st.execute("create user '" + reader + "'@'%' identified by '" + readerSecret + "'");
                    st.execute("grant select on " + db + ".lakehouse_realm_route to '" + reader + "'@'%'");
                    st.execute("grant select on " + db + ".lakehouse_realm_directory to '" + reader + "'@'%'");
                } else {
                    st.execute("create role " + reader + " login password '" + readerSecret + "'");
                    st.execute("grant connect on database " + db + " to " + reader);
                    st.execute("grant select on lakehouse_realm_directory, lakehouse_realm_route to " + reader);
                }
            }
        }
    }

    // 仅记录压力窗口内的取票和作废。过滤器包含同步审计，响应可能在过滤器退出前已发送。
    private static final class TimingFilter implements jakarta.servlet.Filter, org.springframework.core.Ordered {
        final Map<String, RequestJdbcTrace> durations = new java.util.concurrent.ConcurrentHashMap<>();
        final boolean profile = Boolean.parseBoolean(System.getenv("FRS_SQL_PROFILE"));
        volatile boolean enabled;

        @Override public int getOrder() { return HIGHEST_PRECEDENCE; }

        @Override public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response,
                                       jakarta.servlet.FilterChain chain)
                throws java.io.IOException, jakarta.servlet.ServletException {
            String path = ((jakarta.servlet.http.HttpServletRequest) request).getRequestURI();
            if (!enabled || !(TICKET.equals(path) || REVOKE.equals(path))) {
                chain.doFilter(request, response);
                return;
            }
            var cost = RequestJdbcTrace.begin(profile);
            try {
                chain.doFilter(request, response);
            } finally {
                cost.finish();
                String trace = ((jakarta.servlet.http.HttpServletResponse) response).getHeader("X-Realm-Trace");
                if (trace != null) durations.put(trace, cost);
            }
        }
    }

    private class Node implements AutoCloseable {
        final TimingFilter timing = new TimingFilter();
        final ConfigurableApplicationContext app;
        final Store store;
        final String base;

        Node(Store store, Store registry) {
            this.store = store;
            var boot = new SpringApplication(LakehouseRestServerApplication.class);
            var config = new HashMap<String, Object>();
            config.put("spring.datasource.url", admin.url(store.db));
            config.put("spring.datasource.username", store.db);
            config.put("spring.datasource.password", store.password);
            config.put("spring.datasource.driver-class-name", mysql ? "com.mysql.cj.jdbc.Driver" : "org.postgresql.Driver");
            config.put("spring.datasource.hikari.maximum-pool-size", 5);
            config.put("lakehouse.rest.default-warehouse", warehouse.resolve(store.db).toUri().toString());
            config.put("lakehouse.rest.lineage.enabled", true);
            config.put("lakehouse.rest.initial-catalog.warehouse", warehouse.resolve(store.db).toUri().toString());
            config.put("lakehouse.rest.table-metadata.enabled", true);
            config.put("lakehouse.rest.table-metadata.fail-on-error", true);
            config.put("lakehouse.rest.policy.enabled", true);
            config.put("lakehouse.rest.metrics.enabled", true);
            config.put("lakehouse.rest.metrics.token", secret());
            config.put("lakehouse.rest.auth.enabled", true);
            config.put("lakehouse.rest.authorization.enabled", true);
            config.put("lakehouse.rest.authorization.service-admins[0]", "root");
            config.put("lakehouse.rest.auth.console.password.enabled", true);
            config.put("lakehouse.rest.auth.console.password.users.admin", store.login);
            config.put("lakehouse.rest.auth.console.password.principals.admin", "root");
            // 刻意复用签名材料，验证隔离并非只依赖密钥不同。
            config.put("lakehouse.rest.auth.access-token.signing-key", signing);
            config.put("lakehouse.rest.auth.access-token.signing-key-id", "test");
            if (registry == null) {
                config.put("lakehouse.realm.mode", "CONTROL");
                config.put("lakehouse.realm.operator-token", operator);
                config.put("lakehouse.realm.member-targets[0]", admin.base().substring(5) + "web" + suffix);
                config.put("lakehouse.realm.member-targets[1]", admin.base().substring(5) + store.db);
            } else {
                config.put("lakehouse.realm.mode", "MEMBER");
                config.put("lakehouse.realm.key", store.key);
                if (System.getenv("FRS_LOAD_SECONDS") != null) {
                    if (Boolean.parseBoolean(System.getenv("FRS_LOAD_BATCH_AUDIT"))) {
                        config.put("lakehouse.realm.batch-audit", true);
                    }
                    String endpoint = System.getenv("FRS_LOAD_S3");
                    String sts = System.getenv("FRS_LOAD_STS");
                    String auth = "lakehouse.rest.storage.authentication.";
                    config.put("lakehouse.rest.storage.credential-secret-key", System.getenv("FRS_LOAD_KEY"));
                    config.put("lakehouse.rest.credential.realm-roots[" + store.owner + "][1]", "s3://matrix/" + store.db);
                    config.put(auth + "allow-custom-endpoint", true);
                    config.put(auth + "allow-http-endpoint", true);
                    config.put(auth + "allowed-endpoints[0]", endpoint);
                    config.put(auth + "allowed-endpoints[1]", sts);
                    config.put(auth + "allowed-sts-endpoints[0]", sts);
                    config.put(auth + "realm-endpoints[" + store.owner + "][0]", endpoint);
                    config.put(auth + "realm-endpoints[" + store.owner + "][1]", sts);
                }
                config.put("lakehouse.rest.credential.realm-roots[" + store.owner + "][0]",
                        warehouse.resolve(store.db).toUri().toString());
                config.put("lakehouse.realm.gateway-secret", store.gatewayKey);
                config.put("lakehouse.realm.gateway-host", store.host);
                config.put("lakehouse.realm.registry-url", admin.url(registry.db));
                config.put("lakehouse.realm.registry-username", reader);
                config.put("lakehouse.realm.registry-password", readerSecret);
            }
            boot.addInitializers(context -> context.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("fixture", config)));
            if (registry != null && System.getenv("FRS_LOAD_SECONDS") != null) {
                // 首次借连接前安装。中途切换跟踪器会把已借出的连接从零时刻开始计算占用。
                boot.addInitializers(ctx -> ctx.getBeanFactory().addBeanPostProcessor(
                        new org.springframework.beans.factory.config.BeanPostProcessor() {
                            @Override public Object postProcessBeforeInitialization(Object bean, String name) {
                                if (bean instanceof com.zaxxer.hikari.HikariDataSource source) {
                                    source.setMetricsTrackerFactory((poolName, stats) -> metrics);
                                }
                                return bean;
                            }
                        }));
            }
            if (registry != null && System.getenv("FRS_LOAD_RPS") != null) {
                if (timing.profile) boot.addPrimarySources(java.util.List.of(RequestJdbcTrace.Config.class));
                boot.addInitializers(ctx -> ctx.getBeanFactory().registerSingleton("loadTiming", timing));
            }
            app = boot.run("--spring.profiles.active=test", "--server.port=0", "--server.address=127.0.0.1",
                    "--spring.jpa.hibernate.ddl-auto=validate", "--spring.flyway.enabled=false",
                    "--logging.level.root=WARN");
            base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
        }

        JsonNode call(int status, String method, String uri, String token, Object body) throws Exception {
            var result = send(method, uri, token, body);
            assertEquals(status, result.statusCode(), method + " " + uri);
            return Json.readTree(result.body().isBlank() ? "{}" : result.body());
        }

        HttpResponse<String> send(String method, String uri, String token, Object body) throws Exception {
            var request = HttpRequest.newBuilder(URI.create(base + uri)).timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(Json.write(body)));
            if (token != null) {
                request.header("Authorization", "Bearer " + token);
            }
            if (!store.key.equals("OPS")) {
                request.header("Polaris-Realm", store.key).header("X-Realm-Gateway", store.gatewayKey)
                        .header("X-Forwarded-Host", store.host).header("X-Forwarded-Proto", "https");
            } else {
                request.header("Idempotency-Key", method + "-" + uri.substring(uri.lastIndexOf('/') + 1)
                        + "-" + (method.equals("PATCH") ? Json.write(body).hashCode() : 0));
            }
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpRequest quality(String bearer, String id, String key, String table) {
            String path = MGMT + "catalogs/paimon/quality/runs";
            boolean result = table == null;
            Object payload = result ? Map.of("execution", "SUCCEEDED", "commit", "NOT_APPLICABLE",
                    "rules", java.util.List.of()) : Map.of("runId", id, "tableId", table, "inputRef", "batch:1");
            return HttpRequest.newBuilder(URI.create(base + path + (result ? "/" + id + "/result" : "")))
                    .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                    .header("Polaris-Realm", store.key).header("X-Realm-Gateway", store.gatewayKey)
                    .header("X-Forwarded-Host", store.host).header("X-Forwarded-Proto", "https")
                    .header("X-Quality-Run-Token", key).header("Authorization", "Bearer " + bearer)
                    .method(result ? "PUT" : "POST", HttpRequest.BodyPublishers.ofString(Json.write(payload))).build();
        }

        void checkDiscovery(String token) throws Exception {
            for (String format : java.util.List.of("ICEBERG", "LANCE")) {
                String name = format.equals("ICEBERG") ? "ice" : "vectors";
                var root = warehouse.resolve(store.db).resolve(name).toUri().toString();
                call(201, "POST", MGMT + "catalogs", token, Map.of("catalog", Map.of("type", "INTERNAL",
                        "name", name, "catalogFormat", format, "properties", Map.of(),
                        "storageConfigInfo", Map.of("storageType", "FILE", "allowedLocations", java.util.List.of(root)))));
            }
            for (String prefix : java.util.List.of("paimon", "ice")) {
                var config = call(200, "GET", "/v1/config?warehouse=" + prefix, token, null);
                assertEquals(prefix, config.get("defaults").get("prefix").asString());
                assertEquals(prefix.equals("ice"), config.has("endpoints"));
            }
            call(200, "GET", "/lance/v1/namespace/vectors/list", token, null);
        }

        void rejectMisroutes(String token, Store wrong) throws Exception {
            for (String uri : java.util.List.of(INFO, "/v1/config?warehouse=paimon",
                    "/v1/config?warehouse=ice", "/lance/v1/namespace/vectors/list", OAUTH, LOGIN)) {
                for (String variant : java.util.List.of("direct", "host", "duplicate", "key", "missing", "unknown")) {
                    var request = HttpRequest.newBuilder(URI.create(base + uri)).timeout(Duration.ofSeconds(15))
                            .header("Authorization", "Bearer " + token).header("X-Forwarded-Proto", "https")
                            .header("X-Forwarded-Host", variant.equals("host") ? wrong.host : store.host);
                    if (!variant.equals("missing")) {
                        request.header("Polaris-Realm", variant.equals("unknown") ? "UNKNOWN" : store.key);
                    }
                    if (variant.equals("duplicate")) request.header("Polaris-Realm", store.key);
                    if (!variant.equals("direct")) {
                        request.header("X-Realm-Gateway", variant.equals("key") ? wrong.gatewayKey : store.gatewayKey);
                    }
                    if (uri.equals(OAUTH) || uri.equals(LOGIN)) request.POST(HttpRequest.BodyPublishers.noBody());
                    var result = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
                    assertEquals(403, result.statusCode(), uri + " " + variant);
                    assertEquals("", result.body());
                }
            }
        }

        String login() throws Exception {
            return call(200, "POST", LOGIN, null, Map.of("username", "admin", "password", store.login))
                    .get("accessToken").asString();
        }

        void transition(Store tenant, String state, long revision, int expected) throws Exception {
            call(expected, "PATCH", OPS + tenant.key, operator, Map.of("state", state, "expectedRevision", revision));
        }

        JsonNode seed(String token) throws Exception {
            JsonNode credentials = call(201, "POST", MGMT + "principals", token,
                    Map.of("principal", Map.of("name", "same"))).get("credentials");
            call(201, "POST", MGMT + "principal-roles", token, Map.of("principalRole", Map.of("name", "analyst")));
            call(201, "PUT", MGMT + "principals/same/principal-roles", token, Map.of("principalRole", Map.of("name", "analyst")));
            call(200, "POST", DATA, token, Map.of("name", "sales", "options", Map.of()));
            call(200, "POST", DATA + "/sales/tables", token, Map.of(
                    "identifier", Map.of("database", "sales", "object", "orders"),
                    "schema", Map.of("fields", java.util.List.of(Map.of("id", 0, "name", "id", "type", "BIGINT NOT NULL")),
                            "primaryKeys", java.util.List.of("id"), "options", Map.of("bucket", "1"))));
            return credentials;
        }

        @Override public void close() { app.close(); }
    }

    private static final String TICKET = "/v1/load/databases/db/tables/orders/token";
    private static final String REVOKE = MGMT + "catalogs/load/credentials/revoke";

    private void setupLoad(Node node, String token) throws Exception {
        var storage = new HashMap<String, Object>();
        storage.put("storageType", "S3");
        storage.put("storageVendor", "AWS");
        storage.put("authMethod", "ASSUME_ROLE");
        storage.put("credentialSource", "ACCESS_KEY");
        storage.put("allowedLocations", java.util.List.of("s3://matrix/" + node.store.db + "/data"));
        storage.put("region", "us-east-1");
        storage.put("endpoint", System.getenv("FRS_LOAD_S3"));
        storage.put("stsEndpoint", System.getenv("FRS_LOAD_STS"));
        storage.put("pathStyleAccess", true);
        storage.put("roleArn", "arn:aws:iam::123456789012:role/load-" + node.store.db);
        storage.put("accessKeyId", "fixture");
        storage.put("secretAccessKey", secret());
        node.call(201, "POST", MGMT + "catalogs", token, Map.of("catalog", Map.of(
                "name", "load", "type", "INTERNAL", "catalogFormat", "PAIMON", "storageConfigInfo", storage)));
        node.call(200, "POST", "/v1/load/databases", token, Map.of("name", "db", "options", Map.of()));
        node.call(200, "POST", "/v1/load/databases/db/tables", token, Map.of(
                "identifier", Map.of("database", "db", "object", "orders"),
                "schema", Map.of("fields", java.util.List.of(Map.of("id", 0, "name", "id", "type", "BIGINT NOT NULL")),
                        "primaryKeys", java.util.List.of("id"), "options", Map.of("bucket", "1"))));
        node.call(200, "GET", TICKET, token, null);
    }

    private static final class Times {
        final long[] ms = new long[60002];
        long count;
        long max;

        synchronized void record(long start) {
            add(System.nanoTime() - start);
        }

        void add(long nanos) {
            long time = nanos / 1_000_000;
            ms[(int) Math.min(time, ms.length - 1)]++;
            max = Math.max(max, time);
            count++;
        }

        long slow() {
            return java.util.Arrays.stream(ms, 1000, ms.length).sum();
        }

        long p99() {
            long n = 0;
            for (int i = 0; i < ms.length; i++) {
                n += ms[i];
                if (n * 100 >= count * 99) return i;
            }
            throw new AssertionError();
        }
    }

    private static final class BorrowTimes implements com.zaxxer.hikari.metrics.IMetricsTracker {
        final java.util.concurrent.atomic.AtomicLong acquire = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong usage = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong failures = new java.util.concurrent.atomic.AtomicLong();

        final java.util.concurrent.atomic.LongAdder delayed = new java.util.concurrent.atomic.LongAdder();

        final java.util.concurrent.atomic.LongAdder borrows = new java.util.concurrent.atomic.LongAdder();
        final java.util.concurrent.atomic.LongAdder waitNanos = new java.util.concurrent.atomic.LongAdder();
        final java.util.concurrent.atomic.LongAdder heldMillis = new java.util.concurrent.atomic.LongAdder();

        void reset() {
            failures.set(0);
            acquire.set(0);
            usage.set(0);
            borrows.reset();
            waitNanos.reset();
            heldMillis.reset();
            delayed.reset();
        }

        @Override public void recordConnectionAcquiredNanos(long nanos) {
            borrows.increment();
            waitNanos.add(nanos);
            if (nanos >= 1_000_000L) delayed.increment();
            acquire.accumulateAndGet(nanos / 1_000_000, Math::max);
        }
        @Override public void recordConnectionUsageMillis(long ms) {
            heldMillis.add(ms);
            usage.accumulateAndGet(ms, Math::max);
        }
        @Override public void recordConnectionTimeout() { failures.incrementAndGet(); }
    }

    private static long epoch(Node n) {
        return n.store.sql.queryForObject(
                "select credential_epoch from lakehouse_catalog where prefix_value='load'", Long.class);
    }

    private static void verifyTicket(Node n, JsonNode body) {
        assertTrue(body.path("s3.session-token").asString("").startsWith("load-" + n.store.db + "-"),
                "凭据未绑定本域测试角色");
    }

    /** 同一成员、同一张表交替执行，独立事务隔离一级缓存。只比较查找阶段。 */
    private void compareLookup(Node node) {
        var catalogs = node.app.getBean(CatalogRepository.class);
        var tables = node.app.getBean(io.github.melin.lakehouse.rest.paimon.service.TableLookup.class);
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                node.app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        tx.setReadOnly(true);
        tx.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        long[][] nanos = new long[2][500];
        var expected = catalogs.findPaimonCredentialTarget("load", "db", "orders").orElseThrow();
        for (int i = -50; i < nanos[0].length; i++) {
            for (int j = 0; j < 2; j++) {
                int variant = (i + j) & 1;
                long start = System.nanoTime();
                var result = tx.execute(status -> {
                    if (variant == 1) {
                        return catalogs.findPaimonCredentialTarget("load", "db", "orders").orElseThrow();
                    }
                    var t = tables.requireTable("load", "db", "orders");
                    return new CatalogRepository.CredentialTarget(
                            catalogs.findById(t.getCatalogId()).orElseThrow(), t.getId(), t.getPath());
                });
                if (i >= 0) nanos[variant][i] = System.nanoTime() - start;
                assertNotNull(result);
                assertEquals(expected.tableId(), result.tableId());
                assertEquals(expected.catalog().getId(), result.catalog().getId());
                assertEquals(expected.path(), result.path());
            }
        }
        for (int i = 0; i < 2; i++) {
            java.util.Arrays.sort(nanos[i]);
            System.out.printf("LOOKUP %s %s n=500 median_us=%d p99_us=%d%n", admin.vendor(),
                    i == 0 ? "original" : "joined", nanos[i][249] / 1000, nanos[i][494] / 1000);
        }
    }

    private record Receipt(String operation, int status) {}

    // 用回执逐条核对持久化结果，不把 HTTP 成功当成审计成功。
    private void verifyTraces(Node node, Map<String, Receipt> expected) throws Exception {
        var ids = new java.util.ArrayList<>(expected.keySet());
        for (int i = 0; i < ids.size(); i += 256) {
            var part = ids.subList(i, Math.min(ids.size(), i + 256));
            String sql = "select trace_id,operation_name,http_status from lakehouse_realm_trace where trace_id in ("
                    + String.join(",", java.util.Collections.nCopies(part.size(), "?")) + ")";
            long limit = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (true) {
                var rows = node.store.sql.queryForList(sql, part.toArray());
                if (rows.size() == part.size()) {
                    for (var row : rows) {
                        var trace = expected.get(row.get("trace_id"));
                        assertEquals(trace.operation(), row.get("operation_name"));
                        assertEquals(trace.status(), ((Number) row.get("http_status")).intValue());
                    }
                    break;
                }
                assertTrue(System.nanoTime() < limit, "审计回执未全部落库");
                Thread.sleep(50);
            }
        }
    }

    private record SqlCost(long calls, double millis) {
        SqlCost plus(SqlCost other) {
            return new SqlCost(calls + other.calls, millis + other.millis);
        }
    }

    // 只读两个临时 MEMBER 库的累计值，按窗口差分。不清空实例统计，不输出 SQL 和参数。
    private Map<String, SqlCost> profile(Node a, Node b) throws Exception {
        String query = mysql
                ? "select digest_text,count_star,sum_timer_wait/1000000000 from "
                    + "performance_schema.events_statements_summary_by_digest where schema_name in (?,?)"
                : "select query,calls,total_exec_time from pg_stat_statements where dbid in "
                    + "(select oid from pg_database where datname in (?,?))";
        var table = java.util.regex.Pattern.compile("lakehouse_[a-z0-9_]+");
        var result = new java.util.HashMap<String, SqlCost>();
        try (var conn = admin.connect("recovery"); var stmt = conn.prepareStatement(query)) {
            stmt.setString(1, a.store.db);
            stmt.setString(2, b.store.db);
            try (var rows = stmt.executeQuery()) {
                while (rows.next()) {
                    String sql = rows.getString(1);
                    if (sql == null) continue;
                    String normalized = sql.stripLeading().toLowerCase(java.util.Locale.ROOT);
                    if ((normalized.startsWith("set ") || normalized.startsWith("show "))
                            && normalized.contains("isolation")) {
                        result.merge("transaction_isolation", new SqlCost(rows.getLong(2), rows.getDouble(3)),
                                SqlCost::plus);
                        continue;
                    }
                    var match = table.matcher(normalized);
                    if (match.find()) {
                        result.merge(match.group(), new SqlCost(rows.getLong(2), rows.getDouble(3)), SqlCost::plus);
                    }
                }
            }
        }
        return result;
    }

    private RealmLoadClient.Target target(Node n, String token) {
        return new RealmLoadClient.Target(n.base, n.store.key, n.store.gatewayKey, n.store.host, n.store.db, token);
    }

    // 每窗启动独立 JVM，所有耗时都在各自进程内用单调时钟测量，通过回执关联。
    private void fixedRate(Node a, Node replica, Node b, String alice, String bob,
                           BorrowTimes metrics, int seconds, int rate)
            throws Exception {
        assertTrue(rate >= 8 && rate <= 2000 && seconds > 0);
        for (int offset = 0; offset < seconds; offset += 60) {
            int total = rate * Math.min(60, seconds - offset);
            Times reads = new Times(), control = new Times(), writes = new Times(), rejected = new Times();
            Times queue = new Times();
            var first = new HashMap<String, Receipt>();
            var other = new HashMap<String, Receipt>();
            var nodes = new Node[]{a, replica, b};
            var targets = new RealmLoadClient.Target[]{target(a, alice), target(replica, alice), target(b, bob)};
            Times schedule = new Times(), workers = new Times(), httpTime = new Times(), server = new Times();
            int[] distribution = new int[3];
            metrics.reset();
            long initial = epoch(a);
            boolean profiling = Boolean.parseBoolean(System.getenv("FRS_SQL_PROFILE"));
            var before = profiling ? profile(a, b) : Map.<String, SqlCost>of();
            RealmLoadClient.Sample[] samples;
            try {
                for (Node node : nodes) node.timing.enabled = true;
                samples = RealmLoadClient.launch(new RealmLoadClient.Plan(targets, TICKET, REVOKE, rate, total));
            } finally {
                for (Node node : nodes) node.timing.enabled = false;
            }

            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            var requests = new java.util.ArrayList<RequestJdbcTrace.Row>();
            for (var sample : samples) {
                var n = nodes[sample.node()];
                var receipt = new Receipt(sample.write() ? "REVOKE" : "REQUEST", sample.status());
                assertNull((n == b ? other : first).putIfAbsent(sample.trace(), receipt));
                var durations = n.timing.durations;
                while (!durations.containsKey(sample.trace())) {
                    assertTrue(System.nanoTime() < deadline, "未找到对应的服务端耗时");
                    Thread.sleep(5);
                }
                var cost = durations.remove(sample.trace());
                if (!sample.write()) distribution[sample.node()]++;
                queue.add(sample.schedule() + sample.queue());
                if (!sample.write() && n != b && sample.status() == 403) {
                    rejected.add(sample.elapsed());
                } else {
                    assertEquals(200, sample.status());
                    (sample.write() ? writes : n == b ? control : reads).add(sample.elapsed());
                    if (!sample.write() && n != b) {
                        schedule.add(sample.schedule());
                        workers.add(sample.queue());
                        httpTime.add(sample.http());
                        server.add(cost.service);
                        if (profiling) requests.add(new RequestJdbcTrace.Row(sample, cost));
                    }
                }
            }
            assertTrue(Math.abs(distribution[0] - distribution[1]) <= 1);
            System.out.printf("TIMING %s reads=%d/%d/%d scheduleP99=%d workerP99=%d httpP99=%d serverP99=%d%n",
                    admin.vendor(), distribution[0], distribution[1], distribution[2], schedule.p99(), workers.p99(),
                    httpTime.p99(), server.p99());
            if (profiling) {
                var costs = profile(a, b);
                RequestJdbcTrace.report(admin.vendor(), requests);
                costs.replaceAll((name, cost) -> {
                    var old = before.getOrDefault(name, new SqlCost(0, 0));
                    return new SqlCost(cost.calls - old.calls, cost.millis - old.millis);
                });
                assertTrue(costs.get("lakehouse_realm_trace").calls > 0);
                var isolation = costs.remove("transaction_isolation");
                System.out.printf("ISOLATION %s statements=%d%n", admin.vendor(),
                        isolation == null ? 0 : isolation.calls());
                System.out.printf("POOL %s borrows=%d waitMs=%d heldMs=%d%n", admin.vendor(),
                        metrics.borrows.sumThenReset(), metrics.waitNanos.sumThenReset() / 1_000_000,
                        metrics.heldMillis.sumThenReset());
                costs.entrySet().stream().filter(e -> e.getValue().calls > 0)
                        .sorted(java.util.Comparator.comparingDouble((Map.Entry<String, SqlCost> e) ->
                                e.getValue().millis).reversed()).limit(12)
                        .forEach(e -> System.out.printf(java.util.Locale.ROOT, "SQL %s %s calls=%d ms=%.2f%n",
                                admin.vendor(), e.getKey(), e.getValue().calls, e.getValue().millis));
            }
            assertEquals(total, samples.length, "固定速率窗口未完成，检查积压保护日志");
            assertEquals(total, first.size() + other.size());
            assertEquals(total / rate, writes.count);
            assertTrue(reads.count > 0 && control.count > 0);
            assertEquals(initial + writes.count, epoch(a));
            assertEquals(0, epoch(b));
            assertEquals(0, metrics.failures.get());
            long acquire = metrics.acquire.getAndSet(0);
            long usage = metrics.usage.getAndSet(0);
            assertTrue(usage < 86_400_000, "连接占用计时异常");
            long delayed = metrics.delayed.sumThenReset();
            verifyTraces(a, first);
            verifyTraces(b, other);
            System.out.printf("FIXED %s rps=%d scheduled=%d verified=%d reads=%d p99=%d max=%d "
                            + "control=%d p99=%d writes=%d p99=%d rejected=%d clientP99=%d acquireMax=%d usageMax=%d acquire1ms=%d slow1s=%d%n",
                    admin.vendor(), rate, total, first.size() + other.size(), reads.count, reads.p99(), reads.max,
                    control.count, control.p99(), writes.count, writes.p99(), rejected.count, queue.p99(),
                    acquire, usage, delayed, reads.slow() + control.slow() + writes.slow() + rejected.slow());
        }
    }

    // 在计时窗口外检查重新借出的每条业务连接，避免把读事务状态遗留给后续写请求。
    private void verifyRestored(Node node) throws Exception {
        var source = node.app.getBean(com.zaxxer.hikari.HikariDataSource.class);
        var connections = new java.util.ArrayList<java.sql.Connection>();
        try {
            for (int i = 0; i < source.getMaximumPoolSize(); i++) {
                var c = source.getConnection();
                connections.add(c);
                assertTrue(c.getAutoCommit());
                assertFalse(c.isReadOnly());
                assertEquals(mysql ? java.sql.Connection.TRANSACTION_REPEATABLE_READ
                        : java.sql.Connection.TRANSACTION_READ_COMMITTED, c.getTransactionIsolation());
                try (var stmt = c.createStatement();
                     var rs = stmt.executeQuery(mysql
                             ? "select @@session.transaction_read_only, @@session.transaction_isolation, @@session.autocommit"
                             : "select current_setting('transaction_read_only')::boolean, current_setting('transaction_isolation')")) {
                    assertTrue(rs.next());
                    if (mysql) assertTrue(rs.getBoolean(3));
                    assertFalse(rs.getBoolean(1));
                    assertTrue((mysql ? "REPEATABLE-READ" : "read committed").equalsIgnoreCase(rs.getString(2)));
                }
            }
        } finally {
            for (var c : connections) c.close();
        }
        System.out.printf("RESTORED %s connections=%d%n", admin.vendor(), connections.size());
    }

    private void verifyRefresh(Node a, Node replica, String alice, String bob) throws Exception {
        assertEquals(401, a.send("GET", TICKET, bob, null).statusCode());
        var old = replica.call(200, "GET", TICKET, alice, null).get("token");
        a.call(200, "POST", REVOKE, alice, Map.of());
        var next = replica.call(200, "GET", TICKET, alice, null).get("token");
        assertFalse(old.path("s3.session-token").equals(next.path("s3.session-token")), "作废后仍在复用旧票");
        verifyTicket(replica, next);
    }

    private void pressure(Node a, Node replica, Node b, String alice, String bob) throws Exception {
        setupLoad(a, alice);
        setupLoad(b, bob);
        compareLookup(a);
        assertEquals(401, b.send("GET", TICKET, alice, null).statusCode());
        int seconds = Integer.parseInt(System.getenv("FRS_LOAD_SECONDS"));
        metrics.reset();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(32);
        var sources = java.util.List.of(a, replica, b).stream().map(node ->
                node.app.getBean(com.zaxxer.hikari.HikariDataSource.class).getHikariPoolMXBean()).toList();
        try {
            String rate = System.getenv("FRS_LOAD_RPS");
            if (rate != null) {
                fixedRate(a, replica, b, alice, bob, metrics, seconds, Integer.parseInt(rate));
                for (var member : java.util.List.of(a, replica, b)) verifyRestored(member);
                // 在计时窗口外覆盖已存在其他授权绑定时的判定及跨副本作废。
                String key = UUID.randomUUID().toString();
                a.store.sql.update("insert into lakehouse_oauth_binding(binding_key,payload_json,lock_version) "
                        + "values (?, ?, 0)", key, "{}");
                try {
                    verifyRefresh(a, replica, alice, bob);
                    assertEquals(0, epoch(b));
                    assertEquals(0, metrics.failures.get());
                } finally {
                    a.store.sql.update("delete from lakehouse_oauth_binding where binding_key=?", key);
                }
                return;
            }
            for (int elapsed = 0; elapsed < seconds; elapsed += 60) {
                int window = Math.min(60, seconds - elapsed);
                Times reads = new Times(), control = new Times(), writes = new Times(), denied = new Times();
                var start = new java.util.concurrent.CountDownLatch(1);
                var jobs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
                for (int i = 0; i < 32; i++) {
                    final int index = i;
                    jobs.add(pool.submit(() -> {
                        start.await();
                        long end = System.nanoTime() + Duration.ofSeconds(window).toNanos();
                        int iteration = 0;
                        do {
                            boolean writer = index == 0;
                            Node n = index >= 24 ? b : ((iteration++ + index) % 2 == 0 ? a : replica);
                            long before = System.nanoTime();
                            if (writer) {
                                n.call(200, "POST", REVOKE, alice, Map.of());
                                writes.record(before);
                                Thread.sleep(500);
                            } else {
                                var result = n.send("GET", TICKET, n == b ? bob : alice, null);
                                if (n != b && result.statusCode() == 403) {
                                    denied.record(before);
                                } else {
                                    assertEquals(200, result.statusCode());
                                    verifyTicket(n, Json.readTree(result.body()).path("token"));
                                    (n == b ? control : reads).record(before);
                                }
                            }
                        } while (System.nanoTime() < end);
                        return null;
                    }));
                }
                long initial = epoch(a);
                int peak = 0;
                start.countDown();
                while (jobs.stream().anyMatch(job -> !job.isDone())) {
                    for (var source : sources) peak = Math.max(peak, source.getThreadsAwaitingConnection());
                    for (var job : jobs) if (job.isDone()) job.get();
                    Thread.sleep(100);
                }
                for (var job : jobs) job.get();
                assertEquals(initial + writes.count, epoch(a));
                assertEquals(0, epoch(b));
                assertTrue(reads.count > 0 && control.count > 0 && writes.count > 0);
                verifyRefresh(a, replica, alice, bob);
                assertEquals(0, metrics.failures.get());
                System.out.printf("LOAD %s sec=%d reads=%d p99=%d max=%d control=%d p99=%d max=%d "
                                + "writes=%d p99=%d rejected=%d waiting=%d acquireMax=%d usageMax=%d%n",
                        admin.vendor(), elapsed + window, reads.count, reads.p99(), reads.max,
                        control.count, control.p99(), control.max, writes.count, writes.p99(), denied.count, peak,
                        metrics.acquire.getAndSet(0), metrics.usage.getAndSet(0));
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(70, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    private void verifyDatabaseSetup(Node ops, Store registry, String list) throws Exception {
        String db = "web" + suffix;
        String old = "old" + db;
        String password = secret();
        try (var c = admin.connect("realmops"); var st = c.createStatement()) {
            if (mysql) {
                st.execute("create database " + db);
                st.execute("create user '" + db + "'@'%' identified by '" + password + "'");
                st.execute("grant all on " + db + ".* to '" + db + "'@'%'");
                st.execute("create user '" + old + "'@'%' account lock");
            } else {
                st.execute("create role " + db + " login password '" + password + "'");
                st.execute("create database " + db + " owner " + db);
                st.execute("create role " + old + " nologin");
            }
        }
        var body = new HashMap<String, Object>();
        body.put("engine", admin.vendor());
        body.put("host", "127.0.0.1");
        body.put("port", URI.create(admin.base().substring(5)).getPort());
        body.put("database", registry.db);
        body.put("username", registry.db);
        body.put("password", registry.password);
        body.put("action", "TEST");
        ops.call(403, "POST", list, null, body);
        ops.call(409, "POST", list, operator, body);
        body.put("database", "unapproved");
        ops.call(422, "POST", list, operator, body);
        body.put("database", db + "?options=bad");
        ops.call(400, "POST", list, operator, body);
        body.put("database", db);
        body.put("username", db);
        String wrong = secret();
        body.put("password", wrong);
        var error = ops.call(424, "POST", list, operator, body);
        assertFalse(error.toString().contains(wrong));
        body.put("password", password);
        assertEquals("EMPTY", ops.call(200, "POST", list, operator, body).get("status").asString());
        body.put("action", "INITIALIZE");
        body.put("admin", admin.user());
        body.put("adminPassword", admin.password());
        body.put("legacy", "missing");
        ops.call(400, "POST", list, operator, body);
        body.put("confirmation", db);
        ops.call(409, "POST", list, operator, body);
        try (var c = admin.connect(db); var st = c.createStatement()) {
            var rs = st.executeQuery("select count(*) from information_schema.tables where table_schema="
                    + (mysql ? "database()" : "current_schema()"));
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }
        body.put("legacy", old);
        try (var occupied = admin.connect(db); var st = occupied.createStatement()) {
            ops.call(409, "POST", list, operator, body);
            st.execute("create table existing_data (id int primary key)");
            st.execute("insert into existing_data values (7)");
        }
        ops.call(409, "POST", list, operator, body);
        try (var c = admin.connect(db); var st = c.createStatement()) {
            var rs = st.executeQuery("select id from existing_data");
            assertTrue(rs.next());
            assertEquals(7, rs.getInt(1));
            st.execute("drop table existing_data");
        }
        assertEquals("EMPTY", ops.call(200, "POST", list, operator, Map.of(
                "engine", admin.vendor(), "host", "127.0.0.1", "port", body.get("port"),
                "action", "TEST", "database", db, "username", db, "password", password)).get("status").asString());
        var ready = ops.call(200, "POST", list, operator, body);
        assertEquals("READY", ready.get("status").asString());
        assertFalse(ready.toString().contains(password));
        assertFalse(ready.toString().contains(admin.password()));
        assertEquals(ready, ops.call(200, "POST", list, operator, body));
        body.put("action", "TEST");
        assertEquals(ready, ops.call(200, "POST", list, operator, body));
        try (var c = admin.connect(db); var st = c.createStatement()) {
            var rs = st.executeQuery("select store_id from lakehouse_member_guard where store_id in "
                    + "(select instance_id from lakehouse_realm where state_value='MEMBER_V2')");
            assertTrue(rs.next());
            assertEquals(rs.getString(1), ready.get("storeId").asString());
            st.executeUpdate("delete from lakehouse_realm_quota");
        }
        ops.call(409, "POST", list, operator, body);
    }

    private void verifyOutboxPage(Node member, String oldScope, String current) {
        var rows = member.app.getBean(SideEffectOutboxRepository.class);
        var sql = member.store.sql;
        String prefix = "fixture-" + suffix + "-";
        // 人工构造的行只用来验证分页，在未来到期，后台线程不能领取。
        long future = System.currentTimeMillis() + 86_400_000L;
        try {
            for (int i = 0; i <= 50; i++) {
                String id = prefix + i;
                sql.update("insert into lakehouse_realm_work(kind,task_id,realm_scope) values ('OUTBOX',?,?)",
                        id, i == 50 ? current : oldScope);
                sql.update("insert into lakehouse_side_effect_outbox(id,idempotency_key,type,status,attempt,next_retry_at)"
                        + " values (?,?,'TABLE_PURGE','NEW',0,?)", id, id, future + i);
            }
            var page = rows.dueInRealm(current, future + 51, 0);
            assertTrue(page.stream().anyMatch(row -> row.getId().equals(prefix + 50)));
            assertFalse(page.stream().anyMatch(row -> row.getId().equals(prefix + 1)));
        } finally {
            sql.update("delete from lakehouse_side_effect_outbox where id like ?", prefix + "%");
            sql.update("delete from lakehouse_realm_work where kind='OUTBOX' and task_id like ?", prefix + "%");
        }
    }

    static String[] vendors() {
        return System.getenv().getOrDefault("FRS_LOAD_VENDORS", "mysql,postgresql").split(",");
    }

    @ParameterizedTest
    @MethodSource("vendors")
    void directoryAndMembers(String vendor) throws Exception {
        admin = CoordinationLiveTests.store(vendor);
        mysql = vendor.equals("mysql");
        Store registry = new Store("OPS");
        Store a = new Store("TEAM_A");
        Store b = new Store("TEAM_B");
        try (Node ops = new Node(registry, null)) {
            for (String table : java.util.List.of("lakehouse_catalog", "lakehouse_permission_assignment",
                    "lakehouse_sensitive_type")) {
                assertEquals(0, registry.sql.queryForObject("select count(*) from " + table, Integer.class),
                        "CONTROL must not seed " + table);
            }
            String list = OPS.substring(0, OPS.length() - 1);
            verifyDatabaseSetup(ops, registry, list);
            ops.call(403, "GET", list, null, null);
            ops.call(403, "GET", list, secret(), null);
            ops.call(403, "GET", "/console/index.html", operator, null);
            ops.call(403, "GET", "/console/realm/assets/missing.html", operator, null);
            ops.call(400, "GET", list + "?limit=101", operator, null);
            ops.call(400, "GET", list + "?after=-1", operator, null);
            assertEquals(0, ops.call(200, "GET", list, operator, null).get("items").size());
            registry.grantReader();
            ops.call(403, "GET", DATA, operator, null);
            for (Store tenant : java.util.List.of(a, b)) {
                var payload = Map.of("storeId", tenant.storeId, "gatewayHost", tenant.host);
                if (tenant == b) {
                    ops.call(409, "PUT", OPS + tenant.key, operator, Map.of("storeId", tenant.storeId, "gatewayHost", a.host));
                }
                var created = ops.call(200, "PUT", OPS + tenant.key, operator, payload);
                tenant.owner = created.get("instanceId").asString() + "-" + created.get("realmId").asLong();
                assertEquals(created, ops.call(200, "PUT", OPS + tenant.key, operator, payload));
                ops.call(409, "PUT", OPS + tenant.key, operator, Map.of("storeId", secretUuid(), "gatewayHost", tenant.host));
                ops.transition(tenant, "ACTIVE", 1, 200);
            }
            try (Node first = new Node(a, registry); Node other = new Node(b, registry)) {
                for (Store tenant : java.util.List.of(a, b)) {
                    assertTrue(tenant.sql.queryForObject("select count(*) from lakehouse_catalog", Integer.class) > 0);
                    assertTrue(tenant.sql.queryForObject("select count(*) from lakehouse_sensitive_type", Integer.class) > 0);
                }
                var realmPage = ops.call(200, "GET", list + "?limit=1", operator, null);
                assertEquals(1, realmPage.get("items").size());
                assertEquals(a.key, realmPage.get("items").get(0).get("realmKey").asString());
                var nextPage = ops.call(200, "GET", list + "?after=" + realmPage.get("nextAfter").asLong(), operator, null);
                assertEquals(1, nextPage.get("items").size());
                assertEquals(b.key, nextPage.get("items").get(0).get("realmKey").asString());
                assertTrue(nextPage.path("nextAfter").isMissingNode() || nextPage.path("nextAfter").isNull());
                for (var term : java.util.List.of("team_b", "TEAM-B.catalog")) {
                    var found = ops.call(200, "GET", list + "?state=ACTIVE&query=" + term, operator, null);
                    assertEquals(1, found.get("items").size());
                    assertEquals(b.key, found.get("items").get(0).get("realmKey").asString());
                }
                assertEquals(0, ops.call(200, "GET", list + "?query=%25", operator, null).get("items").size());
                String alice = first.login();
                first.call(404, "GET", "/console/realm/index.html", alice, null);
                ops.call(403, "GET", list, alice, null);
                String bob = other.login();
                String revoke = MGMT + "catalogs/legacy/credentials/revoke";
                first.call(200, "POST", revoke, alice, Map.of());
                assertEquals(1L, a.legacyEpoch());
                assertEquals(0L, b.legacyEpoch());
                other.call(401, "POST", revoke, alice, Map.of());
                assertEquals(0L, b.legacyEpoch());
                var info = first.call(200, "GET", INFO, alice, null);
                assertEquals(a.key, info.get("realmKey").asString());
                assertEquals(2, info.get("realmRevision").asLong());
                assertFalse(info.toString().contains(b.key));
                first.checkDiscovery(alice);
                first.rejectMisroutes(alice, b);
                String changeHost = "update lakehouse_realm_route set gateway_host=? where gateway_host=?";
                assertEquals(1, registry.sql.update(changeHost, "moved.catalog.test", a.host));
                first.call(403, "GET", INFO, alice, null);
                other.call(200, "GET", INFO, bob, null);
                assertEquals(1, registry.sql.update(changeHost, a.host, "moved.catalog.test"));
                // 复用当前密钥与全部有效声明，仅将发行方退回到切换前的格式。
                var claims = new HashMap<>(Jwt.decode(alice).claims());
                String current = claims.get("iss").toString();
                assertTrue(current.contains("/realms/v2/"));
                claims.put("iss", current.replace("/realms/v2/", "/realms/"));
                String historical = Jwt.signHs256(claims, java.util.Base64.getDecoder().decode(signing), "test");
                first.call(401, "GET", INFO, historical, null);
                first.call(400, "POST", OAUTH, null, Map.of("grant_type",
                        "urn:ietf:params:oauth:grant-type:token-exchange", "subject_token", historical));
                ops.call(403, "GET", OPS + a.key, alice, null);
                first.call(401, "GET", INFO, operator, null);
                other.call(401, "GET", INFO, alice, null);
                first.call(401, "GET", INFO, bob, null);
                var credentials = first.seed(alice);
                other.seed(bob);
                for (Store tenant : java.util.List.of(a, b)) {
                    assertEquals(1, tenant.sql.update("update lakehouse_principal set client_id='same-client' where name='same'"));
                }
                var grant = Map.of("grant_type", "client_credentials", "client_id", "same-client",
                        "client_secret", credentials.get("clientSecret").asString());
                String access = first.call(200, "POST", OAUTH, null, grant).get("access_token").asString();
                other.call(401, "POST", OAUTH, null, grant);
                var exchange = Map.of("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange", "subject_token", access);
                other.call(400, "POST", OAUTH, null, exchange);
                first.call(200, "POST", OAUTH, null, exchange);
                first.call(200, "POST", DATA, alice, Map.of("name", "only_a", "options", Map.of()));
                String next = first.call(200, "GET", DATA+"?maxResults=1", alice, null).get("nextPageToken").asString();
                first.call(200, "GET", DATA+"?maxResults=1&pageToken="+next, alice, null);
                other.call(400, "GET", DATA+"?maxResults=1&pageToken="+next, bob, null);
                String page = DATA+"?page=1&pageSize=10";
                var pageB = other.call(200, "GET", page, bob, null);
                assertFalse(pageB.toString().contains("only_a"));
                assertEquals(pageB.get("total").asInt()+1, first.call(200, "GET", page, alice, null).get("total").asInt());
                var report = Map.of("runs", java.util.List.of(Map.of("runId", secret(), "engine", "SPARK",
                        "engineVersion", "3.5.1", "statementType", "INSERT", "writeMode", "APPEND", "mode", "BATCH",
                        "sqlHash", "hash", "targets", java.util.List.of(Map.of("table", "paimon.sales.orders", "columns", java.util.List.of())),
                        "sources", java.util.List.of(Map.of("table", "paimon.only_a.orders", "kind", "TABLE")))));
                other.call(404, "POST", MGMT+"lineage/runs", bob, report);
                String query = "select id from lakehouse_table where name='orders'";
                String id = a.sql.queryForObject(query, String.class);
                String otherId = b.sql.queryForObject(query, String.class);
                assertNotEquals(id, otherId);
                assertEquals(0, b.sql.queryForObject("select count(*) from lakehouse_lineage_run", Integer.class));
                a.writeOrder(101L);
                b.writeOrder(202L);
                String previewA = "/api/console/v1/tables/" + id + "/preview";
                String previewB = "/api/console/v1/tables/" + otherId + "/preview";
                assertEquals(101, first.call(200, "POST", previewA, alice, Map.of()).get("rows").get(0).get(0).asInt());
                first.call(200, "PUT", MGMT+"policies/tables/paimon/sales/orders", alice,
                        Map.of("masks", java.util.List.of(Map.of("column", "id", "mask", Map.of("fn", "replace_with_null"),
                                "allowNullOnRequired", true))));
                assertTrue(first.call(200, "POST", previewA, alice, Map.of()).get("rows").get(0).get(0).isNull());
                assertEquals(202, other.call(200, "POST", previewB, bob, Map.of()).get("rows").get(0).get(0).asInt());
                other.call(404, "POST", "/api/console/v1/tables/" + id + "/preview", bob, Map.of());
                String foreign = a.sql.queryForObject("select id from lakehouse_principal where name='same'", String.class);
                String role = b.sql.queryForObject("select id from lakehouse_principal_role where name='analyst'", String.class);
                assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> b.sql.update(
                        "insert into lakehouse_principal_role_grant(id, principal_id, principal_role_id) values(?, ?, ?)",
                        secret(), foreign, role));
                assertEquals(0, b.sql.queryForObject("select count(*) from lakehouse_principal_role_grant where principal_id=?",
                        Integer.class, foreign));
                try (Node replica = new Node(a, registry)) {
                    replica.call(200, "GET", INFO, alice, null);
                    String callback = secret();
                    String run = taskChecks(first, replica, other, alice, bob, id, otherId, callback);
                    ops.transition(a, "PAUSED", 1, 412);
                    var scheduler = first.app.getBean(SchedulerLease.class);
                    Runnable queued;
                    var policy = first.app.getBean(StorageRuntimePolicy.class);
                    var replicaPolicy = replica.app.getBean(StorageRuntimePolicy.class);
                    var catalog = first.app.getBean(CatalogRepository.class).findByPrefix("paimon").orElseThrow();
                    var cache = first.app.getBean(StorageCredentialCache.class);
                    String oldScope;
                    String oldKey;
                    try (var before = scheduler.acquire(SchedulerLease.CHANNEL_DISPATCH)) {
                        assertTrue(before.held());
                        queued = first.app.getBean(RealmTasks.class).capture(() -> fail("旧队列不能恢复执行"));
                        oldScope = RequestContext.realm().namespace();
                        oldKey = StorageCredentialCache.key(catalog.getId(), null, "orders", false);
                        long now = System.currentTimeMillis();
                        var ticket = new io.github.melin.lakehouse.rest.support.VendedStorageCredential(
                                Map.of("fixture", "old"), 900,
                                io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType.S3,
                                "fixture", "s3-token", now + 900_000);
                        cache.put(oldKey, ticket, now);
                        assertTrue(cache.get(oldKey).isPresent());
                        policy.requireCurrent(catalog);
                        replicaPolicy.requireCurrent(catalog);
                        ops.transition(a, "PAUSED", 2, 200);
                        assertThrows(ApiException.class, () -> policy.requireCurrent(catalog));
                        assertThrows(ApiException.class, () -> replicaPolicy.requireCurrent(catalog));
                        assertTrue(before.lost());
                    }
                    try (var paused = scheduler.acquire(SchedulerLease.CHANNEL_DISPATCH)) {
                        assertFalse(paused.held());
                    }
                    first.call(403, "GET", INFO, alice, null);
                    replica.call(403, "POST", OAUTH, null, exchange);
                    other.call(200, "GET", INFO, bob, null);
                    ops.transition(a, "ACTIVE", 3, 200);
                    try (var resumed = scheduler.acquire(SchedulerLease.CHANNEL_DISPATCH)) {
                        assertTrue(resumed.held());
                        policy.requireCurrent(catalog);
                        replicaPolicy.requireCurrent(catalog);
                        var newKey = StorageCredentialCache.key(catalog.getId(), null, "orders", false);
                        assertNotEquals(oldKey, newKey);
                        assertTrue(cache.get(newKey).isEmpty());
                        verifyOutboxPage(first, oldScope, RequestContext.realm().namespace());
                    }
                    queued.run();
                    assertTrue(RequestContext.boundRealm().isEmpty());
                    expect(403, replica.quality(first.login(), run, callback, null));
                    first.call(401, "GET", INFO, alice, null);
                    first.call(400, "POST", OAUTH, null, exchange);
                    replica.call(401, "GET", INFO, alice, null);
                    replica.call(400, "POST", OAUTH, null, exchange);
                    // 先完成停用、恢复、租约和旧票断言，再用最新修订的身份持续压测。
                    if (System.getenv("FRS_LOAD_SECONDS") != null) {
                        pressure(first, replica, other, first.login(), other.login());
                    }
                }
                assertEquals(4, first.call(200, "GET", INFO, first.login(), null).get("realmRevision").asLong());
                ops.transition(a, "PAUSED", 4, 200);
                ops.transition(a, "ARCHIVED", 5, 200);
                ops.transition(a, "ACTIVE", 6, 409);
                var archived = ops.call(200, "GET", list + "?state=ARCHIVED", operator, null).get("items");
                assertEquals(1, archived.size());
                assertEquals(6, archived.get(0).get("revision").asLong());
                first.call(403, "POST", LOGIN, null, Map.of());
                other.call(200, "GET", INFO, bob, null);
            }
            assertEquals(8, registry.sql.queryForObject("select count(*) from lakehouse_realm_operation", Integer.class));
        }
    }

    private HttpResponse<Void> expect(int status, HttpRequest request) throws Exception {
        var response = http.send(request, HttpResponse.BodyHandlers.discarding());
        assertEquals(status, response.statusCode(), request.method() + " " + request.uri().getPath());
        return response;
    }

    private String taskChecks(Node first, Node replica, Node other, String alice, String bob,
                              String table, String foreign, String token) throws Exception {
        first.store.sql.update("update lakehouse_realm_quota set max_tasks=1");
        String a = secretUuid();
        String b = secretUuid();
        var one = http.sendAsync(first.quality(alice, a, token, table), HttpResponse.BodyHandlers.discarding());
        var two = http.sendAsync(replica.quality(alice, b, token, table), HttpResponse.BodyHandlers.discarding());
        var statuses = java.util.stream.Stream.of(one.join(), two.join()).map(HttpResponse::statusCode).sorted().toList();
        assertEquals(java.util.List.of(202, 429), statuses);
        String run = one.join().statusCode() == 202 ? a : b;
        String keyB = secret();
        expect(202, other.quality(bob, run, keyB, foreign));
        expect(403, other.quality(bob, run, token, null));
        expect(202, first.quality(alice, run, token, table));
        var receipt = expect(200, replica.quality(alice, run, token, null));
        expect(200, first.quality(alice, run, token, null));
        expect(200, other.quality(bob, run, keyB, null));
        String trace = receipt.headers().firstValue("X-Realm-Trace").orElseThrow();
        String audit = MGMT + "realm-audit?traceId=" + trace;
        var records = first.call(200, "GET", audit, alice, null);
        assertEquals(1, records.size());
        assertEquals("CALLBACK", records.get(0).get("operation").asString());
        assertEquals("root", records.get(0).get("actor").asString());
        assertEquals(2, records.get(0).get("revision").asLong());
        assertEquals(0, other.call(200, "GET", audit, bob, null).size());
        first.call(204, "DELETE", MGMT + "principals/same/principal-roles/analyst", alice, null);
        var history = first.call(200, "GET", MGMT + "realm-audit", alice, null).toString();
        assertTrue(history.contains("429") && history.contains("REVOKE"));
        assertFalse(history.contains(token) || history.contains(alice) || history.contains(first.store.gatewayKey));
        assertEquals(1, first.store.sql.queryForObject(
                "select count(*) from lakehouse_realm_trace where http_status=429", Integer.class));
        var loser = one.join().statusCode() == 429 ? first : replica;
        var metrics = loser.app.getBean(io.github.melin.lakehouse.rest.service.CatalogMetrics.class).scrape();
        var series = metrics.lines().filter(line -> line.startsWith("lakehouse_realm_operations_total{")
                && line.contains("quota_denied")).findFirst().orElseThrow();
        assertTrue(series.contains("realm=\"2\"") && series.contains("QUALITY"));
        assertFalse(metrics.contains(run) || metrics.contains(token) || metrics.contains(alice));
        var scan = Map.of("catalog", "paimon", "scope", "TABLE", "database", "sales", "table", "orders",
                "mode", "METADATA_ONLY", "execution", "IN_PROCESS");
        first.call(202, "POST", MGMT + "sensitivity-scans", alice, scan);
        var jobs = first.app.getBean(OptimizationJobService.class);
        var scheduler = first.app.getBean(SchedulerLease.class);
        var tasks = first.app.getBean(RealmTasks.class);
        assertThrows(ApiException.class, () -> tasks.table(table));
        try (var lease = scheduler.acquire(SchedulerLease.CHANNEL_SCAN)) {
            assertTrue(lease.held());
            assertEquals(first.store.key, RequestContext.realm().realmKey());
            String catalog = first.store.sql.queryForObject("select catalog_id from lakehouse_table where id=?",
                    String.class, table);
            var job = jobs.createJob(catalog, "MANUAL", java.util.List.of(new OptimizationJobService.BatchTable(
                    table, "paimon.sales.orders", java.util.List.of(Action.EXPIRE))), null, "root");
            jobs.submission(job.getId());
            assertEquals(1, jobs.claimForSubmission(job.getId()));
            String item = first.store.sql.queryForObject(
                    "select id from lakehouse_optimization_job_item where job_id=?", String.class, job.getId());
            for (Integer attempt : new Integer[]{null, 0, 2}) {
                assertThrows(ApiException.class, () -> jobs.report(job.getId(), item,
                        new io.github.melin.lakehouse.rest.dto.OptimizationDtos.ItemReportRequest(
                                "SUCCESS", Map.of(), null, attempt)));
            }
            first.store.sql.update("update lakehouse_optimization_job set claim_expires_at=0 where id=?", job.getId());
            assertEquals(1, jobs.reapStaleSubmissions());
            var stale = new io.github.melin.lakehouse.rest.dto.OptimizationDtos.ItemReportRequest(
                    "SUCCESS", Map.of(), null, 1);
            assertThrows(ApiException.class, () -> jobs.report(job.getId(), item, stale));
            var takeover = replica.app.getBean(OptimizationJobService.class);
            assertEquals(2, takeover.claimForSubmission(job.getId()));
            assertThrows(ApiException.class, () -> jobs.report(job.getId(), item, stale));
            String path = first.store.sql.queryForObject("select path_value from lakehouse_table where id=?", String.class, table);
            String relocate = "update lakehouse_table set path_value=? where id=?";
            first.store.sql.update(relocate, warehouse.resolve(other.store.db).toUri().toString(), table);
            try {
                assertThrows(ApiException.class, () -> jobs.submission(job.getId()));
                first.call(403, "POST", MGMT + "sensitivity-scans", alice, scan);
            } finally {
                first.store.sql.update(relocate, path, table);
            }
        }
        assertTrue(RequestContext.boundRealm().isEmpty());
        try (var lease = other.app.getBean(SchedulerLease.class).acquire(SchedulerLease.CHANNEL_SCAN)) {
            assertTrue(lease.held());
            assertEquals(other.store.key, RequestContext.realm().realmKey());
            assertThrows(ApiException.class, () -> tasks.table(table));
        }
        assertTrue(RequestContext.boundRealm().isEmpty());
        return run;
    }

    private static String secretUuid() { return UUID.randomUUID().toString(); }
}
