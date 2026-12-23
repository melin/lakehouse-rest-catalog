package io.github.melin.lakehouse.rest.config;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RealmConfiguration {
    @Bean
    @DependsOnDatabaseInitialization
    RealmContext defaultRealm(DataSource dataSource) throws SQLException {
        try (var connection = dataSource.getConnection(); var sql = connection.createStatement()) {
            // Local in-memory profiles use Hibernate without Flyway. Never fall back on a real store.
            if (connection.getMetaData().getURL().startsWith("jdbc:h2:mem:")) {
                return new RealmContext(UUID.randomUUID(), 1, 1);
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
