package io.github.melin.lakehouse.rest.flink;

import io.github.melin.lakehouse.rest.engine.storage.CloudProbe;
import io.github.melin.lakehouse.rest.engine.storage.IcebergSessionIO;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.apache.flink.table.functions.ScalarFunction;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.paimon.catalog.Identifier;
import org.apache.paimon.table.FileStoreTable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "cloud.refresh.port", matches = "[0-9]+")
public class CloudRefreshTests {
    public static final class Transfer extends ScalarFunction {
        private final String base;
        private final ArrayList<CloudProbe> probes;

        public Transfer(String base, ArrayList<CloudProbe> probes) {
            this.base = base;
            this.probes = probes;
        }

        @Override
        public boolean isDeterministic() { return false; }

        public Integer eval(Long id) throws Exception {
            return CloudProbe.run(base, probes);
        }
    }

    @Test
    void renewInsideTask() throws Exception {
        String base = "http://127.0.0.1:" + System.getProperty("cloud.refresh.port");
        var env = FlinkE2eSupport.batchEnvironment();
        var names = List.of("paobs", "pacos", "icobs", "iccos");
        var probes = new ArrayList<CloudProbe>();
        try {
            for (String name : names) {
                boolean paimon = name.startsWith("pa");
                var options = new HashMap<>(paimon ? LakehouseRestFlinkCatalogs.paimonOptions(base, name, "root")
                        : LakehouseRestFlinkCatalogs.icebergOptions(base, name, "root"));
                if (!paimon) {
                    options.put("io-impl", IcebergSessionIO.class.getName());
                    options.put("header.X-Iceberg-Access-Delegation", "vended-credentials");
                }
                FlinkE2eSupport.execute(env, LakehouseRestFlinkCatalogs.createCatalogIfNotExists(name, options));
                var catalog = env.getCatalog(name).orElseThrow();
                if (paimon) {
                    var client = ((org.apache.paimon.flink.FlinkCatalog) catalog).catalog();
                    probes.add(new CloudProbe((FileStoreTable) client.getTable(Identifier.create("db", "orders"))));
                } else {
                    var client = ((org.apache.iceberg.flink.FlinkCatalog) catalog).catalog();
                    probes.add(new CloudProbe(client.loadTable(TableIdentifier.of("db", "orders"))));
                }
            }
            env.createTemporarySystemFunction("cloud_transfer", new Transfer(base, probes));
            try (var rows = env.executeSql("SELECT cloud_transfer(x) FROM (VALUES (CAST(1 AS BIGINT))) AS t(x)")
                    .collect()) {
                Assertions.assertEquals(4, rows.next().getField(0));
            }
        } finally {
            for (String name : names) env.getCatalog(name).ifPresent(c -> c.close());
        }
    }
}
