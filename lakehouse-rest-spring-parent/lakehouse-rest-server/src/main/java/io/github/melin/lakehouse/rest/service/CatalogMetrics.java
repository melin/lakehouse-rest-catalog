// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 只允许固定的操作和结果标签。路径模板也不直接作为标签，避免动态路由扩大时序。 */
@Component
@ConditionalOnProperty(name = "lakehouse.rest.metrics.enabled", havingValue = "true")
public class CatalogMetrics {
    private final PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);

    public CatalogMetrics(StorageCredentialCache cache) {
        for (boolean hit : new boolean[]{true, false}) {
            FunctionCounter.builder("lakehouse.cache.lookups", cache, c -> c.lookupCount(hit))
                    .tag("result", hit ? "hit" : "miss").register(registry);
        }
    }

    public void realm(java.util.UUID instance, long realm, String operation, String result) {
        registry.counter("lakehouse.realm.operations", "instance", instance.toString(),
                "realm", Long.toString(realm), "operation", operation, "result", result).increment();
    }

    public String scrape() {
        return registry.scrape();
    }

    public void leaseLost(String channel, String reason) {
        String known = SchedulerLease.channels().contains(channel) ? channel : "other";
        registry.counter("lakehouse.scheduler.lease.lost", "channel", known, "reason", reason).increment();
    }

    public void previewLookup(long start) {
        record("lakehouse.repository", "preview_table", "finished", start);
    }

    public void record(String name, String operation, String result, long start) {
        Timer.builder(name).tags("operation", operation, "result", result)
                .serviceLevelObjectives(Duration.ofMillis(10), Duration.ofMillis(50), Duration.ofMillis(100),
                        Duration.ofSeconds(1), Duration.ofSeconds(5))
                .register(registry).record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
    }

    public void preview(boolean success) {
        registry.counter("lakehouse.preview", "result", success ? "success" : "error").increment();
    }

    public enum Outcome { ERROR, FAIL, PASS, NO_DATA }

    public void quality(Outcome outcome) {
        registry.counter("lakehouse.quality", "result", outcome.name()).increment();
    }
}
