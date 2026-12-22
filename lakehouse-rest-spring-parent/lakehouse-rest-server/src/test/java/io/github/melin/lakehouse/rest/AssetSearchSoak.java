package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.AssetSearchLoadTests.Case;
import io.github.melin.lakehouse.rest.lance.LanceManifestFixture;
import io.github.melin.lakehouse.rest.service.AssetSearchService.Kind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.TestContextManager;

/** 两个 JVM 独立启动应用上下文，共用临时库和 FILE 仓库。阶段间排空请求后变更授权或清单。 */
public final class AssetSearchSoak {
    private static final int CLIENTS = Integer.parseInt(System.getenv().getOrDefault("SEARCH_CLIENTS", "24"));
    private final AssetSearchLoadTests fixture;
    private final Path root;
    private final String node;
    private final Process child;
    private final List<String> names = new ArrayList<>();

    private AssetSearchSoak(AssetSearchLoadTests fixture, Path root, Process child) {
        this.fixture = fixture;
        this.root = root;
        this.child = child;
        node = child == null ? "B" : "A";
        for (String format : List.of("iceberg", "lance", "paimon")) {
            for (int i = 0; i < (format.equals("lance") ? 100 : 5000); i++) {
                names.add("orders_" + i + "/bench_" + format);
            }
        }
        Collections.sort(names);
    }

    static void run(AssetSearchLoadTests fixture, int seconds) throws Exception {
        if (seconds < 5 || seconds > 86400) throw new IllegalArgumentException("SEARCH_SOAK_SECONDS must be 5..86400");
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx1200m", "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                AssetSearchSoak.class.getName(), fixture.root.toString()).redirectErrorStream(true)
                .redirectOutput(fixture.root.resolve("replica.log").toFile()).start();
        try {
            new AssetSearchSoak(fixture, fixture.root, child).exercise(seconds);
            assertTrue(child.waitFor(90, TimeUnit.SECONDS));
            assertEquals(0, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor();
            try (var log = Files.lines(fixture.root.resolve("replica.log"))) {
                log.filter(line -> line.startsWith("SOAK ") || line.startsWith("Caused by:")
                        || line.startsWith("Exception in thread") || line.contains("AssertionFailedError")).forEach(System.out::println);
            }
        }
    }

