// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.optimizer;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 优化任务与服务端之间的回调通道。
 *
 * <p>只用 {@link java.net.http.HttpClient} + Jackson，不引 HTTP 客户端库：调用面就两个端点、
 * 两种方法，而本模块跑在集群上，类路径越接近「Spark 发行版自带的东西」越不容易出意外。
 *
 * <p><b>凭据只有批次令牌</b>（请求头 {@code X-Optimization-Token}）：它由服务端在
 * 提交 k8s Job 时作为容器参数传入，作用域是「这一个批次的表级结果上报」。
 * 任务没有主体身份，因此这两个端点也不参与 RBAC——服务端那边刻意如此设计，
 * 这里就不需要（也不该）携带任何用户令牌。
 *
 * <p><b>回调必须能被重试</b>：网络抖动、服务端滚动重启都会让一次上报失败，而
 * 「表已经优化完但结果没记上」比「没优化」更难排查——用户看到批次部分失败，
 * 却不知道数据其实已经合过了。因此 {@link #report} 内部自带有限次**退避**重试，
 * 且成功判据只看 HTTP 状态码（服务端上是幂等写入，同一 item 重复上报以最后一次为准）。
 *
 * <p>退避而不是立刻重发：多副本部署下最常见的一次失败是「那台服务端刚好被滚动掉」，
 * 立刻重发只会打到同一个正在关闭的连接上；等几百毫秒之后 Service 已经把流量切走了。
 */
public final class OptimizationApiClient implements AutoCloseable {

    /** 回调令牌的请求头名，与服务端 {@code OptimizationController.TOKEN_HEADER} 一致。 */
    private static final String TOKEN_HEADER = "X-Optimization-Token";

    /** 上报最多尝试几次。三次覆盖「一台服务端关闭 + 一次网络抖动」。 */
    private static final int REPORT_ATTEMPTS = 3;

    /** 退避基数（毫秒）：第 n 次失败后等 {@code n × 基数}。 */
    private static final long REPORT_BACKOFF_MILLIS = 300L;

    private final ObjectMapper mapper = new ObjectMapper()
            // 服务端将来加字段时不该让在跑的任务解析失败
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final HttpClient http;
    private final String baseUrl;
    private final String token;
    private final Duration timeout;

    public OptimizationApiClient(String baseUrl, String token, Duration timeout) {
        this.baseUrl = trimSlash(baseUrl);
        this.token = token;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    /** 执行清单：本批次要处理的表与每张表生效的参数。 */
    public Plan fetchPlan(String jobId) {
        HttpRequest request = HttpRequest.newBuilder(uri("/optimization/jobs/" + jobId + "/submission"))
                .timeout(timeout)
                .header(TOKEN_HEADER, token)
                .GET()
                .build();
        HttpResponse<String> response = send(request, "fetch the execution plan of batch " + jobId);
        try {
            return mapper.readValue(response.body(), Plan.class);
        } catch (IOException exception) {
            throw new IllegalStateException("cannot parse the execution plan of batch " + jobId
                    + ": " + response.body(), exception);
        }
    }

    /**
     * 上报一张表的结果。
     *
     * @param status {@code SUCCESS} / {@code FAILED} / {@code SKIPPED}
     */
    public void report(String jobId, String itemId, String status,
                       Map<String, String> metrics, String errorMessage) {
        report(jobId, itemId, status, metrics, errorMessage, 0);
    }

    /**
     * 上报一张表的结果，并带回本次执行的代数（fence）。
     *
     * <p>{@code fence} 来自清单（{@link Plan#fence()}），与 Job 注解是同一个值。
     * 服务端按它做条件判断：已经不是当前一代时，这次上报会被丢弃（HTTP 409）。
     * 传 {@code 0} 表示「没有代数」——旧服务端不发这个字段，此时退化成今天的行为。
     *
     * <p>拿到 409 <b>不该重试</b>：那只说明本代已经出局，重试只是把同一个结论再问一遍。
     * 明确拒绝的 4xx（除超时与限流）直接退出，暂时性错误才重试，
     * 由服务端的收尾逻辑（deadline / 新一代的上报）决定最终结论。
     */
    public void report(String jobId, String itemId, String status,
                       Map<String, String> metrics, String errorMessage, int fence) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("metrics", metrics == null ? Map.of() : metrics);
        body.put("errorMessage", errorMessage);
        if (fence > 0) {
            // 只在有代数时才发这个字段：旧服务端不认识它也不会被 null 干扰
            body.put("fence", fence);
        }
        String payload;
        try {
            payload = mapper.writeValueAsString(body);
        } catch (IOException exception) {
            throw new IllegalStateException("cannot serialize the report of item " + itemId, exception);
        }
        RuntimeException last = null;
        for (int attempt = 1; attempt <= REPORT_ATTEMPTS; attempt++) {
            try {
                send(HttpRequest.newBuilder(uri("/optimization/jobs/" + jobId + "/items/" + itemId))
                        .timeout(timeout)
                        .header(TOKEN_HEADER, token)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build(), "report the result of item " + itemId);
                return;
            } catch (RuntimeException exception) {
                if (exception instanceof RejectedReport || Thread.currentThread().isInterrupted()) throw exception;
                last = exception;
                if (attempt < REPORT_ATTEMPTS) {
                    backoff(attempt, itemId, exception);
                }
            }
        }
        throw last == null ? new IllegalStateException("cannot report item " + itemId) : last;
    }

    /**
     * 失败后等一会儿再试。
     *
     * <p>被打断时保留中断标记并直接放弃重试：这个线程的取消意味着任务正在收尾，
     * 继续重试只会把停机拖长。
     */
    private static void backoff(int attempt, String itemId, RuntimeException cause) {
        try {
            Thread.sleep(REPORT_BACKOFF_MILLIS * attempt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while retrying the report of item " + itemId, cause);
        }
    }

    private static final class RejectedReport extends IllegalStateException {
        RejectedReport(String message) {
            super(message);
        }
    }

    private HttpResponse<String> send(HttpRequest request, String what) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                if (status >= 400 && status < 500 && status != 408 && status != 429) {
                    throw new RejectedReport("cannot " + what + ": HTTP " + status + " from " + request.uri());
                }
                throw new IllegalStateException("cannot " + what + ": HTTP " + status
                        + " from " + request.uri() + ", body=" + response.body());
            }
            return response;
        } catch (IOException exception) {
            throw new IllegalStateException("cannot " + what + ": " + exception.getMessage(), exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while trying to " + what, exception);
        }
    }

    private URI uri(String path) {
        return URI.create(baseUrl + path);
    }

    private static String trimSlash(String value) {
        String trimmed = value == null ? "" : value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    @Override
    public void close() {
        // JDK 的 HttpClient 在 Java 17 上不可关闭（close 是 21 之后加的），这里只留空实现。
    }

    // ------------------------------------------------------------------ 清单模型

    /**
     * 执行清单（对应服务端 {@code OptimizationDtos.Submission}）。
     *
     * <p>{@code format} 是 {@code PAIMON} / {@code ICEBERG} / {@code LANCE}：它决定会话怎么建、
     * 动作翻成哪套语句。缺字段的老服务端会得到 {@code null}，任务按 Paimon
     * 处理——那是本特性引入前的唯一格式；但**给了不认识的取值时要失败**，理由见
     * {@code TableOptimizerJob.Format#parse}。
     */
    public record Plan(String jobId, String catalog, String format, String triggerType,
                       List<String> actions, List<Table> tables, int fence) {

        /** 旧服务端不发 fence：缺省 {@code 0} 表示「不校验」，与今天的行为一致。 */
        public Plan(String jobId, String catalog, String format, String triggerType,
                    List<String> actions, List<Table> tables) {
            this(jobId, catalog, format, triggerType, actions, tables, 0);
        }
    }

    /**
     * 清单里的一张表。
     *
     * <p>{@code status} 一并给出，是为了让任务的重启幂等：已经上报过结果的表
     * （终态）不必再跑一遍，重拉清单时跳过即可。{@code options} 是服务端合并好的
     * 全部参数（内置默认 → catalog 默认 → 表级覆盖），任务侧不做任何合并。
     */
    public record Table(String itemId, String table, String status,
                        Map<String, Map<String, String>> options) {

        public boolean settled() {
            return "SUCCESS".equals(status) || "FAILED".equals(status) || "SKIPPED".equals(status);
        }
    }
}
