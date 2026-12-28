package io.github.melin.lakehouse.rest.flink;

import org.apache.paimon.catalog.Identifier;
import org.apache.paimon.flink.FlinkCatalog;
import org.apache.paimon.fs.Path;
import org.apache.paimon.table.FileStoreTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** 在同一个 Flink Catalog 和 FileIO 上跨越首票过期时间，防止重建客户端掩盖续期失败。 */
@EnabledIfSystemProperty(named = "lakehouse.refresh.port", matches = "[0-9]+")
class FlinkStorageRefreshTests {
    private final String base = "http://127.0.0.1:" + System.getProperty("lakehouse.refresh.port");

    private long report(String key) throws Exception {
        try (var input = URI.create(base + "/" + key).toURL().openStream()) {
            return Long.parseLong(new String(input.readAllBytes(), StandardCharsets.UTF_8).trim());
        }
    }

    @Test
    void refreshesBeforeExpiration() throws Exception {
        var env = FlinkE2eSupport.batchEnvironment();
        FlinkE2eSupport.execute(env, LakehouseRestFlinkCatalogs.createCatalogIfNotExists("pa",
                LakehouseRestFlinkCatalogs.paimonOptions(base, "pa", "root")));
        var catalog = (FlinkCatalog) env.getCatalog("pa").orElseThrow();
        try {
            var table = (FileStoreTable) catalog.catalog().getTable(Identifier.create("db", "orders"));
            var io = table.fileIO();
            Path probe = new Path(table.location().toString() + "/probe");
            long first = 0;
            for (int attempt = 0; attempt < 3; attempt++) {
                if (attempt > 0) {
                    long offset = attempt == 1 ? -4000L : 500L;
                    Thread.sleep(Math.max(0L, first + offset - System.currentTimeMillis()));
                }
                try (var stream = io.newInputStream(probe)) {
                    assertEquals("refresh-ok", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                }
                long expiry = report("report/reads/pa");
                assertEquals(report("report/calls/pa"), expiry);
                assertTrue(expiry > System.currentTimeMillis());
                if (attempt == 0) {
                    first = expiry;
                    assertTrue(first - System.currentTimeMillis() <= 12000);
                } else {
                    assertTrue(expiry > first);
                    assertEquals(attempt == 1, System.currentTimeMillis() < first);
                }
                System.out.println("Flink Paimon read " + attempt + " expires=" + expiry);
            }
            assertEquals(1, report("completed/flink." + System.getProperty("lakehouse.refresh.flink") + ".0"));
        } finally {
            catalog.close();
        }
    }
}
