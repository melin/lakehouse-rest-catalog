// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.flink;

import org.apache.flink.runtime.util.EnvironmentInformation;
import org.apache.flink.shaded.jackson2.com.fasterxml.jackson.databind.JsonNode;
import org.apache.flink.shaded.jackson2.com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.flink.table.api.EnvironmentSettings;
import org.apache.flink.table.api.TableEnvironment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.util.UUID;

import static io.github.melin.lakehouse.rest.flink.FlinkE2eSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Timeout(180)
class FlinkLineageTests {
    private static final String API = "/api/management/v1/lineage";
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path checkpoints;

    @Test
    void paimon() throws Exception {
        verify("PAIMON");
    }

    @Test
    void iceberg() throws Exception {
        verify("ICEBERG");
    }

    private void verify(String format) throws Exception {
        assumeTrue(available());
        String version = EnvironmentInformation.getVersion();
        assertTrue(version.equals("1.20.5") || version.equals("2.3.0"), version);
        String catalog = "fl_" + format.toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        String db = catalog + ".flow";
        String source = db + ".src";
        String target = db + ".dest";
        boolean ice = format.equals("ICEBERG");
        ensureCatalog(catalog, format);
        String ddl = LakehouseRestFlinkCatalogs.createCatalogIfNotExists(catalog, ice
                ? LakehouseRestFlinkCatalogs.icebergOptions(catalogUrl(), catalog, token())
                : LakehouseRestFlinkCatalogs.paimonOptions(catalogUrl(), catalog, token()));
        TableEnvironment env = batchEnvironment();
        env.getConfig().getConfiguration().setString("parallelism.default", "1");
        execute(env, ddl);
        execute(env, "CREATE DATABASE " + db);
        String options = ice ? " WITH ('format-version'='2')" : " WITH ('bucket'='-1')";
        execute(env, "CREATE TABLE " + source + " (a INT, b INT)" + options);
        execute(env, "CREATE TABLE " + target + " (x INT, y INT)" + options);
        execute(env, "INSERT INTO " + source + " VALUES (1, 10)");
        String sql = "INSERT INTO " + target + " SELECT b AS renamed, a FROM " + source;
        var first = FlinkLineage.submit(env, sql).awaitBatch();
        assertEquals(10, query(env, "SELECT x FROM " + target).get(0).getField(0));
        publish(first);
        var original = detail(first, "BATCH");
        assertProjection(original, source, "b", "a");
        assertEquals(409, send("POST", API + "/runs", first.body().replace("\"column\":\"b\"", "\"column\":\"a\"")).statusCode());
        assertEquals(403, sendAs("POST", API + "/runs", first.body(), "denied").statusCode());
        assertEquals(404, sendAs("GET", API + "/runs/" + first.runId(), null, "denied").statusCode());

        var second = FlinkLineage.submit(env, sql.replace("b AS renamed, a", "a, b")).awaitBatch();
        publish(second);
        assertProjection(detail(second, "BATCH"), source, "a", "b");
        assertEquals(original, detail(first, "BATCH"));
        checkCount(target, source, 2);
        var computed = FlinkLineage.submit(env, sql.replace("b AS", "b + 1 AS")).awaitBatch();
        publish(computed);
        var degraded = detail(computed, "BATCH");
        assertFalse(degraded.at("/targets/0").hasNonNull("columns"));
        assertEquals("UNSUPPORTED_PROJECTION", degraded.at("/attributes/flink.degradation").asText());
        checkCount(target, source, 3);
        assertEquals(original, detail(first, "BATCH"));
        stream(env, ddl, source, target, ice, options);

        String policy = "/api/management/v1/policies/tables/" + catalog + "/flow/src";
        var hidden = send("PUT", policy, "{\"hiddenColumns\":[\"b\"]}");
        assertEquals(200, hidden.statusCode(), hidden.body());
        var filtered = detail(first, "BATCH").at("/targets/0/columns");
        assertEquals(1, filtered.size(), filtered.toString());
        assertEquals("y", filtered.at("/0/targetColumn").asText());
        assertEquals("a", filtered.at("/0/sources/0/column").asText());
        System.out.println("Verified Flink " + version + " / " + format + " batch, savepoint recovery and ACL");
    }

    private void publish(FlinkLineage.Report report) throws Exception {
        report.send(URI.create(managementUrl()), token());
        var replay = send("POST", API + "/runs", report.body());
        assertEquals(200, replay.statusCode(), replay.body());
        assertEquals(1, JSON.readTree(replay.body()).path("deduplicated").asInt());
    }

