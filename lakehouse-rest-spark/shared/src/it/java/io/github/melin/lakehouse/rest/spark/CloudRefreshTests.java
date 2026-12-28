package io.github.melin.lakehouse.rest.spark;

import io.github.melin.lakehouse.rest.engine.storage.CloudProbe;
import io.github.melin.lakehouse.rest.engine.storage.IcebergSessionIO;
import java.util.ArrayList;
import java.util.List;
import org.apache.paimon.table.FileStoreTable;
import org.apache.spark.sql.api.java.UDF1;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.connector.catalog.Identifier;
import org.apache.spark.sql.connector.catalog.TableCatalog;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "cloud.refresh.port", matches = "[0-9]+")
class CloudRefreshTests {
    @Test
    void renewInsideTask() throws Exception {
        String base = "http://127.0.0.1:" + System.getProperty("cloud.refresh.port");
        var builder = SparkSession.builder().master("local[1]").appName("cloud-refresh")
                .config("spark.sql.extensions", "org.apache.paimon.spark.extensions.PaimonSparkSessionExtensions")
                .config("spark.ui.enabled", "false").config("spark.driver.host", "127.0.0.1")
                .config("spark.driver.bindAddress", "127.0.0.1");
        var names = List.of("paobs", "pacos", "icobs", "iccos");
        for (String name : names) {
            String key = "spark.sql.catalog." + name;
            builder.config(key + ".uri", base).config(key + ".warehouse", name).config(key + ".token", "root");
            if (name.startsWith("pa")) {
                builder.config(key, "org.apache.paimon.spark.SparkCatalog").config(key + ".metastore", "rest")
                        .config(key + ".data-token.enabled", "true").config(key + ".token.provider", "bear");
            } else {
                builder.config(key, "org.apache.iceberg.spark.SparkCatalog").config(key + ".type", "rest")
                        .config(key + ".rest.auth.type", "oauth2")
                        .config(key + ".header.X-Iceberg-Access-Delegation", "vended-credentials")
                        .config(key + ".io-impl", IcebergSessionIO.class.getName());
            }
        }
        try (var spark = builder.getOrCreate()) {
            var probes = new ArrayList<CloudProbe>();
            for (String name : names) {
                var catalog = (TableCatalog) spark.sessionState().catalogManager().catalog(name);
                var table = catalog.loadTable(Identifier.of(new String[]{"db"}, "orders"));
                probes.add(name.startsWith("pa")
                        ? new CloudProbe((FileStoreTable) ((org.apache.paimon.spark.SparkTable) table).table())
                        : new CloudProbe(((org.apache.iceberg.spark.source.SparkTable) table).table()));
            }
            spark.udf().register("cloud_transfer", (UDF1<Long, Integer>) id -> CloudProbe.run(base, probes),
                    org.apache.spark.sql.types.DataTypes.IntegerType);
            var rows = spark.sql("SELECT cloud_transfer(id) FROM range(1)").collectAsList();
            Assertions.assertEquals(4, rows.get(0).getInt(0));
        }
    }
}
