package io.github.melin.lakehouse.rest.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** V22. Freeze this list at V21. Retired business tables are never accessed by the server. */
public abstract class DefaultRealmMigration extends BaseJavaMigration {
    private static final List<String> TABLES = List.of(
            "lakehouse_audit_event",
            "lakehouse_branch",
            "lakehouse_catalog",
            "lakehouse_catalog_execution_cluster",
            "lakehouse_column_mask",
            "lakehouse_column_tag",
            "lakehouse_consumer",
            "lakehouse_data_policy",
            "lakehouse_database",
            "lakehouse_function",
            "lakehouse_group_role_mapping",
            "lakehouse_lance_table_version",
            "lakehouse_lineage_column_edge",
            "lakehouse_lineage_run",
            "lakehouse_lineage_table_edge",
            "lakehouse_oidc_settings",
            "lakehouse_optimization_job",
            "lakehouse_optimization_job_item",
            "lakehouse_partition",
            "lakehouse_permission_assignment",
            "lakehouse_principal",
            "lakehouse_principal_role",
            "lakehouse_principal_role_grant",
            "lakehouse_quality_rule_version",
            "lakehouse_quality_run",
            "lakehouse_quality_schedule",
            "lakehouse_scan_receipt",
            "lakehouse_scheduler_lease",
            "lakehouse_semantic_view",
            "lakehouse_sensitive_type",
            "lakehouse_sensitivity_finding",
            "lakehouse_sensitivity_scan",
            "lakehouse_sensitivity_schedule",
            "lakehouse_sensitivity_suppression",
            "lakehouse_side_effect_outbox",
            "lakehouse_snapshot",
            "lakehouse_table",
            "lakehouse_table_optimization",
            "lakehouse_table_schema",
            "lakehouse_tag",
            "lakehouse_tag_mask_binding",
            "lakehouse_view");

    @Override
    public void migrate(Context context) throws SQLException {
        Connection db = context.getConnection();
        try (var sql = db.createStatement()) {
            sql.execute("""
                    create table if not exists lakehouse_realm (
                        realm_id bigint primary key check (realm_id = 1),
                        instance_id varchar(36) not null,
                        realm_key varchar(64) not null unique,
                        realm_revision bigint not null,
                        state_value varchar(16) not null
                    )
                    """);
            // MySQL DDL commits independently. Preserve the instance ID on an operator-approved retry.
            try (var seed = db.prepareStatement("""
                    insert into lakehouse_realm (realm_id, instance_id, realm_key, realm_revision, state_value)
                    select 1, ?, 'DEFAULT', 1, 'ACTIVE' where not exists (select 1 from lakehouse_realm)
                    """)) {
                seed.setString(1, UUID.randomUUID().toString());
                seed.executeUpdate();
            }
            try (var rows = sql.executeQuery("select * from lakehouse_realm")) {
                if (!rows.next() || rows.getLong("realm_id") != 1 || !"DEFAULT".equals(rows.getString("realm_key"))
                        || !"ACTIVE".equals(rows.getString("state_value")) || rows.getLong("realm_revision") != 1
                        || rows.next()) {
                    throw new SQLException("V22 requires a single active DEFAULT realm");
                }
            }
            for (String table : TABLES) {
                if (!hasRealmColumn(db, table)) {
                    // Constant default covers pre-existing rows and writes by a rolling V21 replica.
                    sql.execute("alter table " + table
                            + " add column realm_id bigint default 1 not null check (realm_id = 1)");
                }
            }
        }
    }

    private static boolean hasRealmColumn(Connection db, String table) throws SQLException {
        try (var columns = db.getMetaData().getColumns(db.getCatalog(), db.getSchema(), table, "realm_id")) {
            while (columns.next()) {
                if (!table.equals(columns.getString("TABLE_NAME")) || !"realm_id".equals(columns.getString("COLUMN_NAME"))) {
                    continue;
                }
                if (columns.getInt("DATA_TYPE") != java.sql.Types.BIGINT || columns.getInt("NULLABLE") != 0
                        || !"1".equals(columns.getString("COLUMN_DEF"))) {
                    throw new SQLException("Incompatible realm_id on " + table);
                }
                return true;
            }
        }
        return false;
    }
}
