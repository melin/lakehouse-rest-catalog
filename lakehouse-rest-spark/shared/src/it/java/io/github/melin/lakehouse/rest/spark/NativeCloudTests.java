package io.github.melin.lakehouse.rest.spark;

import io.github.melin.lakehouse.rest.engine.storage.CloudProbe;
import io.github.melin.lakehouse.rest.engine.storage.IcebergSessionIO;
import java.util.List;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "cloud.native.port", matches = "[0-9]+")
class NativeCloudTests {
    @Test
    void insertAndScan() throws Exception {
        String base = "http://127.0.0.1:" + System.getProperty("cloud.native.port");
        var builder = SparkSession.builder().master("local[1]").appName("cloud-refresh")
                .config("spark.sql.extensions", "org.apache.paimon.spark.extensions.PaimonSparkSessionExtensions")
                .config("spark.ui.enabled", "false").config("spark.driver.host", "127.0.0.1")
                .config("spark.driver.bindAddress", "127.0.0.1");
        var names = List.of(System.getProperty("cloud.tables", "paobs,pacos,icobs,iccos").split(","));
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
        builder.config("spark.sql.shuffle.partitions", "1");
        try (var transport = CloudProbe.localSql(base); var spark = builder.getOrCreate()) {
            for (String name : names) {
                String table = name + ".db.orders";
                spark.sql(CloudProbe.insert(table, "range(10000)")).collect();
                spark.catalog().refreshTable(table);
                var rows = spark.sql(CloudProbe.scan(table)).collectAsList();
                Assertions.assertEquals(1, rows.size());
                CloudProbe.verifySql(base, name, rows.get(0)::get);
            }
        }
    }
}
