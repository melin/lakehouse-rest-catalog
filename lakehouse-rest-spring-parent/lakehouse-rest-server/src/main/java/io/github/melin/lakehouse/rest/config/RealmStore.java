// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** CLI 和 CONTROL 共用的初始化门禁。业务账号执行迁移，DBA 检查空库并执行最终切换。 */
public final class RealmStore {
    private RealmStore() {}

    private static final String MARKER = " from lakehouse_realm where realm_id=1 and realm_key='DEFAULT'";
    static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name);
        return value;
    }

    static String scalar(Connection c, String sql) throws SQLException {
        try (var q = c.createStatement(); var rows = q.executeQuery(sql)) {
            if (!rows.next()) throw new IllegalStateException("missing row");
            var value = rows.getString(1);
            if (rows.next()) throw new IllegalStateException("multiple rows");
            return value;
        }
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    public static void main(String[] args) throws Exception {
        var store = initialize(args[0], args[1], args[2], env("LAKEHOUSE_DB_URL"),
                env("LAKEHOUSE_DB_USERNAME"), env("LAKEHOUSE_DB_PASSWORD"),
                env("REALM_DBA_USER"), env("REALM_DBA_PASSWORD"), false);
        System.out.println("STORE=" + store);
    }

    static String initialize(String mode, String database, String legacy, String url, String user, String password,
                             String admin, String adminPassword, boolean testOnly) throws Exception {
        boolean member = mode.equals("MEMBER");
        require(member || mode.equals("CONTROL"), "invalid mode");
        if (!testOnly) {
            require(legacy.matches("[a-zA-Z0-9_]+") && !legacy.equalsIgnoreCase(user)
                    && !legacy.equalsIgnoreCase(admin) && !admin.equalsIgnoreCase(user), "separate accounts required");
        }
        String vendor = url.startsWith("jdbc:mysql:") ? "mysql" : "postgresql";
        boolean mysql = vendor.equals("mysql");
        String schema = mysql ? "database()" : "current_schema()";
        String db = mysql ? "database()" : "current_database()";
        String state = mode + "_V2";
        boolean fresh;
        try (var c = DriverManager.getConnection(url, user, password)) {
            require(database.equals(scalar(c, "select " + db)), "wrong database");
            require(mysql || "public".equals(scalar(c, "select current_schema()")), "public schema required");
            fresh = empty(c, mysql);
            if (!fresh) {
                require("1".equals(scalar(c, "select count(*) from information_schema.tables where table_schema="
                        + schema + " and table_name='lakehouse_realm' and table_type='BASE TABLE'")), "not an empty store");
                require(state.equals(scalar(c, "select state_value" + MARKER)), "not an empty store");
            }
        }

        if (fresh && testOnly) return null;
        if (!fresh) return migrate(url, user, password, vendor, member, false, state);

        // 持有同一 DBA 会话的互斥锁直至切换结束。锁内重新检查目标，避免并发重复执行非幂等 DDL。
        try (var c = DriverManager.getConnection(url, admin, adminPassword); var q = c.createStatement()) {
            require(database.equals(scalar(c, "select " + db)), "wrong database");
            preflight(c, mysql, legacy);
            String id = migrate(url, user, password, vendor, member, true, state);
            String sql = new ClassPathResource("realm-cutover-" + vendor + ".sql")
                    .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                    .replace("REPLACE_UUID", id).replace("REPLACE_MODE", state).replace("REPLACE_OLD", legacy);
            require(q.executeUpdate(sql) == 1, "cutover refused");
            return id;
        }
    }

    private static boolean empty(Connection c, boolean mysql) throws SQLException {
        String objects = mysql
                ? "select (select count(*) from information_schema.tables where table_schema=database())"
                    + " + (select count(*) from information_schema.routines where routine_schema=database())"
                    + " + (select count(*) from information_schema.events where event_schema=database())"
                : "select count(*) from pg_namespace n where n.nspname !~ '^pg_' and n.nspname <> 'information_schema'"
                    + " and (exists (select 1 from pg_class where relnamespace=n.oid)"
                    + " or exists (select 1 from pg_proc where pronamespace=n.oid))";
        return "0".equals(scalar(c, objects));
    }

    private static void preflight(Connection c, boolean mysql, String legacy) throws Exception {
        String lock = mysql ? "select get_lock(sha2(concat('realm:',database()),256),0)"
                : "select pg_try_advisory_lock(81352190)";
        require((mysql ? "1" : "t").equals(scalar(c, lock)), "store busy");
        require(empty(c, mysql), "not an empty store");
        String guard = mysql
                ? "select count(*) from mysql.user where user=? and account_locked='Y' "
                    + "and not exists (select 1 from mysql.user where user=? and account_locked<>'Y') "
                    + "and exists (select 1 from mysql.user where concat(user,'@',host)=current_user() and Process_priv='Y') "
                    + "and not exists (select 1 from information_schema.processlist where id<>connection_id() "
                    + "and (db=database() or user=?))"
                : "select count(*) from pg_roles where rolname=? and not rolcanlogin "
                    + "and exists (select 1 from pg_roles where rolname=current_user and rolsuper) "
                    + "and not exists (select 1 from pg_stat_activity where pid<>pg_backend_pid() "
                    + "and (datname=current_database() or usename=?))";
        try (var statement = c.prepareStatement(guard)) {
            for (int i = 1; i <= (mysql ? 3 : 2); i++) statement.setString(i, legacy);
            try (var rows = statement.executeQuery()) {
                require(rows.next() && rows.getInt(1) > 0, "cutover refused");
            }
        }
    }

    private static String migrate(String url, String user, String password, String vendor, boolean member,
                                  boolean fresh, String state) throws Exception {
        String id;
        var flyway = Flyway.configure().dataSource(url, user, password)
                .locations("classpath:db/migration/" + vendor).load();
        if (fresh) flyway.migrate();
        flyway.validate();
        require("23".equals(flyway.info().current().getVersion().getVersion()), "expected V23");
        try (var c = DriverManager.getConnection(url, user, password)) {
            id = UUID.fromString(scalar(c, "select instance_id" + MARKER)).toString();
            if (member && fresh) {
                ScriptUtils.executeSqlScript(c, new ClassPathResource("realm-member.sql"));
                ScriptUtils.executeSqlScript(c, new ClassPathResource("realm-work.sql"));
            }
            if (member) {
                require(id.equals(scalar(c, "select store_id from lakehouse_member_guard")), "guard mismatch");
                require(id.equals(scalar(c, "select store_id from lakehouse_realm_quota")), "quota mismatch");
                for (String table : new String[]{"lakehouse_realm_work", "lakehouse_realm_trace"}) {
                    scalar(c, "select count(*) from " + table + " where 1=0");
                }
            }
            if (state.equals(scalar(c, "select state_value" + MARKER))) {
                return id;
            }
            require(fresh && "ACTIVE".equals(scalar(c, "select state_value" + MARKER)), "not an empty store");
            require(scalar(c, "select count(*) from lakehouse_catalog").equals("0"), "catalog exists");
        }
        return id;
    }
}
