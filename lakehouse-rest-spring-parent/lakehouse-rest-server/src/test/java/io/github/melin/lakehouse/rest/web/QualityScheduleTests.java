// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.entity.DatabaseEntity;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.service.SchedulerLease;
import io.github.melin.lakehouse.rest.support.DatabaseClock;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.web.QualityProfileScheduler.*;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.*;
import io.github.melin.lakehouse.rest.web.QualityRunController.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@AutoConfigureMockMvc
@ActiveProfiles("test")
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:quality-schedule;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.quality.scheduler-enabled=true", "lakehouse.rest.lineage.enabled=false",
        "lakehouse.rest.quality.poll-ms=3600000",
        "lakehouse.rest.quality.schedules[0].catalog=paimon",
        "lakehouse.rest.quality.schedules[0].table-id=deployed",
        "lakehouse.rest.quality.schedules[0].principal=owner",
        "lakehouse.rest.quality.schedules[0].interval-minutes=45",
        "lakehouse.rest.auth.tokens[0]=planner1", "lakehouse.rest.auth.tokens[1]=planner2",
        "lakehouse.rest.authorization.service-admins[0]=planner1",
        "lakehouse.rest.authorization.service-admins[1]=planner2",
        "lakehouse.rest.optimization.scheduler-enabled=false"})
class QualityScheduleTests {
    @Autowired QualityProfileScheduler configuredScheduler;
    @Autowired SchedulerLease leases;
    @Autowired io.github.melin.lakehouse.rest.service.QualityScheduleService schedules;

    @Autowired MockMvc mvc;
    private static final String PLANS = "/api/management/v1/catalogs/paimon/quality/schedules/";

    @Test
    void metricsAreDisabledByDefault(@Autowired org.springframework.context.ApplicationContext context) {
        assertTrue(context.getBeansOfType(io.github.melin.lakehouse.rest.service.CatalogMetrics.class).isEmpty());
    }

    @Test
    void deployedScheduleRejectsDirectChanges() throws Exception {
        String path = PLANS + "deployed";
        mvc.perform(put(path).header("Authorization", "Bearer planner1").contentType("application/json")
                .content("{\"enabled\":false,\"intervalMinutes\":10}")).andExpect(status().isConflict());
        mvc.perform(delete(path).param("etag", "stale").header("Authorization", "Bearer planner2"))
                .andExpect(status().isConflict());
        mvc.perform(get(path).header("Authorization", "Bearer planner1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.readOnly").value(true))
                .andExpect(jsonPath("$.schedule.principal").value("owner"))
                .andExpect(jsonPath("$.schedule.intervalMinutes").value(45));
        assertNull(schedules.get("deployed"));
    }

