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
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("test")
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:quality-schedule;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.quality.scheduler-enabled=true", "lakehouse.rest.lineage.enabled=false",
        "lakehouse.rest.optimization.scheduler-enabled=false"})
class QualityScheduleTests {
    @Autowired QualityProfileScheduler configuredScheduler;
    @Autowired SchedulerLease leases;
    @Autowired QualityRunController controller;
    @Autowired QualityRunRepository runs;
    @MockitoBean QualityProfileDispatch dispatch;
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
        var scheduler = new QualityProfileScheduler(settings, leases, clock, controller);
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
