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
    record Submission(String catalog, String database, String table, QualityRunController.Detail run) {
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

    void requireConfigured() {
        if (endpoint == null) {
            throw new ApiException(503, null, null, "The Spark quality worker is not configured");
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