    @Test
    void twoEditorsCannotOverwriteEachOther() throws Exception {
        String path = PLANS + "shared";
        mvc.perform(put(path).header("Authorization", "Bearer planner1").contentType("application/json")
                .content("{\"enabled\":false,\"intervalMinutes\":10}")).andExpect(status().isOk());
        String etag = schedules.get("shared").getEtag();
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var calls = java.util.stream.IntStream.rangeClosed(1, 2).mapToObj(editor -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return mvc.perform(put(path).header("Authorization", "Bearer planner" + editor)
                        .contentType("application/json").content("""
                                {"etag":"%s","enabled":true,"intervalMinutes":%d}
                                """.formatted(etag, 20 + editor))).andReturn().getResponse().getStatus();
            })).toList();
            var results = List.of(calls.get(0).get(15, TimeUnit.SECONDS), calls.get(1).get(15, TimeUnit.SECONDS));
            assertEquals(List.of(200, 409), results.stream().sorted().toList());
            int winner = results.indexOf(200) + 1;
            assertNotEquals(etag, schedules.get("shared").getEtag());
            mvc.perform(get(path).header("Authorization", "Bearer planner1"))
                    .andExpect(jsonPath("$.schedule.intervalMinutes").value(20 + winner))
                    .andExpect(jsonPath("$.schedule.principal").value("planner" + winner));
        } finally {
            pool.shutdownNow();
            schedules.change("paimon", "shared", schedules.get("shared").getEtag(), null, null, true);
        }
    }

    @Test
    void editsAreConditionalAndBoundToPrincipal() {
        RequestContext.setPrincipal("runner");
        try {
            assertThrows(ApiException.class, () -> schedules.change("cat", "t", null, 0, true, false));
            schedules.change("cat", "t", null, 30, false, false);
            var first = schedules.get("t");
            assertEquals("runner", first.getPrincipal());
            assertTrue(schedules.active().isEmpty());
            assertThrows(ApiException.class, () -> schedules.change("cat", "t", null, 12, true, false));
            schedules.change("cat", "t", first.getEtag(), 11, true, false);
            assertEquals(11, schedules.get("t").getIntervalMinutes());
            assertTrue(schedules.active().isEmpty(), "没有对应表的计划不得继续触发");
            assertThrows(ApiException.class, () -> schedules.change("cat", "t", first.getEtag(), null, null, true));
            schedules.change("cat", "t", schedules.get("t").getEtag(), null, null, true);
            assertNull(schedules.get("t"));
        } finally {
            RequestContext.clear();
        }
    }
    @Autowired QualityRunController controller;


    @Test void sampleExpiryAndCoverage() {
        var clock = mock(java.time.Clock.class);
        var store = new QualitySampleEvidence(clock);
        store.save("id", List.of(0, 1));
        when(clock.millis()).thenReturn(299999L, 300000L);
        assertEquals(List.of(0, 1), store.read("id").orElseThrow());
        assertTrue(store.read("id").isEmpty());
        var plan = new Sampling(1, 7, false);
        var batch = new BatchCounts(1, 0, 0, 0L);
        var sample = new Sample(null, 1, null, "XXHASH64_V1", 7);
        QualityRunController.validateSample(plan, new Result(Execution.SUCCEEDED, Commit.NOT_APPLICABLE,
                null, List.of(), batch, null, sample, null), 0);
        assertThrows(ApiException.class, () -> QualityRunController.validateSample(plan,
                new Result(Execution.SUCCEEDED, Commit.NOT_APPLICABLE, null, List.of(), batch, null,
                        new Sample(null, 1, 1.0, "XXHASH64_V1", 7), null), 0));
    }

    @Test void sampleAccessRechecked() {
        var table = new TableEntity();
        table.setId("sample-id");
        table.setName("sample");
        table.setDatabaseId("sample-db");
        table.setCatalogId(catalogs.findByPrefix("paimon").orElseThrow().getId());
        var database = new DatabaseEntity();
        database.setName("src");
        when(databases.findById("sample-db")).thenReturn(Optional.of(database));
        when(rules.requireTable("paimon", table.getId(), Access.SELECT)).thenReturn(table);
        String token = UUID.randomUUID().toString();
        String id = UUID.randomUUID().toString();
        RequestContext.setPrincipal("planner1");
        try {
            var plan = new Sampling(1, 42, true);
            controller.request("paimon", new Request(id, table.getId(), "snapshot:1", true, plan), token);
            var result = new Result(Execution.SUCCEEDED, Commit.NOT_APPLICABLE, null, List.of(),
                    new BatchCounts(1, 0, 0, 0L), null, new Sample(2L, 1, 0.5, "XXHASH64_V1", 42), List.of(0));
            assertNull(controller.finish("paimon", id, result, token).result().failures());
            assertEquals(List.of(0), controller.samples("paimon", id));
            assertNull(controller.get("paimon", id).result().failures());
            when(samplePolicies.hasActiveProtection("paimon", "src", "sample")).thenReturn(true, false);
            assertThrows(ApiException.class, () -> controller.samples("paimon", id));
            RequestContext.setPrincipal("revoked");
            assertThrows(ApiException.class, () -> controller.samples("paimon", id));
            RequestContext.setPrincipal("planner1");
            when(rules.requireTable("paimon", table.getId(), Access.SELECT)).thenThrow(ApiException.forbidden("revoked"));
            assertThrows(ApiException.class, () -> controller.samples("paimon", id));
        } finally {
            RequestContext.clear();
        }
    }
    @Autowired QualityRunRepository runs;
    @MockitoBean QualityProfileDispatch dispatch;
    @MockitoBean io.github.melin.lakehouse.rest.service.DataPolicyService samplePolicies;
    @MockitoBean QualityRuleController rules;
    @Autowired CatalogRepository catalogs;
    @MockitoBean DatabaseRepository databases;

    @Test
    void fixesSnapshotOncePerWindowAcrossTicks() {
        when(dispatch.scheduledToken(anyString())).thenAnswer(call ->
                "test-callback-" + call.getArgument(0, String.class));
        var job = new Job("paimon", "orders", "runner", 5);
        var settings = new Settings(List.of(job));
        var clock = mock(DatabaseClock.class);
        when(clock.nowMillis()).thenReturn(300000L, 350000L, 599999L, 600000L);
        var scheduler = new QualityProfileScheduler(settings, schedules, leases, clock, controller);
        var table = new TableEntity();
        table.setId("orders");
        table.setName("events");
        table.setDatabaseId("db");
        table.setCatalogId(catalogs.findByPrefix("paimon").orElseThrow().getId());
        table.setLatestSnapshotId(7L);
        var database = new DatabaseEntity();
        database.setName("src");
        when(databases.findById("db")).thenReturn(Optional.of(database));
        when(rules.requireTable("paimon", "orders", Access.SELECT)).thenReturn(table);
        doThrow(ApiException.badRequest("dispatch not confirmed")).doNothing()
                .when(dispatch).submit(any(), anyString());
        scheduler.tick();
        verify(dispatch, times(1)).submit(any(), anyString());
        table.setLatestSnapshotId(8L);
        scheduler.tick();
        scheduler.tick();
        verify(dispatch, times(2)).submit(any(), anyString());
        var first = runs.findById(job.runId(300000L)).orElseThrow();
        assertEquals("snapshot:7", first.getInputRef());
        assertEquals("runner", first.getPrincipal());
        assertNotEquals("runner", RequestContext.principal());
        scheduler.tick();
        verify(dispatch, times(3)).submit(any(), anyString());
        assertEquals("snapshot:8", runs.findById(job.runId(600000L)).orElseThrow().getInputRef());
    }

    @Test
    void dispatchTimeoutRetriesFrozenRunAndNeverImpliesExecution() throws Exception {
        var attempts = new CopyOnWriteArrayList<QualityProfileDispatch.Submission>();
        var worker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        worker.createContext("/profile", exchange -> {
            try {
                attempts.add(Json.read(new String(exchange.getRequestBody().readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8), QualityProfileDispatch.Submission.class));
                if (attempts.size() == 1) {
                    // 等到真实派发客户端超时，再处理同窗口的重试。
                    try {
                        Thread.sleep(11000);
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                    }
                } else {
                    exchange.sendResponseHeaders(202, -1);
                }
            } finally {
                exchange.close();
            }
        });
        worker.start();
        try {
            var real = new QualityProfileDispatch("http://127.0.0.1:" + worker.getAddress().getPort() + "/profile",
                    UUID.randomUUID().toString());
            when(dispatch.scheduledToken(anyString())).thenAnswer(c -> real.scheduledToken(c.getArgument(0)));
            doAnswer(c -> {
                real.submit(c.getArgument(0), c.getArgument(1));
                return null;
            }).when(dispatch).submit(any(), anyString());
            var job = new Job("paimon", "delayed", "planner1", 5);
            var clock = mock(DatabaseClock.class);
            when(clock.nowMillis()).thenReturn(310000L);
            var scheduler = new QualityProfileScheduler(new Settings(List.of(job)), schedules, leases, clock, controller);
            var table = new TableEntity();
            table.setId("delayed");
            table.setName("orders");
            table.setDatabaseId("db");
            table.setCatalogId(catalogs.findByPrefix("paimon").orElseThrow().getId());
            table.setLatestSnapshotId(11L);
            var database = new DatabaseEntity();
            database.setName("src");
            when(databases.findById("db")).thenReturn(Optional.of(database));
            when(rules.requireTable("paimon", "delayed", Access.SELECT)).thenReturn(table);
            String id = job.runId(310000L);
            long start = System.nanoTime();
            scheduler.tick();
            assertTrue(System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(9));
            assertEquals("QUEUED", controller.get("paimon", id).status());
            table.setLatestSnapshotId(12L);
            scheduler.tick();
            scheduler.tick();
            assertEquals(2, attempts.size());
            assertEquals(attempts.get(0), attempts.get(1));
            assertEquals(id, attempts.get(1).run().runId());
            assertEquals("snapshot:11", attempts.get(1).run().inputRef());
            var detail = controller.get("paimon", id);
            assertEquals("QUEUED", detail.status());
            assertEquals("INDETERMINATE", detail.qualityVerdict());
            assertNull(detail.result());
        } finally {
            worker.stop(0);
        }
    }

    @Test
    void versionMustMatchFormatAndFitLong() {
        QualityRunController.validateInput("ICEBERG", "snapshot:9223372036854775807");
        QualityRunController.validateInput("LANCE", "version:1");
        for (String invalid : List.of("version:0", "snapshot:1", "version:9223372036854775808", "version:-1")) {
            assertThrows(ApiException.class, () -> QualityRunController.validateInput("LANCE", invalid));
        }
        assertThrows(ApiException.class, () -> QualityRunController.validateInput("ICEBERG", "version:1"));
    }

    @Test
    void runTokensAreStablePerRunAcrossWorkers() {
        String credential = java.util.UUID.randomUUID().toString();
        var first = new QualityProfileDispatch("http://127.0.0.1:18082/profile", credential);
        var second = new QualityProfileDispatch("http://127.0.0.1:18082/profile", credential);
        assertEquals(first.scheduledToken("a"), second.scheduledToken("a"));
        assertNotEquals(first.scheduledToken("a"), first.scheduledToken("b"));
    }

    @Test
    void legacyBatchHasZeroIsolatedRows() {
        var batch = Json.read("{\"inputRows\":1,\"violatedRows\":0,\"droppedRows\":0}",
                QualityRunController.BatchCounts.class);
        assertEquals(0L, batch.quarantinedRows());
    }

    @Test
    void rejectsForgedCommitAndChangedReceipt() {
        var rule = new QualityRuleController.Rule("a", "table", "unique", 1,
                new QualityRuleController.Definition(Dimension.UNIQUENESS, Action.FAIL, "ERROR",
                        "id", java.util.Map.of(), true, null, null), "runner", 0);
        var rows = List.of(new RuleResult("a", 1, new RuleCounts(0, 2, 1, 0)));
        var counts = new BatchCounts(3, 3, 0, 0L);
        var forged = new Result(Execution.SUCCEEDED, Commit.COMMITTED, "main:1", rows, counts, null);
        assertThrows(ApiException.class, () -> QualityResultChecks.validate(List.of(rule), forged, rows));
        var blocked = new Result(Execution.SUCCEEDED, Commit.BLOCKED, null, rows, counts, null);
        QualityResultChecks.validate(List.of(rule), blocked, rows);
        var partial = new Result(Execution.SUCCEEDED, Commit.UNKNOWN, null, rows,
                new BatchCounts(3, 3, 0, 3L), new Quarantine(Commit.COMMITTED, "q:1"));
        assertFalse(QualityResultChecks.reconciles(partial, new Result(Execution.SUCCEEDED,
                Commit.COMMITTED, "main:1", rows, partial.batch(), new Quarantine(Commit.COMMITTED, "q:2"))));
        assertTrue(QualityResultChecks.reconciles(partial, new Result(Execution.SUCCEEDED,
                Commit.COMMITTED, "main:1", rows, partial.batch(), partial.quarantine())));
    }
}
