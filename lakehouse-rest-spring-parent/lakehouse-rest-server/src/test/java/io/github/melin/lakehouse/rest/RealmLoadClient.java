package io.github.melin.lakehouse.rest;

import io.github.melin.lakehouse.rest.support.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;

/** 固定速率客户端独占 JVM。临时身份只通过匿名管道传入，不写文件或命令行。 */
final class RealmLoadClient {
    record Target(String base, String realm, String gateway, String host, String db, String bearer) {
        HttpRequest request(String path, boolean write) {
            var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json").header("Authorization", "Bearer " + bearer)
                    .header("Polaris-Realm", realm).header("X-Realm-Gateway", gateway)
                    .header("X-Forwarded-Host", host).header("X-Forwarded-Proto", "https");
            if (write) builder.POST(HttpRequest.BodyPublishers.ofString("{}"));
            return builder.build();
        }
    }

    record Plan(Target[] targets, String ticket, String revoke, int rate, int total) {}
    record Sample(int node, boolean write, String trace, int status, long schedule, long queue,
                  long http, long elapsed) {}

    static Sample[] launch(Plan plan) throws Exception {
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx256m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1", "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                RealmLoadClient.class.getName());
        builder.environment().clear();
        var process = builder.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            try (var input = process.getOutputStream()) {
                input.write(Json.write(plan).getBytes(StandardCharsets.UTF_8));
            }
            try (var output = process.getInputStream()) {
                byte[] result = output.readAllBytes();
                if (process.waitFor() != 0) throw new IllegalStateException("独立压测客户端失败");
                return Json.read(new String(result, StandardCharsets.UTF_8), Sample[].class);
            }
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        var plan = Json.read(new String(System.in.readAllBytes(), StandardCharsets.UTF_8), Plan.class);
        var client = HttpClient.newHttpClient();
        var reads = new HttpRequest[3];
        var writes = new HttpRequest[2];
        for (int i = 0; i < reads.length; i++) {
            reads[i] = plan.targets[i].request(plan.ticket, false);
            if (i < 2) writes[i] = plan.targets[i].request(plan.revoke, true);
        }
        var results = new Sample[plan.total];
        var pool = Executors.newFixedThreadPool(32);
        var jobs = new ExecutorCompletionService<Void>(pool);
        int outstanding = 0;
        int nextRead = 0;
        try {
            long start = System.nanoTime();
            for (int i = 0; i < plan.total; i++) {
                long due = start + i * 1_000_000_000L / plan.rate;
                while (System.nanoTime() < due) {
                    LockSupport.parkNanos(due - System.nanoTime());
                    if (Thread.interrupted()) throw new InterruptedException();
                }
                for (var done = jobs.poll(); done != null; done = jobs.poll()) {
                    done.get();
                    outstanding--;
                }
                if (outstanding >= 512) {
                    // 停止新增流量，排空后交给父进程诊断，父进程仍按未完成窗口判失败。
                    System.err.printf("OVERLOAD submitted=%d outstanding=%d%n", i, outstanding);
                    break;
                }
                boolean write = i % plan.rate == 0;
                // B 域占每 4 个位置中的一个，A 域按自己的读请求序号轮转，避免奇偶偏斜。
                int node = write ? (i / plan.rate) % 2 : (i % 4 == 3 ? 2 : nextRead++ % 2);
                int index = i;
                long submitted = System.nanoTime();
                jobs.submit(() -> {
                    long sent = System.nanoTime();
                    var reply = client.send(write ? writes[node] : reads[node], HttpResponse.BodyHandlers.ofString());
                    long received = System.nanoTime();
                    if (!write && reply.statusCode() == 200 && !Json.readTree(reply.body()).path("token")
                            .path("s3.session-token").asString("").startsWith("load-" + plan.targets[node].db + "-")) {
                        throw new AssertionError("凭据未绑定本域测试角色");
                    }
                    String trace = reply.headers().firstValue("X-Realm-Trace").orElseThrow();
                    results[index] = new Sample(node, write, trace, reply.statusCode(), submitted - due,
                            sent - submitted, received - sent, System.nanoTime() - due);
                    return null;
                });
                outstanding++;
            }
            while (outstanding-- > 0) jobs.take().get();
        } finally {
            pool.shutdownNow();
        }
        int completed = 0;
        while (completed < results.length && results[completed] != null) completed++;
        System.out.write(Json.write(java.util.Arrays.copyOf(results, completed)).getBytes(StandardCharsets.UTF_8));
        System.out.flush();
    }
}