    public static void main(String[] args) {
        // 独立进程必须将断言失败和启动异常返回父进程，不能等待后台调度线程自然退出。
        try {
            replica(Path.of(args[0]));
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }

    private static void replica(Path root) throws Exception {
        var context = new TestContextManager(AssetSearchLoadTests.class);
        var fixture = new AssetSearchLoadTests();
        context.beforeTestClass();
        try {
            context.prepareTestInstance(fixture);
            new AssetSearchSoak(fixture, root, null)
                    .exercise(Integer.parseInt(System.getenv("SEARCH_SOAK_SECONDS")));
        } finally {
            context.afterTestClass();
            context.getTestContext().markApplicationContextDirty(null);
        }
    }

    private void barrier(String stage) throws Exception {
        Files.createFile(root.resolve(stage + node));
        var peer = root.resolve(stage + (child == null ? "A" : "B"));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
        while (!Files.exists(peer)) {
            if (child != null && !child.isAlive()) fail("Replica exited at " + stage);
            if (System.nanoTime() > deadline) fail("Timed out at " + stage);
            Thread.sleep(50);
        }
    }

    private void exercise(int seconds) throws Exception {
        assertTrue(CLIENTS >= 6 && CLIENTS <= 96);
        var grant = fixture.grants.findById("bench_lance").orElseThrow();
        System.out.printf("SOAK node=%s pid=%d vendor=%s%n", node, ProcessHandle.current().pid(),
                System.getenv("SEARCH_VENDOR"));
        barrier("ready");
        for (int phase = 0; phase < 5; phase++) {
            if (phase == 1 && node.equals("A")) fixture.grants.deleteById(grant.getId());
            if (phase == 2 && node.equals("B")) fixture.grants.save(grant);
            if ((phase == 3 && node.equals("B")) || (phase == 4 && node.equals("A"))) {
                int version = phase - 1;
                var field = new LanceManifestFixture.FieldSpec(2, phase == 3 ? "renamed" : "amount", version, 0,
                        "int64", false);
                Files.write(root.resolve("orders_0/_versions/" + version + ".manifest"),
                        LanceManifestFixture.manifest(version, null, List.of(field), 0, 0));
            }
            barrier("change" + phase);
            var queries = cases(phase);
            for (var query : queries) fixture.execute(query);
            long[] before = fixture.counters();
            barrier("start" + phase);
            measure(phase, queries, seconds / 5 + (phase < seconds % 5 ? 1 : 0));
            barrier("end" + phase);
            if (child != null) {
                var delta = fixture.counters();
                for (int i = 0; i < delta.length; i++) delta[i] -= before[i];
                assertTrue(delta[0] > 0 && delta[2] > 0);
                System.out.printf("SOAK DB phase=%d calls=%d dbMs=%d rows=%d work=%d%n",
                        phase, delta[0], delta[1], delta[2], delta[3]);
            }
            barrier("record" + phase);
        }
        if (Boolean.parseBoolean(System.getenv("SEARCH_MIXED_WIDTH"))) {
            assertTrue(AssetSearchLoadTests.refills.get() > 0);
        }
        assertTrue(AssetSearchLoadTests.maxBatch.get() > 0);
        System.out.printf("SOAK budget=%s clients=%d maxBytes=%d refills=%d%n",
                node, CLIENTS, AssetSearchLoadTests.maxBatch.get(), AssetSearchLoadTests.refills.get());
    }

    private List<Case> cases(int phase) {
        var visible = new ArrayList<>(names.subList(0, 3));
        if (phase == 1 || phase == 3) visible.remove("orders_0/bench_lance");
        var all = names.stream().filter(n -> phase != 3 || !n.equals("orders_0/bench_lance"))
                .sorted(Comparator.comparing(s -> s.substring(s.indexOf('/')))).toList();
        return List.of(new Case("front", "root", Kind.TABLE, 0, names.size(), 0, names.subList(0, 20)),
                new Case("deep", "root", Kind.TABLE, 8000, names.size(), 0, names.subList(8000, 8020)),
                new Case("limited", "reader", Kind.COLUMN, 0, visible.size(), phase == 1 ? 0 : 1, visible),
                new Case("denied", "outsider", Kind.COLUMN, 0, 0, 0, List.of()),
                new Case("all", "root", null, 4999, all.size(), 100, all.subList(4999, 5019)),
                new Case("tail", "root", Kind.TABLE, 10091, names.size(), 0, names.subList(10091, 10100)));
    }

    private void measure(int phase, List<Case> queries, int seconds) throws Exception {
        var pool = Executors.newFixedThreadPool(CLIENTS);
        var probe = Executors.newSingleThreadScheduledExecutor();
        var peak = new AtomicInteger();
        var waiting = new AtomicInteger();
        var metrics = fixture.source.getHikariPoolMXBean();
        var latency = new ArrayList<Long>();
        var checks = new ArrayList<Long>();
        // 按实际执行的查询归类，任务完成顺序与请求分配顺序不同。
        var byCase = queries.stream().map(q -> new ConcurrentLinkedQueue<AssetSearchLoadTests.Timing>()).toList();
        var heap = java.lang.management.ManagementFactory.getMemoryMXBean();
        var peakHeap = new java.util.concurrent.atomic.AtomicLong();
        var job = probe.scheduleWithFixedDelay(() -> {
            peakHeap.accumulateAndGet(heap.getHeapMemoryUsage().getUsed(), Math::max);
            peak.accumulateAndGet(metrics.getActiveConnections(), Math::max);
            waiting.accumulateAndGet(metrics.getThreadsAwaitingConnection(), Math::max);
            long start = System.nanoTime();
            assertEquals(1, fixture.jdbc.queryForObject("select 1", Integer.class));
            checks.add(System.nanoTime() - start);
        }, 0, 250, TimeUnit.MILLISECONDS);
        long start = System.nanoTime();
        var next = new AtomicInteger();
        var counts = new int[queries.size()];
        long manifests = 0;
        try {
            var tasks = new ArrayList<Future<List<Long>>>();
            for (int i = 0; i < CLIENTS; i++) {
                tasks.add(pool.submit(() -> {
                    var times = new ArrayList<Long>();
                    while (!Thread.currentThread().isInterrupted()
                            && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(seconds)) {
                        int index = next.getAndIncrement() % queries.size();
                        var timing = fixture.timed(queries.get(index));
                        times.add(timing.total);
                        byCase.get(index).add(timing);
                    }
                    return times;
                }));
            }
            for (var task : tasks) latency.addAll(task.get(seconds + 120L, TimeUnit.SECONDS));
            if (job.isDone()) job.get();
        } finally {
            pool.shutdownNow();
            probe.shutdown();
            assertTrue(probe.awaitTermination(45, TimeUnit.SECONDS));
            assertTrue(pool.awaitTermination(45, TimeUnit.SECONDS));
        }
        if (!job.isCancelled()) job.get();
        double elapsed = (System.nanoTime() - start) / 1e9;
        assertEquals(next.get(), latency.size());
        assertTrue(latency.size() >= CLIENTS && !checks.isEmpty());
        for (int i = 0; i < latency.size(); i++) {
            counts[i % queries.size()]++;
            manifests += queries.get(i % queries.size()).manifests();
        }
        for (int i = 0; i < queries.size(); i++) {
            var samples = byCase.get(i).stream().map(t -> t.total).sorted().toList();
            assertEquals(counts[i], samples.size());

            System.out.printf(Locale.ROOT, "SOAK case=%s node=%s phase=%d n=%d p95=%.1f p99=%.1f max=%.1f%n",
                    queries.get(i).label(), node, phase, samples.size(), percentile(samples, .95),
                    percentile(samples, .99), percentile(samples, 1));
        }
        Collections.sort(latency);
        // 只统计同一批尾部请求，避免把不同请求的分位数相加。
        long threshold = latency.get((int) Math.ceil(latency.size() * .99) - 1);
        long queue = 0, sql = 0, lance = 0, total = 0, slow = 0;
        for (var group : byCase) {
            for (var t : group) {
                if (t.total < threshold) continue;
                slow++;
                total += t.total;
                queue += t.queue;
                sql += t.sql;
                lance += t.lance;
            }
        }
        double divisor = slow * 1e6;
        System.out.printf(Locale.ROOT, "SOAK tail=%s phase=%d n=%d total=%.2f queue=%.2f sql=%.2f lance=%.2f other=%.2f%n",
                node, phase, slow, total / divisor, queue / divisor, sql / divisor, lance / divisor,
                (total - queue - sql - lance) / divisor);
        Collections.sort(checks);
        System.out.printf(Locale.ROOT, "SOAK node=%s phase=%d sec=%.2f n=%d qps=%.2f p50=%.1f p95=%.1f p99=%.1f "
                        + "active=%d waiting=%d checks=%d probe95=%.1f probeMax=%.1f manifests=%d peakHeapMiB=%.1f cases=%s%n",
                node, phase, elapsed, latency.size(), latency.size() / elapsed, percentile(latency, .50),
                percentile(latency, .95), percentile(latency, .99), peak.get(), waiting.get(), checks.size(),
                percentile(checks, .95), percentile(checks, 1), manifests, peakHeap.get() / 1048576.0, Arrays.toString(counts));
    }

    private static double percentile(List<Long> sorted, double fraction) {
        return sorted.get((int) Math.ceil(sorted.size() * fraction) - 1) / 1e6;
    }
}
