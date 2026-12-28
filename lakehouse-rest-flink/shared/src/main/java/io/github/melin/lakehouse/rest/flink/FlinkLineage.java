// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.flink;

import org.apache.flink.api.common.RuntimeExecutionMode;
import org.apache.flink.configuration.ExecutionOptions;
import org.apache.flink.core.execution.JobClient;
import org.apache.flink.core.execution.SavepointFormatType;
import org.apache.flink.runtime.util.EnvironmentInformation;
import org.apache.flink.shaded.jackson2.com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.flink.table.api.TableEnvironment;
import org.apache.flink.table.api.internal.TableEnvironmentInternal;
import org.apache.flink.table.operations.SinkModifyOperation;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/** 单条 INSERT 的显式执行入口。保留已提交的 Report 即可独立重试 HTTP，不重跑 SQL。 */
public final class FlinkLineage {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final JobClient job;
    private final FlinkInsertPlan plan;
    private final String sqlHash;
    private final long startedAt;
    private final boolean streaming;

    private FlinkLineage(TableEnvironment env, String sql) {
        var internal = (TableEnvironmentInternal) env;
        var operations = internal.getParser().parse(sql);
        if (operations.size() != 1 || !(operations.get(0) instanceof SinkModifyOperation insert)) {
            throw new IllegalArgumentException("Expected a single INSERT SELECT");
        }
        plan = FlinkInsertPlan.resolve(insert);
        sqlHash = hash(sql);
        startedAt = System.currentTimeMillis();
        streaming = env.getConfig().get(ExecutionOptions.RUNTIME_MODE) != RuntimeExecutionMode.BATCH;
        job = internal.executeInternal(List.of(insert)).getJobClient().orElseThrow();
    }

    public static FlinkLineage submit(TableEnvironment env, String sql) {
        return new FlinkLineage(env, sql);
    }

    public JobClient job() {
        return job;
    }

    public Report awaitBatch() throws ExecutionException, InterruptedException {
        if (streaming) throw new IllegalStateException("Streaming jobs require a commit boundary");
        job.getJobExecutionResult().get();
        return report("BATCH", job.getJobID().toString());
    }

    public record Stopped(String savepoint, Report report) {}

    public Stopped stopWithSavepoint(String directory) throws ExecutionException, InterruptedException {
        if (!streaming) throw new IllegalStateException("Expected a streaming job");
        String path = job.stopWithSavepoint(false, directory, SavepointFormatType.CANONICAL).get();
        return new Stopped(path, committed(path));
    }

    /** 仅由已确认 sink 提交的回调调用。恢复后沿用相同作业标识与检查点，不使用尝试号。 */
    public Report committed(String commitKey) {
        if (!streaming || commitKey == null || commitKey.isBlank()) {
            throw new IllegalArgumentException("Expected a stable stream commit identity");
        }
        return report("STREAMING", commitKey);
    }

    private Report report(String mode, String key) {
        var runId = hash("FLINK\n" + mode + "\n" + plan.target() + "\n" + key);
        var run = JSON.createObjectNode();
        run.put("runId", runId).put("engine", "FLINK").put("engineVersion", EnvironmentInformation.getVersion())
                .put("mode", mode).put("statementType", "INSERT").put("sqlHash", sqlHash)
                .put("writeMode", plan.overwrite() ? "OVERWRITE" : "APPEND")
                .put("startedAt", startedAt).put("finishedAt", System.currentTimeMillis());
        var sources = run.putArray("sources");
        for (String source : plan.sources()) sources.addObject().put("table", source).put("kind", "TABLE");
        var target = run.putArray("targets").addObject().put("table", plan.target());
        if (plan.edges().isEmpty()) {
            run.putObject("attributes").put("flink.degradation", "UNSUPPORTED_PROJECTION");
        } else {
            var columns = target.putArray("columns");
            for (var edge : plan.edges()) {
                columns.addObject().put("targetColumn", edge.targetColumn()).put("kind", "DIRECT")
                        .putArray("sources").addObject().put("table", edge.source()).put("column", edge.column());
            }
        }
        return new Report(runId, JSON.valueToTree(Map.of("runs", List.of(run))).toString());
    }

    public record Report(String runId, String body) {
        public void send(URI managementBase, String token) throws IOException, InterruptedException {
            var request = HttpRequest.newBuilder(URI.create(managementBase + "/lineage/runs"))
                    .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("Lineage " + runId + " HTTP " + response.statusCode());
            }
        }
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
