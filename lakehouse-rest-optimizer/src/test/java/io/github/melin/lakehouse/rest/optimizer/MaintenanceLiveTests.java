// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.optimizer;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.melin.lakehouse.rest.optimizer.SparkSessions.Format;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;
import org.apache.spark.scheduler.SparkListener;
import org.apache.spark.scheduler.SparkListenerJobStart;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/** 只对本机独立 H2 服务的临时仓库执行维护，调度端用回环 HTTP 接收执行器报告。 */
@EnabledIfSystemProperty(named = "maintenance.port", matches = "[0-9]+")
class MaintenanceLiveTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String base = "http://127.0.0.1:" + System.getProperty("maintenance.port");
    private String catalog = "opt" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    private String target;
    private String control;
    @TempDir Path root;
    private boolean lifecycle;

    /** 各版本在单独的 Spark JVM 中运行，避免混用两套 Scala 运行时。 */
    public static void main(String[] args) throws Exception {
        var test = new MaintenanceLiveTests();
        test.lifecycle = true;
        test.root = Files.createTempDirectory(Path.of("").toAbsolutePath(), "warehouse-");
        Format format = Format.valueOf(args[0]);
        if (args.length == 2) {
            test.recover(format);
        } else {
            test.verify(format);
        }
        System.out.println("LIFECYCLE_OK " + args[0]);
    }

    record Checkpoint(String catalog, String directory, String sql, List<String> files, List<String> control) {}

    private void recover(Format format) throws Exception {
        var checkpoint = json.readValue(Path.of("checkpoint.json").toFile(), Checkpoint.class);
        catalog = checkpoint.catalog();
        root = Path.of(checkpoint.directory());
        // 故障前已提交但未确认，再次执行同一条语句。
        var spark = open(format);
        try {
            spark.sql(checkpoint.sql()).collect();
            partialDeletion(spark, format, checkpoint);
            assertEquals(checkpoint.files(), dataFiles());
            assertEquals(checkpoint.control(), listing("control"));
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L), ids(spark, catalog + ".shop.orders"));
            assertEquals(List.of(99L), ids(spark, catalog + ".shop.control"));
            Files.delete(Path.of("checkpoint.json"));
            System.out.println("RECOVERY_OK " + format);
        } finally {
            spark.stop();
        }
    }

    // 在本地文件系统复现两次删除只完成一次。恢复时由各引擎自己判断剩余文件能否回收。
    private void partialDeletion(SparkSession spark, Format format, Checkpoint checkpoint) throws Exception {
        Path sample = Path.of(checkpoint.files().get(0));
        Path dir = sample.getParent().toRealPath();
        assertTrue(dir.startsWith(root.toRealPath()));
        String suffix = format == Format.LANCE ? ".lance" : "-0.parquet";
        Path removed = Files.copy(sample, dir.resolve("data-" + UUID.randomUUID() + suffix));
        Path leftover = Files.copy(sample, dir.resolve("data-" + UUID.randomUUID() + suffix));
        if (format != Format.LANCE) {
            Files.setLastModifiedTime(leftover, FileTime.from(Instant.now().minusSeconds(7 * 86400L)));
        }
        Files.delete(removed);
        var original = Files.getPosixFilePermissions(dir);
        try {
            Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
            assertThrows(java.nio.file.AccessDeniedException.class, () -> Files.delete(leftover));
        } finally {
            Files.setPosixFilePermissions(dir, original);
        }
        assertTrue(Files.exists(leftover));
        var options = Map.of("older-than-hours", "96", "dry-run", "false");
        String cleanup = switch (format) {
            case PAIMON -> PaimonProcedures.statement(catalog, "orphan", "shop.orders", options, Instant.now());
            case ICEBERG -> IcebergProcedures.statement(catalog, "orphan", "shop.orders", options, Instant.now());
            case LANCE -> checkpoint.sql();
        };
        for (int i = 0; i < 2; i++) {
            spark.sql(cleanup).collect();
            assertFalse(Files.exists(removed));
            assertEquals(format == Format.LANCE, Files.exists(leftover));
            assertTrue(dataFiles().containsAll(checkpoint.files()));
        }
        // Lance 的未验证文件受保护，只由创建它的夹具清理。
        if (format == Format.LANCE) Files.delete(leftover);
        System.out.println("PARTIAL_DELETE_OK " + format);
    }

    @Test void paimon() throws Exception { verify(Format.PAIMON); }
    @Test void iceberg() throws Exception { verify(Format.ICEBERG); }
    @Test void lance() throws Exception { verify(Format.LANCE); }

    private SparkSession open(Format format) {
        return SparkSessions.open("maintenance-live", catalog, format, base, "root");
    }

    @Test void cancelRewrite() throws Exception { verify(Format.ICEBERG, true); }

    private void verify(Format format) throws Exception {
        verify(format, false);
    }

    private void verify(Format format, boolean cancel) throws Exception {
        target = catalog + ".shop.orders";
        control = catalog + ".shop.control";
        boolean lance = format == Format.LANCE;
        var request = HttpRequest.newBuilder(URI.create(base + "/api/management/v1/catalogs"))
                .header("Authorization", "Bearer root").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"catalog":{"type":"INTERNAL","name":"%s","catalogFormat":"%s","properties":{},
                        "storageConfigInfo":{"storageType":"FILE","allowedLocations":["%s"]}}}
                        """.formatted(catalog, format, root.toUri()))).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode(), response.body());
        SparkSession spark = open(format);
        try {
            spark.sql("CREATE NAMESPACE " + catalog + ".shop").collect();
            for (String table : List.of(target, control)) {
                spark.sql("CREATE TABLE " + table + " (id BIGINT)" + (lance ? "" : " USING " + format)).collect();
            }
            spark.sql("INSERT INTO " + control + " VALUES (99)").collect();
            for (int i = 1; i <= 4; i++) {
                spark.sql("INSERT INTO " + target + " VALUES (" + i + ")").collect();
            }
            var expected = List.of(1L, 2L, 3L, 4L);
            assertEquals(expected, ids(spark, target));
            var untouched = listing("control");
            var original = dataFiles();
            var snapshots = versions(spark, format);
            long before = files(spark, format);
            Path orphan = null;
            if (!lance) {
                // 仅给这张新表注入一个超出保留窗口的未引用文件。
                try (var paths = Files.walk(root)) {
                    var data = paths.filter(p -> p.toString().contains("/orders/"))
                            .filter(p -> p.toString().endsWith(".parquet") || p.toString().endsWith(".orc"))
                            .findFirst().orElseThrow();
                    orphan = Files.writeString(data.resolveSibling("data-" + UUID.randomUUID() + "-0.parquet"), "unused");
                    Files.setLastModifiedTime(orphan, FileTime.from(Instant.now().minusSeconds(7 * 86400L)));
                }
            }
            if (cancel) {
                // 只在这次重写的 Spark 作业真正开始后取消，避免把尚未提交当成已中止。
                var context = spark.sparkContext();
                context.addSparkListener(new SparkListener() {
                    @Override
                    public void onJobStart(SparkListenerJobStart start) {
                        context.cancelJob(start.jobId(), "maintenance-test-cancel");
                    }
                });
                var failed = runBatch(format, true);
                assertEquals("FAILED", failed.path("status").asText());
                assertTrue(failed.path("errorMessage").asText().contains("cancel"), failed.toString());
                spark = open(format);
                assertEquals(expected, ids(spark, target));
                assertEquals(snapshots, versions(spark, format));
                assertEquals(before, files(spark, format));
                assertTrue(Files.exists(orphan));
                assertEquals(untouched, listing("control"));
                return;
            }
            Path pending = null;
            if (lifecycle) {
                pin(spark, format, true);
                // 新写入尚未登记的文件不能被当作过期孤儿。Lance 不清除未验证文件。
                var sample = Path.of(original.get(0));
                pending = Files.writeString(sample.resolveSibling("data-" + UUID.randomUUID()
                        + (lance ? ".lance" : "-0.parquet")), "pending");
            }
            var report = runBatch(format, false);
            System.out.println("MAINTENANCE " + format + " " + report);
            assertEquals("SUCCESS", report.path("status").asText(), report.toString());
            assertEquals(7, report.path("fence").asInt());
            spark = open(format);
            var retained = versions(spark, format);
            long after = files(spark, format);
            System.out.printf("RESULT %s files=%d->%d versions=%s->%s%n", format, before, after, snapshots, retained);
            assertEquals(expected, ids(spark, target));
            assertEquals(List.of(99L), ids(spark, control));
            assertEquals(untouched, listing("control"));
            assertTrue(retained.containsAll(snapshots));
            assertTrue(retained.size() > snapshots.size());
            assertTrue(after > 0 && after < before);
            var metrics = report.path("metrics");
            if (orphan != null) {
                assertFalse(Files.exists(orphan));
                assertEquals("1", metrics.path("orphan.deleted-files").asText());
            }
            if (format == Format.PAIMON) {
                assertEquals(before, metrics.path("compact.files-before").asLong());
                assertEquals(after, metrics.path("compact.files-after").asLong());
                assertEquals("0", metrics.path("expire.deleted-snapshots").asText());
            } else if (format == Format.ICEBERG) {
                assertEquals(before - after, metrics.path("compact.rewritten-files").asLong()
                        - metrics.path("compact.added-files").asLong());
                assertEquals("0", metrics.path("expire.deleted-data-files").asText());
            }
            if (lance) {
                assertEquals(before - after, metrics.path("compact.files-removed").asLong()
                        - metrics.path("compact.files-added").asLong());
                assertEquals(before - after, metrics.path("compact.fragments-removed").asLong()
                        - metrics.path("compact.fragments-added").asLong());
                assertEquals("0", metrics.path("expire.old-versions").asText());
                assertEquals("0", metrics.path("expire.failed-deletes").asText());
                assertTrue(metrics.has("expire.data-files-removed"));
            }
            if (lifecycle) {
                assertEquals("pending", Files.readString(pending));
                Files.delete(pending);
                verifyCleanup(spark, format, original, snapshots, untouched);
            }
        } finally {
            spark.stop();
        }
    }

    private List<String> dataFiles() throws Exception {
        return listing("orders").stream().filter(f -> f.endsWith(".parquet") || f.endsWith(".orc")
                || f.endsWith(".lance")).toList();
    }

    private void pin(SparkSession spark, Format format, boolean create) throws Exception {
        String verb = create ? "CREATE" : "DROP";
        switch (format) {
            case ICEBERG -> {
                spark.sql("ALTER TABLE " + target + " " + verb + " TAG frozen").collect();
                spark.sql("ALTER TABLE " + target + " " + verb + " BRANCH review").collect();
            }
            case PAIMON -> {
                String call = "CALL " + catalog + ".sys." + (create ? "create" : "delete");
                if (create) {
                    spark.sql(call + "_tag('shop.orders','frozen')").collect();
                    spark.sql(call + "_branch('shop.orders','review')").collect();
                    // REST 分支未物化 schema 时清理必须拒绝，主表数据不能受影响。
                    var before = dataFiles();
                    String orphan = PaimonProcedures.statement(catalog, "orphan", "shop.orders",
                            Map.of("older-than-hours", "96", "dry-run", "false"), Instant.now());
                    var failure = assertThrows(Exception.class, () -> spark.sql(orphan).collect());
                    assertTrue(failure.toString().contains("review"), failure.toString());
                    assertEquals(before, dataFiles());
                    spark.sql("CALL " + catalog + ".sys.delete_branch('shop.orders','review')").collect();
                } else {
                    spark.sql(call + "_tag('shop.orders','frozen')").collect();
                }
            }
            case LANCE -> {
                var dir = Path.of(dataFiles().get(0)).getParent().getParent();
                var dataset = Class.forName("org.lance.Dataset");
                try (var handle = (AutoCloseable) dataset.getMethod("open", String.class).invoke(null, dir.toString())) {
                    var tags = dataset.getMethod("tags").invoke(handle);
                    if (create) {
                        var version = dataset.getMethod("version").invoke(handle);
                        tags.getClass().getMethod("create", String.class, long.class).invoke(tags, "frozen", version);
                    } else {
                        tags.getClass().getMethod("delete", String.class).invoke(tags, "frozen");
                    }
                }
            }
        }
    }

    private void verifyCleanup(SparkSession spark, Format format, List<String> old, List<String> snapshots,
                               List<String> controlFiles) throws Exception {
        assertEquals(4, old.size(), old.toString());
        var compacted = dataFiles().stream().filter(f -> !old.contains(f)).toList();
        assertEquals(1, compacted.size());
        assertTrue(dataFiles().containsAll(old));
        // 使用真实过去的截止点，只在测试中平移生成 SQL 的时钟。Paimon 由引擎计算相对时间。
        Instant cutoff = Instant.now();
        Thread.sleep(1100);
        spark.sql("INSERT INTO " + target + " VALUES (5)").collect();
        spark.sql("INSERT INTO " + target + " VALUES (6)").collect();
        var protectedFiles = dataFiles().stream().filter(f -> !old.contains(f)).toList();
        assertEquals(3, protectedFiles.size());
        var now = cutoff.plusSeconds(3600);
        String sql = switch (format) {
            case PAIMON -> PaimonProcedures.statement(catalog, "expire", "shop.orders",
                    Map.of("retention-hours", "1", "retain-min", "2"), now)
                    .replace("snapshot.time-retained=1 h", "snapshot.time-retained=1 s");
            case ICEBERG -> IcebergProcedures.statement(catalog, "expire", "shop.orders",
                    Map.of("retention-hours", "1", "retain-last", "2"), now);
            case LANCE -> LanceProcedures.statement(catalog, "expire", "shop.orders",
                    Map.of("retention-hours", "1"), now);
        };
        System.out.println("EXPIRY " + sql);
        Thread.sleep(1200);
        var rows = spark.sql("SELECT id FROM " + target).toLocalIterator();
        var observed = new java.util.ArrayList<Long>();
        observed.add(rows.next().getLong(0));
        Path pinned = Path.of(old.get(0));
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        var expected = digest.digest(Files.readAllBytes(pinned));
        try (var reader = Files.newInputStream(pinned)) {
            digest.update((byte) reader.read());
            verifyPinned(spark, format, sql, old);
            digest.update(reader.readAllBytes());
            assertArrayEquals(expected, digest.digest());
        }
        pin(spark, format, false);
        System.out.println("PIN_OK " + format);
        var writer = spark.newSession();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var write = pool.submit(() -> {
                barrier.await(30, java.util.concurrent.TimeUnit.SECONDS);
                return writer.sql("INSERT INTO " + target + " VALUES (7)").collect();
            });
            barrier.await(30, java.util.concurrent.TimeUnit.SECONDS);
            spark.sql(sql).collect();
            write.get(90, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        rows.forEachRemaining(row -> observed.add(row.getLong(0)));
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L), observed.stream().sorted().toList());
        System.out.println("READER_OK " + format);
        spark.catalog().refreshTable(target);
        var current = dataFiles();
        var remaining = versions(spark, format);
        System.out.println("RETAINED " + format + " " + remaining + " files=" + current.size());
        assertTrue(java.util.Collections.disjoint(old, current), current.toString());
        assertTrue(java.util.Collections.disjoint(snapshots, remaining), remaining.toString());
        assertTrue(current.containsAll(protectedFiles));
        assertEquals(4, current.size());
        assertTrue(remaining.size() >= 2);
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L), ids(spark, target));
        spark.sql(sql).collect();
        spark.catalog().refreshTable(target);
        assertEquals(current, dataFiles());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L), ids(spark, target));
        assertEquals(List.of(99L), ids(spark, control));
        assertEquals(controlFiles, listing("control"));
        if (Boolean.getBoolean("maintenance.crash")) {
            json.writeValue(Path.of("checkpoint.json").toFile(),
                    new Checkpoint(catalog, root.toString(), sql, current, controlFiles));
            Runtime.getRuntime().halt(73);
        }
    }

    private void verifyPinned(SparkSession spark, Format format, String sql, List<String> old) throws Exception {
        if (format == Format.LANCE) {
            var failure = assertThrows(Exception.class, () -> spark.sql(sql).collect());
            assertTrue(failure.toString().toLowerCase(java.util.Locale.ROOT).contains("tag"), failure.toString());
        } else {
            spark.sql(sql).collect();
        }
        assertTrue(dataFiles().containsAll(old), "lost pinned files: " + dataFiles());
    }

    private List<Long> ids(SparkSession spark, String table) {
        return spark.sql("SELECT id FROM " + table + " ORDER BY id").collectAsList().stream()
                .map(r -> r.getLong(0)).toList();
    }

    private List<String> listing(String name) throws Exception {
        try (var paths = Files.walk(root)) {
            var result = paths.filter(Files::isRegularFile).map(Path::toString)
                    .filter(p -> p.contains("/" + name + "/") || p.contains("/" + name + ".lance/")).sorted().toList();
            assertFalse(result.isEmpty());
            return result;
        }
    }

    private JsonNode icebergSnapshots() throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + "/v1/" + catalog + "/namespaces/shop/tables/orders"))
                .header("Authorization", "Bearer root").build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return json.readTree(response.body()).at("/metadata/snapshots");
    }

    private List<String> versions(SparkSession spark, Format format) throws Exception {
        if (format == Format.LANCE) return listing("orders").stream().filter(p -> p.endsWith(".manifest"))
                .map(p -> Path.of(p).getFileName().toString()).toList();
        if (format == Format.ICEBERG) return StreamSupport.stream(icebergSnapshots().spliterator(), false)
                .map(snapshot -> snapshot.get("snapshot-id").asText()).toList();
        String table = catalog + ".shop.`orders$snapshots`";
        return spark.sql("SELECT snapshot_id FROM " + table + " ORDER BY snapshot_id").collectAsList().stream()
                .map(Row::toString).toList();
    }

    private long files(SparkSession spark, Format format) throws Exception {
        if (format == Format.LANCE) {
            var request = HttpRequest.newBuilder(URI.create(base + "/lance/v1/table/" + catalog
                    + "$shop$orders/describe?load_detailed_metadata=true"))
                    .header("Authorization", "Bearer root").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
            var body = json.readTree(HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).body());
            assertTrue(body.at("/stats/num_fragments").isNumber());
            return body.at("/stats/num_fragments").asLong();
        }
        if (format == Format.ICEBERG) {
            var snapshots = icebergSnapshots();
            return snapshots.get(snapshots.size() - 1).at("/summary/total-data-files").asLong(-1);
        }
        String table = catalog + ".shop.`orders$files`";
        return spark.sql("SELECT * FROM " + table).count();
    }

    private JsonNode runBatch(Format format, boolean cancel) throws Exception {
        boolean lance = format == Format.LANCE;
        var compact = lance ? Map.of("target-rows-per-fragment", "1048576", "max-rows-per-group", "1024",
                "materialize-deletions", "true", "materialize-deletions-threshold", "0.1", "defer-index-remap", "false")
                : Map.of("min-input-files", "2", "target-file-size-mb", "64", "max-concurrent-file-group-rewrites", "1");
        var expire = Map.of("retention-hours", "72", format == Format.PAIMON ? "retain-min" : "retain-last", "2");
        var options = lance ? Map.of("compact", compact, "expire", Map.of("retention-hours", "72"))
                : Map.of("compact", compact, "expire", expire, "orphan", Map.of("older-than-hours", "96", "dry-run", "false"));
        var actions = lance ? List.of("compact", "expire") : List.of("compact", "expire", "orphan");
        var table = new OptimizationApiClient.Table("item", target, "PENDING", options);
        var plan = new OptimizationApiClient.Plan("job", catalog, format.name(), "MANUAL", actions, List.of(table), 7);
        var result = new AtomicReference<JsonNode>();
        var reports = new java.util.concurrent.CopyOnWriteArrayList<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/optimization/jobs/job", exchange -> {
            try (exchange) {
                if (!"test".equals(exchange.getRequestHeaders().getFirst("X-Optimization-Token"))) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                if (exchange.getRequestMethod().equals("GET")) {
                    var response = result.get() == null ? plan : new OptimizationApiClient.Plan(
                            "job", catalog, format.name(), "MANUAL", actions, List.of(new OptimizationApiClient.Table(
                                    "item", target, result.get().path("status").asText(), options)), 7);
                    byte[] bytes = json.writeValueAsBytes(response);
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } else {
                    var body = json.readTree(exchange.getRequestBody());
                    reports.add(body);
                    result.compareAndSet(null, body);
                    exchange.sendResponseHeaders(lifecycle ? 503 : 204, -1);
                }
            }
        });
        server.start();
        try {
            var args = OptimizerOptions.parse(new String[]{"--job-id", "job", "--management-url",
                    "http://127.0.0.1:" + server.getAddress().getPort(), "--token", "test",
                    "--catalog-url", base, "--catalog-token", "root"});
            int code = TableOptimizerJob.run(args);
            if (lifecycle) {
                assertEquals(1, code);
                assertEquals(List.of(result.get(), result.get(), result.get()), reports);
                var before = listing("orders");
                assertEquals(0, TableOptimizerJob.run(args));
                assertEquals(3, reports.size());
                assertEquals(before, listing("orders"));
                return result.get();
            }
            assertEquals(cancel ? 1 : 0, code, () -> String.valueOf(result.get()));
            return result.get();
        } finally {
            server.stop(0);
        }
    }
}
