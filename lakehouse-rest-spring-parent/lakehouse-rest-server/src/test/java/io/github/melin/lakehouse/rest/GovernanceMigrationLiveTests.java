// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@EnabledIfSystemProperty(named = "frs.governance", matches = "true")
class GovernanceMigrationLiveTests {
    @ParameterizedTest
    @ValueSource(strings = {"mysql", "postgresql"})
    void upgrade(String vendor) throws Exception {
        var store = CoordinationLiveTests.store(vendor);
        var db = "frs_upgrade";
        store.migration(db, 14).migrate();
        try (var connection = store.connect(db); var sql = connection.createStatement()) {
            sql.executeUpdate("insert into lakehouse_catalog (id,prefix_value,entity_version,storage_config_json) "
                    + "values ('legacy','legacy',7,'{\"storageType\":\"FILE\",\"allowedLocations\":[]}')");
            for (int target = 15; target <= 19; target++) {
                var migration = store.migration(db, target);
                assertEquals(1, migration.migrate().migrationsExecuted);
                assertEquals(0, migration.migrate().migrationsExecuted);
            }
            sql.executeUpdate("insert into lakehouse_data_policy (enabled_flag,entity_version,enforced_scope,"
                    + "catalog_name,full_name_hash,table_name,database_name) values "
                    + "(true,1,'engine','legacy','test','orders','sales')");
            var binding = store.migration(db, 20);
            assertEquals(1, binding.migrate().migrationsExecuted);
            assertEquals(0, binding.migrate().migrationsExecuted);
            sql.executeUpdate("insert into lakehouse_sensitivity_scan "
                    + "(id,catalog_name,scope,mode,execution,status_value,trigger_type,sample_size,"
                    + "columns_scanned,findings_created,tables_failed,tables_scanned) "
                    + "values ('old','legacy','CATALOG','SAMPLED','SPARK','SUCCEEDED','MANUAL',100,7,0,0,2)");
            var plans = store.migration(db, 21);
            assertEquals(1, plans.migrate().migrationsExecuted);
            assertEquals(0, plans.migrate().migrationsExecuted);
            try (var rows = sql.executeQuery("select plan_json,columns_scanned from lakehouse_sensitivity_scan where id='old'")) {
                assertTrue(rows.next());
                assertNull(rows.getString(1));
                assertEquals(7, rows.getInt(2));
            }
            assertEquals(1, sql.executeUpdate("update lakehouse_sensitivity_scan set plan_json='{}' where id='old'"));
            try (var rows = sql.executeQuery("select field_binding from lakehouse_data_policy where full_name_hash='test'")) {
                assertTrue(rows.next());
                assertNull(rows.getString(1));
            }
            assertEquals(1, sql.executeUpdate("update lakehouse_data_policy set field_binding='{}' where full_name_hash='test'"));
            try (var rows = sql.executeQuery("select entity_version from lakehouse_catalog where id='legacy'")) {
                assertTrue(rows.next());
                assertEquals(7, rows.getLong(1));
            }
        }
    }
}
