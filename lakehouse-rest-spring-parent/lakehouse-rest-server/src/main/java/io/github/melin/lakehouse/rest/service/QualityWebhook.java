// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 目的地址仅来自部署配置，禁止跟随重定向，投递错误不携带 URL 或响应正文。 */
@Component
public class QualityWebhook {
    static final String TYPE = "QUALITY_ALERT";
    private final URI endpoint;
    private final HttpClient client;
    private final long window;

    public QualityWebhook(@Value("${lakehouse.rest.quality.alert.url:}") String url,
                          @Value("${lakehouse.rest.quality.alert.window-seconds:300}") long seconds,
                          RestServerProperties properties) {
        endpoint = url.isBlank() ? null : URI.create(url);
        window = Math.multiplyExact(seconds, 1000L);
        if (endpoint != null && (window <= 0 || !properties.getEvent().isOutboxEnabled()
                || endpoint.getHost() == null || endpoint.getUserInfo() != null
                || !("https".equals(endpoint.getScheme()) || ("http".equals(endpoint.getScheme())
                && "127.0.0.1".equals(endpoint.getHost()))))) {
            throw new IllegalArgumentException("质量告警需要启用 outbox、设置正窗口及 HTTPS 地址");
        }
        client = endpoint == null ? null : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }

    public boolean enabled() {
        return endpoint != null;
    }

    public record Alert(String catalogId, String tableId, String ruleId, String kind, long windowStart) {
        public String key() {
            return "quality:" + Digests.sha256Hex(Json.write(this));
        }
    }

    public Alert alert(String catalog, String table, String rule, String kind, long evaluatedAt) {
        return new Alert(catalog, table, rule, kind, evaluatedAt - Math.floorMod(evaluatedAt, window));
    }

    void send(String key, String payload) {
        if (!enabled()) {
            throw new IllegalStateException("质量告警接收端未配置");
        }
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json").header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        try {
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("质量告警投递失败 HTTP " + status);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("质量告警投递中断");
        } catch (IOException unavailable) {
            throw new IllegalStateException("质量告警投递超时或不可达");
        }
    }
}
