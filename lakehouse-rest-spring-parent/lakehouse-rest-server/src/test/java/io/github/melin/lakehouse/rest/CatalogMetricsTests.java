package io.github.melin.lakehouse.rest;

import io.github.melin.lakehouse.rest.config.MetricsFilter;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.service.CatalogMetrics;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import static org.junit.jupiter.api.Assertions.*;

class CatalogMetricsTests {
    @Test
    void fixedLabelSetAndBuckets() throws Exception {
        var cache = new StorageCredentialCache(new RestServerProperties());
        var metrics = new CatalogMetrics(cache);
        assertThrows(IllegalArgumentException.class, () -> new MetricsFilter("", metrics));
        var filter = new MetricsFilter("local-test", metrics);
        cache.get("not-exported");
        metrics.preview(true);
        metrics.preview(false);
        metrics.previewLookup(System.nanoTime());
        metrics.leaseLost("optimization.scan", "renewal_error");
        metrics.leaseLost("private-channel", "timeout");
        metrics.search(new io.github.melin.lakehouse.rest.service.AssetSearchService.Query(
                "secret-keyword", null, null, null, null, 0, 20), "miss", System.nanoTime());
        for (int i = 0; i < 10000; i++) {
            var request = new MockHttpServletRequest("GET", "/tables/private-" + i + "/preview");
            request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/tables/{id}/preview");
            var response = new MockHttpServletResponse();
            if (i == 0) response.setStatus(500);
            filter.doFilter(request, response, (req, res) -> {});
        }
        var request = new MockHttpServletRequest("GET", "/actuator/prometheus");
        request.addHeader("Authorization", "Bearer local-test");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> fail());
        String text = response.getContentAsString();
        assertEquals(2, text.lines().filter(line -> line.startsWith("lakehouse_http_seconds_count")).count());
        assertTrue(text.contains("lakehouse_http_seconds_bucket"));
        assertTrue(text.contains("lakehouse_search_seconds_bucket"));
        assertFalse(text.contains("secret-keyword"));
        assertTrue(text.contains("lakehouse_scheduler_lease_lost_total"));
        assertFalse(text.contains("private-channel"));
        assertTrue(text.contains("le=\"0.01\""));
        assertTrue(text.contains("le=\"1.0\""), text);
        assertTrue(text.contains("lakehouse_repository_seconds_count"));
        assertTrue(text.contains("lakehouse_cache_lookups_total{result=\"miss\"} 1"));
        assertTrue(text.contains("lakehouse_preview_total{result=\"error\"} 1"));
        assertFalse(text.contains("private-") || text.contains("not-exported"));
    }
}
