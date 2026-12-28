// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import com.sun.net.httpserver.HttpServer;
import io.github.melin.lakehouse.rest.domain.entity.QualityRunEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.QualityRunRepository;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.service.SideEffectOutbox;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.QualityRuleContract.*;
import io.github.melin.lakehouse.rest.web.QualityRunController.*;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@ActiveProfiles("test")
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:alerts;DB_CLOSE_DELAY=-1",
        "lakehouse.rest.event.outbox-enabled=true", "lakehouse.rest.event.outbox-interval=PT1H",
        "lakehouse.rest.metrics.enabled=true", "lakehouse.rest.metrics.token=scrape-test",
        "lakehouse.rest.optimization.scheduler-enabled=false"})
class QualityAlertMetricsTests {
    static HttpServer server;
    static final List<String> keys = new CopyOnWriteArrayList<>();
    @Autowired QualityRunController controller;
    @Autowired QualityRunRepository runs;
    @Autowired CatalogRepository catalogs;
    @Autowired SideEffectOutboxRepository rows;
    @Autowired SideEffectOutbox outbox;
    @Autowired MockMvc mvc;

    @DynamicPropertySource
    static void listen(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            keys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            exchange.getRequestBody().readAllBytes();
            if (keys.size() == 1) {
                // 接收方已取得正文，响应丢失时发送方仍需用同一个键重试。
                try {
                    Thread.sleep(3500);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        registry.add("lakehouse.rest.quality.alert.url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterAll
    static void close() {
        if (server != null) server.stop(0);
    }

    private void finish(String rule, long time, Execution state, long failures) {
        var run = new QualityRunEntity();
        run.setId(UUID.randomUUID().toString());
        run.setTableId("orders");
        run.setCatalogId(catalogs.findByPrefix("paimon").orElseThrow().getId());
        run.setPrincipal("private-user");
        run.setInputRef("secret-input");
        run.setEvaluatedAt(time);
        run.setRequestDigest("test");
        run.setCallbackDigest(Digests.sha256Hex("callback"));
        run.setSnapshotJson(Json.write(List.of(new QualityRuleController.Rule(rule, "orders", "unique", 1,
                new QualityRuleController.Definition(Dimension.UNIQUENESS, Action.FAIL, "ERROR",
                        "id", java.util.Map.of(), true, null, null), "runner", 0))));
        runs.saveAndFlush(run);
        var result = new Result(state, Commit.NOT_APPLICABLE, null, List.of(
                new RuleResult(rule, 1, new RuleCounts(0, failures, 0, 0))), null, null);
        controller.finish("paimon", run.getId(), result, "callback");
        controller.finish("paimon", run.getId(), result, "callback");
    }

    @Test
    void callbacksDeduplicateAndRetryWithTheSameKey() throws Exception {
        finish("a", 10, Execution.SUCCEEDED, 0);
        finish("a", 11, Execution.SUCCEEDED, 1);
        finish("a", 12, Execution.SUCCEEDED, 1);
        finish("b", 12, Execution.SUCCEEDED, 1);
        finish("a", 300000, Execution.SUCCEEDED, 1);
        finish("a", 11, Execution.ERROR, 0);
        var alerts = rows.findAll().stream().filter(r -> r.getType().equals("QUALITY_ALERT")).toList();
        assertEquals(4, alerts.size());
        assertEquals(1, alerts.stream().filter(r -> r.getPayload().contains("EXECUTION_ERROR")).count());
        for (var alert : alerts) {
            assertFalse(alert.getPayload().matches(".*(private-user|secret-input|callback).*"));
        }
        var row = alerts.get(0);
        long now = row.getNextRetryAt();
        assertEquals(1, rows.claim(row.getId(), 0, now));
        var timeout = assertThrows(IllegalStateException.class, () -> outbox.deliverAndConfirm(row, 1, now));
        assertTrue(timeout.getMessage().contains("超时"));
        assertEquals(1, rows.reschedule(row.getId(), 1, now, "timeout", now));
        assertEquals(1, rows.claim(row.getId(), 1, now));
        outbox.deliverAndConfirm(row, 2, now);
        assertEquals(List.of(row.getIdempotencyKey(), row.getIdempotencyKey()), keys);
        assertEquals("CONFIRMED", rows.findById(row.getId()).orElseThrow().getStatus());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isForbidden());
        var body = mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer scrape-test"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(body.contains("lakehouse_quality_total{result=\"FAIL\"} 4"));
        assertTrue(body.contains("lakehouse_quality_total{result=\"NO_DATA\"} 1"));
    }
}
