// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.melin.lakehouse.rest.domain.entity.CatalogExecutionClusterEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogExecutionClusterRepository;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.SensitivityFindingRepository;
import io.github.melin.lakehouse.rest.domain.repo.SensitivityScanRepository;
import io.github.melin.lakehouse.rest.dto.SensitivityDtos.ScanRequest;
import io.github.melin.lakehouse.rest.service.SensitivityScanDispatcher;
import io.github.melin.lakehouse.rest.service.SensitivityScanService;
import io.github.melin.lakehouse.rest.service.submit.OptimizationJobSubmitter.JobState;
import io.github.melin.lakehouse.rest.service.submit.ScanJobSubmitter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 只替换容器编排。真实服务端与两个独立的执行进程分别验证取数回写、回执恢复。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "lakehouse.rest.auth.enabled=true", "lakehouse.rest.auth.tokens[0]=root",
        "lakehouse.rest.sensitivity.seed-builtin-types=true", "lakehouse.rest.optimization.scheduler-enabled=false"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(SensitivityPushScanTests.StubSubmitter.class)
@EnabledIfSystemProperty(named = "scan.driver", matches = ".+")
class RemoteSensitivityLiveTests {
    @Autowired MockMvc mvc;
    @Autowired CatalogRepository catalogs;
    @Autowired CatalogExecutionClusterRepository clusters;
    @Autowired SensitivityScanDispatcher dispatcher;
    @Autowired SensitivityScanService scans;
    @Autowired SensitivityScanRepository runs;
    @Autowired SensitivityFindingRepository findings;
    @Autowired ScanJobSubmitter submitter;
    @LocalServerPort int port;
    @TempDir Path dir;

    @ParameterizedTest
    @ValueSource(strings = {"PAIMON", "ICEBERG", "LANCE"})
    void pinnedScanAndResume(String format) throws Exception {
        String catalog = "scan_" + format.toLowerCase();
        mvc.perform(post("/api/management/v1/catalogs").header("Authorization", "Bearer root").contentType(MediaType.APPLICATION_JSON).content("""
                {"catalog":{"type":"INTERNAL","name":"%s","catalogFormat":"%s","properties":{},
                "storageConfigInfo":{"storageType":"FILE","allowedLocations":["%s"]}}}
                """.formatted(catalog, format, dir.toUri()))).andExpect(status().isCreated());
        var cluster = new CatalogExecutionClusterEntity();
        cluster.setId("ec-" + catalog);
        cluster.setCatalogId(catalogs.findByPrefix(catalog).orElseThrow().getId());
        cluster.setEnabled(true);
        cluster.setClusterType("SELF_HOSTED");
        cluster.setApiServer("https://127.0.0.1:6443");
        cluster.setContextName("test");
        cluster.setConfigHash("test");
        cluster.setNamespace("test");
        cluster.setImage("test");
        cluster.setCallbackBaseUrl("http://127.0.0.1:" + port);
        cluster.setMaxConcurrentJobs(1);
        cluster.setMaxScanTablesPerJob(10);
        cluster.setScanJobTimeoutSeconds(3600);
        clusters.save(cluster);
        when(submitter.state(any(), any(), any())).thenReturn(JobState.RUNNING);

        String id = null;
        for (boolean resume : List.of(false, true)) {
            var builder = new ProcessBuilder(System.getProperty("java.home") + "/bin/java",
                    "@" + System.getProperty("scan.driver"), "http://127.0.0.1:" + port, catalog, format);
            Path ready = dir.resolve("ready");
            if (!resume) builder.command().add(ready.toString());
            var process = builder.directory(dir.toFile()).redirectOutput(ProcessBuilder.Redirect.INHERIT)
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try (var writer = process.outputWriter()) {
                if (!resume) {
                    for (int i = 0; i < 1200 && !Files.exists(ready) && process.isAlive(); i++) Thread.sleep(100);
                    assertTrue(Files.exists(ready), "fixture " + format);
                    id = scans.start(new ScanRequest(catalog, "TABLE", "src", "contacts", "SAMPLED",
                            "SPARK", 500, null, List.of("phone"))).scanId();
                    dispatcher.submitPending();
                    assertEquals("RUNNING", runs.findById(id).orElseThrow().getStatus());
                    writer.write("append\n");
                }
                writer.write(id + "\n" + SensitivityPushScanTests.CALLBACK_TOKEN + "\n");
                writer.flush();
                assertTrue(process.waitFor(150, TimeUnit.SECONDS));
                assertEquals(0, process.exitValue(), format);
            } finally {
                process.destroyForcibly();
            }
            var result = findings.findByScanIdOrderByConfidenceDesc(id);
            assertTrue(result.stream().allMatch(f -> "phone".equals(f.getColumnName())));
            var mobile = result.stream().filter(f -> "CN_MOBILE".equals(f.getTypeCode())).findFirst().orElseThrow();
            assertTrue(mobile.getMatchedDetectorsJson().contains("\"value\":1.0"), mobile.getMatchedDetectorsJson());
            var samples = io.github.melin.lakehouse.rest.support.Json.readTree(mobile.getMaskedSamplesJson());
            assertEquals(5, samples.size());
            for (var sample : samples) assertTrue(sample.asString().matches("138\\*{4}\\d{4}"));
            var run = runs.findById(id).orElseThrow();
            assertEquals(1, run.getTablesScanned());
            assertEquals(1, run.getColumnsScanned());
            assertEquals(result.size(), run.getFindingsCreated());
        }
        when(submitter.state(any(), any(), any())).thenReturn(JobState.SUCCEEDED);
        dispatcher.pollRunning();
        assertEquals("SUCCEEDED", runs.findById(id).orElseThrow().getStatus());
    }
}
