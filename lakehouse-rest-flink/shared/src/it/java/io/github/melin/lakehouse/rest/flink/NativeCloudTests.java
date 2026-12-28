package io.github.melin.lakehouse.rest.flink;

import io.github.melin.lakehouse.rest.engine.storage.CloudProbe;
import io.github.melin.lakehouse.rest.engine.storage.IcebergSessionIO;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "cloud.native.port", matches = "[0-9]+")
public class NativeCloudTests {
    @Test
    void insertAndScan() throws Exception {
        String base = "http://127.0.0.1:" + System.getProperty("cloud.native.port");
        var env = FlinkE2eSupport.batchEnvironment();
        var names = List.of(System.getProperty("cloud.tables", "paobs,pacos,icobs,iccos").split(","));
        env.getConfig().getConfiguration().setString("parallelism.default", "1");
        String numbers = java.util.stream.IntStream.range(0, 100)
                .mapToObj(i -> "(" + i + ")").collect(java.util.stream.Collectors.joining(","));
        String source = "(SELECT CAST(a.x * 100 + b.x AS BIGINT) AS id FROM (VALUES " + numbers
                + ") AS a(x) CROSS JOIN (VALUES " + numbers + ") AS b(x)) AS seed";
        try (var transport = CloudProbe.localSql(base)) {
            for (String name : names) {
                boolean paimon = name.startsWith("pa");
                var options = new HashMap<>(paimon ? LakehouseRestFlinkCatalogs.paimonOptions(base, name, "root")
                        : LakehouseRestFlinkCatalogs.icebergOptions(base, name, "root"));
                if (!paimon) {
                    options.put("io-impl", IcebergSessionIO.class.getName());
                    options.put("header.X-Iceberg-Access-Delegation", "vended-credentials");
                }
                FlinkE2eSupport.execute(env, LakehouseRestFlinkCatalogs.createCatalogIfNotExists(name, options));
                String table = name + ".db.orders";
                FlinkE2eSupport.execute(env, CloudProbe.insert(table, source));
                var rows = FlinkE2eSupport.query(env, CloudProbe.scan(table));
                Assertions.assertEquals(1, rows.size());
                CloudProbe.verifySql(base, name, rows.get(0)::getField);
            }
        } finally {
            for (String name : names) env.getCatalog(name).ifPresent(c -> c.close());
        }
    }
}
