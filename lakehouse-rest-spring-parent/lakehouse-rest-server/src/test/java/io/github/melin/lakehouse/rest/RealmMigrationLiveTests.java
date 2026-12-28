// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Only for empty, disposable loopback databases. See docs/frs/realm.md. */
@EnabledIfSystemProperty(named = "frs.realm", matches = "true")
class RealmMigrationLiveTests {
    @ParameterizedTest
    @ValueSource(strings = {"mysql", "postgresql"})
    void migrationWaitsForExistingTransactions(String vendor) throws Exception {
        CoordinationLiveTests.blockedMigration(CoordinationLiveTests.store(vendor), 22);
    }

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "postgresql"})
    void installUpgradeAndRecover(String vendor) throws Exception {
        var store = CoordinationLiveTests.store(vendor);

        for (String name : new String[]{"realm_fresh", "realm_upgrade", "realm_retry"}) {
            try (Connection db = store.connect(name); Statement sql = db.createStatement()) {
                boolean fresh = name.equals("realm_fresh");
                if (!fresh) {
                    assertEquals(21, store.migration(name, 21).migrate().migrationsExecuted);
                    sql.executeUpdate("insert into lakehouse_catalog (id,prefix_value,entity_version,storage_config_json) "
                            + "values ('legacy','legacy',7,'{\"storageType\":\"FILE\",\"allowedLocations\":[]}')");
                    sql.executeUpdate("insert into lakehouse_principal_role_grant (id,principal_id,principal_role_id) "
                            + "values ('grant-id','principal-id','role-id')");
                }
                var migration = store.migration(name, 22);
                String before = null;
                if (name.equals("realm_retry")) {
                    sql.execute("alter table lakehouse_table rename to interrupted_table");
                    assertThrows(FlywayException.class, migration::migrate);
                    sql.execute("alter table interrupted_table rename to lakehouse_table");
                    if (vendor.equals("mysql")) {
                        before = scalar(sql, "select instance_id from lakehouse_realm");
                        migration.repair();
                    }
                }
                long start = System.nanoTime();
                assertEquals(fresh ? 22 : 1, migration.migrate().migrationsExecuted);
                long elapsed = (System.nanoTime() - start) / 1_000_000;
                assertEquals(0, migration.migrate().migrationsExecuted);
                String id = scalar(sql, "select instance_id from lakehouse_realm where realm_id=1 "
                        + "and realm_key='DEFAULT' and realm_revision=1 and state_value='ACTIVE'");
                assertNotNull(UUID.fromString(id));
                if (before != null) {
                    assertEquals(before, id);
                }
                String schema = vendor.equals("mysql") ? "database()" : "current_schema()";
                assertEquals("43", scalar(sql, "select count(*) from information_schema.columns where table_schema="
                        + schema + " and table_name like 'lakehouse_%' and column_name='realm_id' and is_nullable='NO'"));
                if (!fresh) {
                    assertEquals("7", scalar(sql, "select entity_version from lakehouse_catalog "
                            + "where id='legacy' and realm_id=1 and prefix_value='legacy'"));
                    assertEquals("role-id", scalar(sql, "select principal_role_id from lakehouse_principal_role_grant "
                            + "where id='grant-id' and principal_id='principal-id' and realm_id=1"));
                }
                sql.executeUpdate("insert into lakehouse_catalog (id,prefix_value,entity_version,storage_config_json) "
                        + "values ('writer','writer',1,'{\"storageType\":\"FILE\",\"allowedLocations\":[]}')");
                assertEquals("1", scalar(sql, "select realm_id from lakehouse_catalog where id='writer'"));
                assertThrows(SQLException.class, () -> sql.executeUpdate(
                        "update lakehouse_catalog set realm_id=2 where id='writer'"));
                System.out.printf("REALM %s %s elapsed=%dms%n", vendor, name, elapsed);
            }
        }
    }

    private static String scalar(Statement sql, String query) throws SQLException {
        try (var rows = sql.executeQuery(query)) {
            assertTrue(rows.next(), query);
            String value = rows.getString(1);
            assertFalse(rows.next(), query);
            return value;
        }
    }
}
