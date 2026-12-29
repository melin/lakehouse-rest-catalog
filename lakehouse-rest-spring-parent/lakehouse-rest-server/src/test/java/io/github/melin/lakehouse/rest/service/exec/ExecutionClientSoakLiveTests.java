package io.github.melin.lakehouse.rest.service.exec;

import com.sun.management.UnixOperatingSystemMXBean;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogExecutionClusterEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogExecutionClusterRepository;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用两个仅有指定 ConfigMap 读取权限的身份，显式启用。仅替换配置行来源。 */
@EnabledIfEnvironmentVariable(named = "LC_K8S_CLIENT_SOAK", matches = "true")
class ExecutionClientSoakLiveTests {
    private final Map<String, CatalogExecutionClusterEntity> rows = new ConcurrentHashMap<>();
    private final AtomicInteger builds = new AtomicInteger();
    private final AtomicInteger reads = new AtomicInteger();
    private final ConcurrentLinkedQueue<KubernetesClient> open = new ConcurrentLinkedQueue<>();
    private final String namespace = System.getenv("LC_K8S_TEST_NAMESPACE");
    private final UnixOperatingSystemMXBean os =
            (UnixOperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private final int capacity = Integer.parseInt(System.getenv().getOrDefault("LC_K8S_CAPACITY", "32"));
    private final int idle = Integer.parseInt(System.getenv().getOrDefault("LC_K8S_IDLE_SECONDS", "600"));
    private final boolean comparison = Boolean.parseBoolean(System.getenv("LC_K8S_COMPARE"));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private RestServerProperties settings() {
        var properties = new RestServerProperties();
        properties.getExecutionClientCache().setMaxEntries(capacity);
        properties.getExecutionClientCache().setIdleTimeout(Duration.ofSeconds(idle));
        return properties;
    }

    private final ExecutionClientFactory factory = new ExecutionClientFactory(settings()) {
        @Override KubernetesClient build(ResolvedCluster config) {
            var client = super.build(config);
            builds.incrementAndGet();
            open.add(client);
            return client;
        }
    };
    private int rotations, pins;
    private long peakFd, peakThreads, warmFd, warmThreads;

    @Test
    void rotateAndEvict() throws Exception {
        assertTrue(namespace.startsWith("lc-client-"));
        int seconds = Integer.parseInt(System.getenv().getOrDefault("LC_K8S_SOAK_SECONDS", "1800"));
        assertTrue(seconds >= (comparison ? 40 : 30) && seconds <= 3600);
        assertTrue(capacity >= 8 && capacity <= 32 && idle >= 4);
        factory.bindTo(meters);
        var properties = settings();
        properties.getStorage().setCredentialSecretKey(System.getenv("LC_K8S_TEST_KEY"));
        var cipher = new CredentialCipher(properties);
        var repo = mock(CatalogExecutionClusterRepository.class, withSettings().stubOnly());
        when(repo.findByCatalogId(anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(0))));
        var service = new ExecutionClusterService(repo, null, cipher, factory, Clock.systemUTC(), properties, null);
        var a = config("hot", "a", cipher);
        var b = config("hot", "b", cipher);
        for (int i = 0; i < 40; i++) {
            String id = "cold-" + i;
            rows.put(id, config(id, "a", cipher));
        }
        var pool = Executors.newFixedThreadPool(8);
        ExecutionClientFactory.Lease pinned = null;
        try {
            rows.put("hot", a);
            for (int i = 0; i < 8; i++) {
                try (var lease = service.borrow("hot")) {
                    read(lease.client(), "a");
                }
            }
            factory.invalidate("hot", ExecutionClusterService.clientKey(a));
            Thread.sleep(3000);
            sample("warm", 0);
            assertTrue(open.isEmpty());
            long start = System.nanoTime();
            long report = start;
            int round = 0;
            while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(seconds)) {
                long tick = System.nanoTime();
                boolean rotate = round > 0 && round % 4 == 0;
                boolean useA = (round / 4) % 2 == 0;
                int before = builds.get();
                try (var old = rotate ? service.borrow("hot") : null) {
                    if (rotate) {
                        rows.put("hot", useA ? a : b);
                        rotations++;
                    }
                    var tasks = new ArrayList<java.util.concurrent.Callable<KubernetesClient>>();
                    // 对照模式下每组 20 个冷目录连续扫两遍，复用间隔约 10 秒。
                    int offset = comparison ? (round / 20 % 2) * 20 + (round % 10) * 2 : 2 * round % 40;
                    for (int i = 0; i < 8; i++) {
                        boolean hot = i < 6;
                        String id = hot ? "hot" : "cold-" + (offset + i - 6);
                        tasks.add(() -> {
                            try (var lease = service.borrow(id)) {
                                read(lease.client(), hot && !useA ? "b" : "a");
                                return lease.client();
                            }
                        });
                    }
                    var results = pool.invokeAll(tasks, 45, TimeUnit.SECONDS);
                    var first = results.get(0).get();
                    for (int i = 1; i < 8; i++) {
                        var actual = results.get(i).get();
                        if (i < 6) assertSame(first, actual);
                    }
                    if (old != null) {
                        assertNotSame(first, old.client());
                        read(old.client(), useA ? "b" : "a");
                    }
                }
                if (!comparison && capacity == 32 && idle == 600) {
                    assertEquals(2 + (rotate || round == 0 ? 1 : 0), builds.get() - before);
                    assertEquals(Math.min(32, 3 + round * 2), factory.cachedClients());
                }
                assertTrue(factory.cachedClients() <= capacity);
                int cycle = comparison ? 40 : 20;
                if (round % cycle == 0) pinned = service.borrow("cold-0");
                if (round % cycle == (comparison ? 36 : 16)) {
                    if (!comparison || idle >= 600) {
                        assertFalse(factory.cachedCatalogIds().contains("cold-0"));
                    }
                    read(pinned.client(), "a");
                    pinned.close();
                    pinned = null;
                    pins++;
                }
                round++;
                long now = System.nanoTime();
                if (now >= report) {
                    sample("load", TimeUnit.NANOSECONDS.toSeconds(now - start));
                    report = now + TimeUnit.SECONDS.toNanos(30);
                }
                // 每秒最多一轮，主机繁忙时不追赶积压。
                TimeUnit.NANOSECONDS.sleep(Math.max(0, TimeUnit.SECONDS.toNanos(1) - (System.nanoTime() - tick)));
            }
            sample("end", TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start));
            assertTrue(rotations > 0 && pins > 0);
            if (pinned != null) {
                pinned.close();
                pinned = null;
            }
            if (comparison && idle <= 10) {
                // 工厂仍运行，无借用时应自主清空缓存。
                Thread.sleep((2L * idle + 3) * 1000);
                sample("idle", 2L * idle + 3);
                assertEquals(0, factory.cachedClients());
                assertTrue(open.isEmpty());
            }
        } finally {
            if (pinned != null) pinned.close();
            pool.shutdownNow();
            factory.closeAll();
        }
        for (int i = 1; i <= 6; i++) {
            Thread.sleep(5000);
            sample("drain", i * 5);
        }
        assertEquals(0, factory.cachedClients());
        assertEquals(0, gauge("leases"));
        assertEquals(0, gauge("open"));
        assertEquals(0, count("errors", "phase", "close"));
        assertEquals(0, count("errors", "phase", "build"));
        assertEquals(builds.get(), count("lookups", "result", "miss"));
        meters.close();
        assertTrue(os.getOpenFileDescriptorCount() <= warmFd + 12, "静置后描述符仍高于预热基线");
        assertTrue(ManagementFactory.getThreadMXBean().getThreadCount() <= warmThreads + 8,
                "静置后线程数仍高于预热基线");
        assertTrue(open.isEmpty(), "存在未关闭的 HTTP 客户端");
    }

    private void read(KubernetesClient client, String identity) {
        assertFalse(client.getHttpClient().isClosed());
        assertEquals(identity, client.configMaps().inNamespace(namespace)
                .withName("marker-" + identity).get().getData().get("identity"));
        reads.incrementAndGet();
    }

    private long count(String name, String tag, String value) {
        return (long) meters.get("lakehouse.execution.client." + name).tag(tag, value).functionCounter().count();
    }

    private long gauge(String name) {
        return (long) meters.get("lakehouse.execution.client." + name).gauge().value();
    }

    private void sample(String phase, long elapsed) {
        open.removeIf(client -> client.getHttpClient().isClosed());
        long fd = os.getOpenFileDescriptorCount();
        long threads = ManagementFactory.getThreadMXBean().getThreadCount();
        long vertx = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("vert.x-")).count();
        if ("warm".equals(phase)) {
            warmFd = fd;
            warmThreads = threads;
        }
        peakFd = Math.max(peakFd, fd);
        peakThreads = Math.max(peakThreads, threads);
        System.out.printf("SOAK pid=%d phase=%s sec=%d reads=%d builds=%d rotations=%d lru=%d pins=%d "
                        + "cached=%d open=%d threads=%d vertx=%d fd=%d peakThreads=%d peakFd=%d "
                        + "capacity=%d ttl=%d hits=%d misses=%d idle=%d config=%d leases=%d live=%d%n",
                ProcessHandle.current().pid(), phase, elapsed, reads.get(), builds.get(), rotations,
                count("evictions", "reason", "capacity"),
                pins, factory.cachedClients(), open.size(), threads, vertx, fd, peakThreads, peakFd,
                capacity, idle, count("lookups", "result", "hit"), count("lookups", "result", "miss"),
                count("evictions", "reason", "idle"), count("evictions", "reason", "config"),
                gauge("leases"), gauge("open"));
        assertTrue(open.size() <= 40, "已淘汰的 HTTP 客户端持续积压");
    }

    private CatalogExecutionClusterEntity config(String id, String identity, CredentialCipher cipher)
            throws Exception {
        Path dir = Path.of(System.getenv("LC_K8S_TEST_DIR"));
        String server = System.getenv("LC_K8S_TEST_SERVER");
        String ca = Base64.getEncoder().encodeToString(Files.readAllBytes(dir.resolve("ca.pem")));
        String token = Files.readString(dir.resolve(identity)).trim();
        String yaml = JsonMapper.builder().build().writeValueAsString(Map.of("apiVersion", "v1", "kind", "Config",
                "current-context", "test",
                "clusters", List.of(Map.of("name", "test", "cluster", Map.of(
                        "server", server, "certificate-authority-data", ca))),
                "contexts", List.of(Map.of("name", "test", "context", Map.of("cluster", "test", "user", "test"))),
                "users", List.of(Map.of("name", "test", "user", Map.of("token", token)))));
        var entity = new CatalogExecutionClusterEntity();
        entity.setId(id);
        entity.setCatalogId(id);
        entity.setNamespace(namespace);
        entity.setApiServer(server);
        entity.setKubeconfigSealed(cipher.seal(yaml));
        entity.setContextName("test");
        entity.setClusterType("SELF_HOSTED");
        return entity;
    }
}
