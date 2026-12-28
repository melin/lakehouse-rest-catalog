// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.optimizer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** 独立 Spark JVM。只通过 REST 接触服务端，标准输入传递单次回调令牌。 */
public final class RemoteScanDriver {
    public static void main(String[] args) throws Exception {
        String url = args[0];
        String catalog = args[1];
        var format = SparkSessions.Format.parse(args[2]);
        String table = catalog + ".src.contacts";
        var input = new BufferedReader(new InputStreamReader(System.in));
        if (args.length == 4) {
            var spark = SparkSessions.open("scan-fixture", catalog, format, url, "root");
            try {
                String using = format == SparkSessions.Format.LANCE ? "" : " USING " + args[2].toLowerCase();
                spark.sql("CREATE NAMESPACE " + catalog + ".src").collect();
                spark.sql("CREATE TABLE " + table + " (phone STRING, email STRING)" + using).collect();
                spark.sql("INSERT INTO " + table
                        + " SELECT CAST(13800000000L + id AS STRING), 'a@example.org' FROM range(201)").collect();
                Files.createFile(Path.of(args[3]));
                if (!"append".equals(input.readLine())) throw new IllegalStateException("missing scan");
                spark.sql("INSERT INTO " + table + " SELECT 'invalid', 'c@example.org' FROM range(201)").collect();
                if (spark.table(table).count() != 402) throw new AssertionError("latest version");
            } finally {
                spark.stop();
            }
        }
        String id = input.readLine();
        String token = input.readLine();
        String management = url + "/api/management/v1";
        try (var client = new ScanApiClient(management, token, Duration.ofSeconds(30))) {
            var spec = client.page(id, 0, 1).tables().get(0);
            if (spec.completed() != (args.length == 3) || spec.version() == null || spec.columns().size() != 1
                    || !"phone".equals(spec.columns().get(0).name())) throw new AssertionError("invalid plan");
        }
        if (SensitivityScannerJob.run(new ScannerOptions(id, management, token, "root", url)) != 0) {
            throw new AssertionError("scanner failed");
        }
    }
}
