import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** 仅供 realm.py 使用。业务账号执行迁移，DBA 只用于最后的版本门禁。 */
class RealmStore {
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
        String mode = args[0];
        String database = args[1];
        String legacy = args[2];
        String url = env("LAKEHOUSE_DB_URL");
        String user = env("LAKEHOUSE_DB_USERNAME");
        String password = env("LAKEHOUSE_DB_PASSWORD");
        String admin = env("REALM_DBA_USER");
        String adminPassword = env("REALM_DBA_PASSWORD");
        boolean member = mode.equals("MEMBER");
        require(member || mode.equals("CONTROL"), "invalid mode");
        require(legacy.matches("[a-zA-Z0-9_]+") && !legacy.equalsIgnoreCase(user)
                && !admin.equalsIgnoreCase(user), "separate accounts required");
        String vendor = url.startsWith("jdbc:mysql:") ? "mysql" : "postgresql";
        boolean mysql = vendor.equals("mysql");
        String schema = mysql ? "database()" : "current_schema()";
        String db = mysql ? "database()" : "current_database()";
        String state = mode + "_V2";
        String marker = " from lakehouse_realm where realm_id=1 and realm_key='DEFAULT'";
        String id;
        boolean fresh;
        try (var c = DriverManager.getConnection(url, user, password)) {
            require(database.equals(scalar(c, "select " + db)), "wrong database");
            require(mysql || "public".equals(scalar(c, "select current_schema()")), "public schema required");
            fresh = scalar(c, "select count(*) from information_schema.tables where table_schema=" + schema).equals("0");
            if (!fresh) {
                String current = scalar(c, "select state_value" + marker);
                require(current.equals(state), "not an empty store");
            }
        }

        var flyway = Flyway.configure().dataSource(url, user, password)
                .locations("classpath:db/migration/" + vendor).load();
        if (fresh) flyway.migrate();
        flyway.validate();
        require("23".equals(flyway.info().current().getVersion().getVersion()), "expected V23");
        try (var c = DriverManager.getConnection(url, user, password)) {
            id = UUID.fromString(scalar(c, "select instance_id" + marker)).toString();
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
            if (state.equals(scalar(c, "select state_value" + marker))) {
                System.out.println("STORE=" + id);
                return;
            }
            require(scalar(c, "select count(*) from lakehouse_catalog").equals("0"), "catalog exists");
        }
        String sql = new ClassPathResource("realm-cutover-" + vendor + ".sql")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("REPLACE_UUID", id).replace("REPLACE_MODE", state).replace("REPLACE_OLD", legacy);
        try (var c = DriverManager.getConnection(url, admin, adminPassword); var q = c.createStatement()) {
            require(database.equals(scalar(c, "select " + db)), "wrong database");
            require(q.executeUpdate(sql) == 1, "cutover refused");
        }
        System.out.println("STORE=" + id);
    }
}
