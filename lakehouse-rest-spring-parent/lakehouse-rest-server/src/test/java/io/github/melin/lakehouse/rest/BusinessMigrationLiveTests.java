package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@EnabledIfSystemProperty(named = "frs.business", matches = "true")
class BusinessMigrationLiveTests {
    @ParameterizedTest
    @ValueSource(strings = {"mysql", "postgresql"})
    void upgrade(String vendor) throws Exception {
        var store = CoordinationLiveTests.store(vendor);
        var db = "frs_upgrade";
        store.migration(db, 14).migrate();
        try (var connection = store.connect(db); var sql = connection.createStatement()) {
            sql.executeUpdate("insert into lakehouse_catalog (id,prefix_value,entity_version,storage_config_json) "
                    + "values ('legacy','legacy',7,'{\"storageType\":\"FILE\",\"allowedLocations\":[]}')");
            var migration = store.migration(db, 15);
            long start = System.nanoTime();
            assertEquals(1, migration.migrate().migrationsExecuted);
            System.out.printf("%s %s V15 %d ms%n", vendor, connection.getMetaData().getDatabaseProductVersion(),
                    (System.nanoTime() - start) / 1_000_000);
            sql.executeUpdate("insert into lakehouse_business_domain (id,owner,revision,document) "
                    + "values ('orders','alice',1,'{\"grants\":{},\"versions\":[]}')");
            assertEquals(0, migration.migrate().migrationsExecuted);
            var split = store.migration(db, 16);
            start = System.nanoTime();
            assertEquals(1, split.migrate().migrationsExecuted);
            System.out.printf("%s V16 %d ms%n", vendor, (System.nanoTime() - start) / 1_000_000);
            assertEquals(0, split.migrate().migrationsExecuted);
            String insert = "insert into lakehouse_business_version "
                    + "(domain_id,definition_key,version_no,domain_revision,payload) values ('orders','order',1,2,'{}')";
            sql.executeUpdate(insert);
            assertThrows(java.sql.SQLException.class, () -> sql.executeUpdate(insert));
            var knowledge = store.migration(db, 17);
            assertEquals(1, knowledge.migrate().migrationsExecuted);
            sql.executeUpdate("insert into lakehouse_business_source (id,document) values ('orders/guide','{}')");
            assertEquals(0, knowledge.migrate().migrationsExecuted);
            for (int target : new int[]{18,19}) {
                var migrationStep = store.migration(db,target);
                assertEquals(1,migrationStep.migrate().migrationsExecuted);
                assertEquals(0,migrationStep.migrate().migrationsExecuted);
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
            sql.executeUpdate("insert into lakehouse_business_source_event (source_id,actor,action,checked_at) "
                    + "values ('orders/guide','alice','SYNC',1)");
            sql.executeUpdate("insert into lakehouse_business_usage (id,domain_id,request_id,document,revision) "
                    + "values ('r/orders','orders','r','{}',0)");
            sql.executeUpdate("insert into lakehouse_business_issue (id,domain_id,document,revision) "
                    + "values ('ticket','orders','{}',0)");
            try (var rows = sql.executeQuery("select entity_version,revision,document from lakehouse_catalog "
                    + "cross join lakehouse_business_domain where lakehouse_catalog.id='legacy' and lakehouse_business_domain.id='orders'")) {
                assertTrue(rows.next());
                assertEquals(7, rows.getLong(1));
                assertEquals(1, rows.getLong(2));
                assertEquals("{\"grants\":{},\"versions\":[]}", rows.getString(3));
            }
        }
    }
}
