// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import io.github.melin.lakehouse.rest.service.CatalogMetrics;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

@Component
@ConditionalOnProperty(name = "lakehouse.rest.metrics.enabled", havingValue = "true")
public class MetricsFilter extends OncePerRequestFilter {
    private final CatalogMetrics metrics;
    private final byte[] authorization;

    public MetricsFilter(@Value("${lakehouse.rest.metrics.token:}") String token, CatalogMetrics metrics) {
        this.metrics = metrics;
        if (token.isBlank()) {
            throw new IllegalArgumentException("启用指标需要配置独立抓取令牌");
        }
        authorization = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (request.getRequestURI().equals(request.getContextPath() + "/actuator/prometheus")) {
            String supplied = request.getHeader("Authorization");
            response.setHeader("Cache-Control", "no-store");
            if (!"GET".equals(request.getMethod()) || supplied == null || !MessageDigest.isEqual(
                    authorization, supplied.getBytes(StandardCharsets.UTF_8))) {
                response.setStatus(403);
                return;
            }
            response.setContentType("text/plain; version=0.0.4; charset=utf-8");
            response.getWriter().write(metrics.scrape());
            return;
        }
        long start = System.nanoTime();
        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            String pattern = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
            String operation = pattern.contains("/quality/") ? "quality"
                    : pattern.contains("/preview") ? "preview" : "other";
            String result = !completed || response.getStatus() >= 500 ? "error"
                    : response.getStatus() >= 400 ? "rejected" : "success";
            metrics.record("lakehouse.http", operation, result, start);
        }
    }
}
