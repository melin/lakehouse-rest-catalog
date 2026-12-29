package io.github.melin.lakehouse.rest.service.exec;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.Watcher;
import io.fabric8.kubernetes.client.WatcherException;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** 仅显式启用。使用隔离命名空间的两份短期身份，禁止传入管理员凭据。 */
@EnabledIfEnvironmentVariable(named = "LC_K8S_CLIENT_TEST", matches = "true")
@SpringBootTest(properties = {
        "lakehouse.rest.execution-client-cache.max-entries=2",
        "lakehouse.rest.execution-client-cache.idle-timeout=3s",
        "lakehouse.rest.metrics.enabled=true",
        "lakehouse.rest.metrics.token=local-scrape",
        "lakehouse.rest.storage.credential-secret-key=${LC_K8S_TEST_KEY}",
        "spring.datasource.url=jdbc:h2:mem:client-rotation;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"})
@ActiveProfiles("test")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ExecutionClientKubernetesLiveTests {
    private static final String CATALOG = "/api/management/v1/catalogs/rotation";
    private static final String CLUSTER = CATALOG + "/execution-cluster";
    private final String namespace = System.getenv("LC_K8S_TEST_NAMESPACE");
    private final JsonMapper json = JsonMapper.builder().build();
    @Autowired MockMvc mvc;
    @Autowired ExecutionClusterService clusters;
    @MockitoSpyBean ExecutionClientFactory factory;
    @Autowired CatalogRepository catalogs;

    @Test
    void concurrentReuseAndRotationWithActiveWatch() throws Exception {
        assertTrue(namespace.startsWith("lc-client-e2e-"));
        var create = post("/api/management/v1/catalogs").contentType(MediaType.APPLICATION_JSON).content("""
                {"catalog":{"type":"INTERNAL","name":"rotation","properties":{},
                "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/rotation"]}}}
                """);
        assertEquals(201, mvc.perform(create).andReturn().getResponse().getStatus());
        String id = catalogs.findByPrefix("rotation").orElseThrow().getId();
        try {
            int version = save("a", null);
            KubernetesClient original = concurrentReads(id, "a");
            version = save(null, version);
            try (var job = clusters.borrowForSubmission(id)) {
                assertSame(original, job.lease().client());
                assertTrue(job.cluster().scanSparkConf().contains("spark.driver.memory=2g"));
            }
            verify(factory, times(1)).build(any());
            KubernetesClient current;
            try (var held = clusters.borrow(id)) {
                assertSame(original, held.client());
                var object = original.configMaps().inNamespace(namespace).withName("marker-a");
                String marker = UUID.randomUUID().toString();
                var changed = new CountDownLatch(1);
                var cm = object.get();
                String rv = cm.getMetadata().getResourceVersion();
                try (var watch = object.withResourceVersion(rv).watch(new Watcher<ConfigMap>() {
                    @Override public void eventReceived(Action action, ConfigMap value) {
                        if (action == Action.MODIFIED && marker.equals(value.getData().get("revision"))) {
                            changed.countDown();
                        }
                    }
                    @Override public void onClose(WatcherException cause) {}
                })) {
                    version = save("b", version);
                    current = concurrentReads(id, "b");
                    assertNotSame(original, current);
                    verify(factory, times(2)).build(any());
                    var restricted = current;
                    assertEquals(403, assertThrows(KubernetesClientException.class, () ->
                            restricted.configMaps().inNamespace(namespace).withName("marker-a").get()).getCode());
                    assertFalse(original.getHttpClient().isClosed());
                    cm.getData().put("revision", marker);
                    original.configMaps().inNamespace(namespace).resource(cm).update();
                    assertTrue(changed.await(12, TimeUnit.SECONDS), "轮换后未收到原 Watch 的事件");
                }
                assertFalse(original.getHttpClient().isClosed());
            }
            assertClosed(original);
            assertFalse(current.getHttpClient().isClosed());
            for (String identity : new String[]{"a", "b", "a", "b"}) {
                version = save(identity, version);
                assertClosed(current);
                try (var lease = clusters.borrow(id)) {
                    current = lease.client();
                    checkMarker(current, identity);
                }
            }
            var resolved = clusters.resolve(clusters.findEntity(id), ExecutionClusterService.Purpose.PROBE);
            assertEquals(204, mvc.perform(delete(CLUSTER)).andReturn().getResponse().getStatus());
            assertClosed(current);
            verify(factory, times(6)).build(any());
            assertEquals(0, factory.cachedClients());
            assertThrows(ExecutionProbeException.class, () -> clusters.borrow(id));
            verifyResourceLimits(resolved);
        } finally {
            factory.closeAll();
        }
    }

    private KubernetesClient concurrentReads(String id, String identity) throws Exception {
        var pool = Executors.newFixedThreadPool(12);
        var ready = new CountDownLatch(12);
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<KubernetesClient>>();
        try {
            for (int i = 0; i < 12; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    try (var lease = clusters.borrow(id)) {
                        checkMarker(lease.client(), identity);
                        return lease.client();
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var first = results.get(0).get(30, TimeUnit.SECONDS);
            for (var result : results) assertSame(first, result.get(30, TimeUnit.SECONDS));
            assertEquals(1, factory.cachedClients());
            return first;
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
    }

    private void verifyResourceLimits(ResolvedCluster resolved) throws Exception {
        KubernetesClient original;
        try (var held = factory.borrow("held", "v1", () -> resolved)) {
            original = held.client();
            checkMarker(original, "b");
            KubernetesClient idle;
            try (var lease = factory.borrow("idle", "v1", () -> resolved)) {
                idle = lease.client();
                checkMarker(idle, "b");
            }
            try (var lease = factory.borrow("recent", "v1", () -> resolved)) {
                checkMarker(lease.client(), "b");
                String snapshot = scrape();
                assertTrue(snapshot.contains("lakehouse_execution_client_capacity 2"));
                assertTrue(snapshot.contains("lakehouse_execution_client_cached 2"));
                assertTrue(snapshot.contains("lakehouse_execution_client_open 3"));
                assertTrue(snapshot.contains("lakehouse_execution_client_leases 2"));
                assertTrue(snapshot.contains("lakehouse_execution_client_evictions_total{reason=\"capacity\"} 1"));
                assertTrue(snapshot.contains("jvm_threads_live "));
                if (java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                        instanceof com.sun.management.UnixOperatingSystemMXBean) {
                    assertTrue(snapshot.contains("process_files_open "));
                    assertTrue(snapshot.contains("process_files_max "));
                }
                assertFalse(snapshot.contains(namespace));
                assertFalse(snapshot.contains("marker-b"));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                while (factory.cachedClients() > 1 && System.nanoTime() < deadline) Thread.sleep(50);
                assertEquals(1, factory.cachedClients());
                assertClosed(idle);
                checkMarker(lease.client(), "b");
                checkMarker(original, "b");
            }
        }
        assertClosed(original);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (!scrape().contains("lakehouse_execution_client_open 0") && System.nanoTime() < deadline) Thread.sleep(150);
        String drained = scrape();
        assertTrue(drained.contains("lakehouse_execution_client_evictions_total{reason=\"idle\"} 2"));
        assertTrue(drained.contains("lakehouse_execution_client_open 0"));
        assertTrue(drained.contains("lakehouse_execution_client_leases 0"));
        assertEquals(0, factory.cachedClients());
    }

    private String scrape() throws Exception {
        var response = mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer local-scrape"))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    private void checkMarker(KubernetesClient client, String identity) {
        assertEquals(identity, client.configMaps().inNamespace(namespace)
                .withName("marker-" + identity).get().getData().get("identity"));
    }

    private void assertClosed(KubernetesClient client) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!client.getHttpClient().isClosed() && System.nanoTime() < deadline) Thread.sleep(20);
        assertTrue(client.getHttpClient().isClosed(), "客户端 HTTP 资源未释放");
    }

    private int save(String identity, Integer version) throws Exception {
        var body = new HashMap<String, Object>();
        if (version != null) body.put("entityVersion", version);
        if (identity != null) {
            Path dir = Path.of(System.getenv("LC_K8S_TEST_DIR"));
            String ca = Base64.getEncoder().encodeToString(Files.readAllBytes(dir.resolve("ca.pem")));
            String token = Files.readString(dir.resolve(identity)).trim();
            body.put("kubeconfig", json.writeValueAsString(Map.of("apiVersion", "v1", "kind", "Config",
                    "current-context", "test",
                    "clusters", new Object[]{Map.of("name", "test", "cluster", Map.of(
                            "server", System.getenv("LC_K8S_TEST_SERVER"), "certificate-authority-data", ca))},
                    "contexts", new Object[]{Map.of("name", "test", "context", Map.of("cluster", "test", "user", "test"))},
                    "users", new Object[]{Map.of("name", "test", "user", Map.of("token", token))})));
        }
        body.put("contextName", "test");
        body.put("clusterType", "SELF_HOSTED");
        body.put("namespace", namespace);
        body.put("image", "registry.example.com/fixture:1");
        body.put("callbackBaseUrl", "http://localhost:8080");
        if (identity == null) body.put("scanSparkConf", "spark.driver.memory=2g");
        var response = mvc.perform(put(CLUSTER).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body))).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return json.readTree(response.getContentAsByteArray()).get("entityVersion").asInt();
    }
}
