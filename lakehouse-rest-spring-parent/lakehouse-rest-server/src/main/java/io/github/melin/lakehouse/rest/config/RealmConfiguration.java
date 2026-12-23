package io.github.melin.lakehouse.rest.config;

import java.sql.SQLException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RealmSettings.class)
class RealmConfiguration {
    @Bean
    @DependsOnDatabaseInitialization
    RealmDirectory realmDirectory(DataSource dataSource, RealmSettings settings,
                                  RestServerProperties properties) throws SQLException {
        return new RealmDirectory(settings, physicalStore(dataSource, settings), dataSource, properties);
    }

    @Bean
    RealmContext defaultRealm(RealmDirectory directory) {
        return directory.resolve(false);
    }

    private RealmContext physicalStore(DataSource dataSource, RealmSettings settings) throws SQLException {
        try (var connection = dataSource.getConnection(); var sql = connection.createStatement()) {
            // Local in-memory profiles use Hibernate without Flyway. Never fall back on a real store.
            if (settings.getMode() == RealmSettings.Mode.SINGLE
                    && connection.getMetaData().getURL().startsWith("jdbc:h2:mem:")) {
                return new RealmContext(UUID.randomUUID(), 1, 1);
            }
            // 先验部署模式，避免新版本以 SINGLE 错开已隔离的业务库。
            String schema = "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())
                    ? "current_schema()" : "database()";
            try (var rows = sql.executeQuery("select count(*) from information_schema.tables where table_schema="
                    + schema + " and table_name='lakehouse_member_guard'")) {
                rows.next();
                if ((rows.getInt(1) == 1) != (settings.getMode() == RealmSettings.Mode.MEMBER)) {
                    throw new IllegalStateException("Incompatible realm store mode");
                }
            }
            if (settings.getMode() != RealmSettings.Mode.CONTROL) {
                try (var rows = sql.executeQuery("select count(*) from information_schema.tables where table_schema="
                        + schema + " and table_name='lakehouse_realm_directory'")) {
                    rows.next();
                    if (rows.getInt(1) != 0) {
                        throw new IllegalStateException("Control store cannot serve data");
                    }
                }
            }
            try (var rows = sql.executeQuery("select * from lakehouse_realm")) {
                if (!rows.next() || !RealmContext.DEFAULT_KEY.equals(rows.getString("realm_key"))
                        || !"ACTIVE".equals(rows.getString("state_value"))) {
                    throw new IllegalStateException("Expected active DEFAULT realm");
                }
                var realm = new RealmContext(UUID.fromString(rows.getString("instance_id")),
                        rows.getLong("realm_id"), rows.getLong("realm_revision"));
                if (rows.next()) {
                    throw new IllegalStateException("Multiple realms are not supported");
                }
                return realm;
            }
        }
    }
}