    private JsonNode detail(FlinkLineage.Report report, String mode) throws Exception {
        var response = send("GET", API + "/runs/" + report.runId(), null);
        assertEquals(200, response.statusCode(), response.body());
        var result = JSON.readTree(response.body());
        assertEquals("AVAILABLE", result.path("columnSnapshotStatus").asText());
        assertEquals("FLINK", result.at("/summary/engine").asText());
        assertEquals(EnvironmentInformation.getVersion(), result.at("/summary/engineVersion").asText());
        assertEquals(mode, result.at("/summary/mode").asText());
        return result;
    }

    private void assertProjection(JsonNode run, String source, String x, String y) {
        var columns = run.at("/targets/0/columns");
        assertEquals(2, columns.size(), run.toString());
        assertEquals("x", columns.at("/0/targetColumn").asText());
        assertEquals(source, columns.at("/0/sources/0/table").asText());
        assertEquals(x, columns.at("/0/sources/0/column").asText());
        assertEquals("y", columns.at("/1/targetColumn").asText());
        assertEquals(y, columns.at("/1/sources/0/column").asText());
    }

    private void checkCount(String target, String source, int count) throws Exception {
        var graph = send("GET", API + "/tables?ref=" + target + "&engine=FLINK&direction=upstream", null);
        var edges = JSON.readTree(graph.body()).path("edges");
        assertEquals(1, edges.size(), graph.body());
        assertEquals(source, edges.at("/0/source").asText());
        assertEquals(target, edges.at("/0/target").asText());
        assertEquals(count, edges.at("/0/runCount").asInt());
    }

    private void stream(TableEnvironment batch, String ddl, String source, String target,
                        boolean ice, String options) throws Exception {
        target += "_stream";
        execute(batch, "CREATE TABLE " + target + " (x INT, y INT)" + options);
        String sql = "INSERT INTO " + target + " SELECT b AS renamed, a FROM " + source
                + (ice ? " /*+ OPTIONS('streaming'='true','monitor-interval'='1s') */" : "");
        FlinkLineage.Stopped previous = null;
        for (int round = 0; round <= 2; round++) {
            TableEnvironment env = TableEnvironment.create(EnvironmentSettings.inStreamingMode());
            var conf = env.getConfig().getConfiguration();
            conf.setString("parallelism.default", "1");
            conf.setString("execution.checkpointing.interval", round == 0 ? "5min" : "1s");
            if (previous != null) {
                conf.setString("execution.savepoint.path", previous.savepoint());
                conf.setString("execution.state-recovery.path", previous.savepoint());
                execute(batch, "INSERT INTO " + source + " VALUES (2, 20)");
            }
            execute(env, ddl);
            var stream = FlinkLineage.submit(env, sql);
            // 先在首个检查点前取消，下一次正常提交，最后从保存点恢复。
            if (round == 0) {
                stream.job().cancel().get();
                assertThrows(java.util.concurrent.ExecutionException.class, () -> stream.job().getJobExecutionResult().get());
                assertTrue(query(batch, "SELECT * FROM " + target).isEmpty());
                var history = send("GET", API + "/runs?ref=" + target + "&engine=FLINK", null);
                assertEquals(200, history.statusCode());
                assertTrue(JSON.readTree(history.body()).path("runs").isArray(), history.body());
                assertEquals(0, JSON.readTree(history.body()).path("runs").size());
                continue;
            }
            boolean stopped = false;
            try {
                if (previous != null) {
                    var replay = stream.committed(previous.savepoint());
                    assertEquals(previous.report().runId(), replay.runId());
                    publish(replay);
                }
                long deadline = System.nanoTime() + 45_000_000_000L;
                while (query(batch, "SELECT * FROM " + target).size() < round) {
                    if (stream.job().getJobStatus().get().isGloballyTerminalState()) {
                        stream.job().getJobExecutionResult().get();
                        fail("Expected an unbounded job");
                    }
                    assertTrue(System.nanoTime() < deadline, "No checkpoint commit for " + target);
                    Thread.sleep(1000);
                }
                previous = stream.stopWithSavepoint(checkpoints.toUri().toString());
                stopped = true;
                publish(previous.report());
                assertProjection(detail(previous.report(), "STREAMING"), source, "b", "a");
                checkCount(target, source, round);
            } finally {
                if (!stopped) stream.job().cancel();
            }
        }
        var rows = query(batch, "SELECT x FROM " + target + " ORDER BY x");
        assertEquals(2, rows.size(), rows.toString());
        assertEquals(10, rows.get(0).getField(0));
        assertEquals(20, rows.get(1).getField(0));
    }
}
