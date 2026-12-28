// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class QualityProfileDispatch {
    record Submission(String catalog, String format, String database, String table, QualityRunController.Detail run) {
    }

    private final URI endpoint;
    private final String credential;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    QualityProfileDispatch(@Value("${lakehouse.rest.quality.dispatch-url:}") String endpoint,
                           @Value("${lakehouse.rest.quality.dispatch-token:}") String credential) {
        this.endpoint = endpoint.isBlank() ? null : URI.create(endpoint);
        this.credential = credential;
        if (this.endpoint != null && (credential.length() < 32 || this.endpoint.getUserInfo() != null
                || !("https".equals(this.endpoint.getScheme())
                    || ("http".equals(this.endpoint.getScheme()) && "127.0.0.1".equals(this.endpoint.getHost()))))) {
            throw new IllegalArgumentException("Quality dispatch requires TLS or loopback and a strong worker token");
        }
    }

    boolean configured() {
        return endpoint != null;
    }

    void requireConfigured() {
        if (endpoint == null) {
            throw new ApiException(503, null, null, "The Spark quality worker is not configured");
        }
    }

    // 只保存回写令牌摘要。重启或切换副本后，可用同一派发密钥恢复本窗口的单次授权。
    String scheduledToken(String id) {
        requireConfigured();
        try {
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            var utf8 = java.nio.charset.StandardCharsets.UTF_8;
            mac.init(new javax.crypto.spec.SecretKeySpec(credential.getBytes(utf8), "HmacSHA256"));
            String scope = io.github.melin.lakehouse.rest.config.RequestContext.managedRealm()
                    .map(realm -> realm.namespace() + ":").orElse("");
            return java.util.HexFormat.of().formatHex(mac.doFinal(("quality-profile:" + scope + id).getBytes(utf8)));
        } catch (java.security.GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot derive quality callback token", failure);
        }
    }

    void submit(Submission submission, String runToken) {
        String body = Json.write(submission);
        try {
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + credential)
                    .header("X-Quality-Run-Token", runToken)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            if (client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 202) {
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // 运行已持久化，调用方可使用同一 ID 重试派发。
        }
        throw new ApiException(503, null, null, "Spark dispatch was not confirmed; retry using the same run ID");
    }
}
