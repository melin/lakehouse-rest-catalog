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
import org.junit.jupiter.params.provider.ValueSource;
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

    private class Node implements AutoCloseable {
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
            app = boot.run("--spring.profiles.active=test", "--server.port=0", "--server.address=127.0.0.1",
                    "--spring.jpa.hibernate.ddl-auto=validate", "--spring.flyway.enabled=false",
                    "--logging.level.root=WARN");
            base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
        }

        JsonNode call(int status, String method, String uri, String token, Object body) throws Exception {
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
            var result = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(status, result.statusCode(), method + " " + uri);
            return Json.readTree(result.body().isBlank() ? "{}" : result.body());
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

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "postgresql"})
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
