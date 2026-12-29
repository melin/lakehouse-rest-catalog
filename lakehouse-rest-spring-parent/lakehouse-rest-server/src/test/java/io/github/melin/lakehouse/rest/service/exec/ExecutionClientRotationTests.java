package io.github.melin.lakehouse.rest.service.exec;

import com.sun.net.httpserver.HttpServer;
import io.github.melin.lakehouse.rest.domain.entity.CatalogExecutionClusterEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogExecutionClusterRepository;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实 Fabric8 HTTP 请求，两个回环端点分别表示轮换前后的 API Server。 */
class ExecutionClientRotationTests {
    @Test
    void newRequestsSwitchEndpointsWhileOldRequestCompletes() throws Exception {
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var old = endpoint("old", started, resume);
        var next = endpoint("new", new CountDownLatch(0), new CountDownLatch(0));
        var pool = Executors.newSingleThreadExecutor();
        var factory = new ExecutionClientFactory();
        try {
            var repo = mock(CatalogExecutionClusterRepository.class);
            var cipher = mock(CredentialCipher.class);
            var first = config(old, cipher);
            var second = config(next, cipher);
            when(repo.findByCatalogId("a")).thenReturn(Optional.of(first), Optional.of(second));
            var service = new ExecutionClusterService(repo, null, cipher, factory, Clock.systemUTC(), null, null);
            var pending = pool.submit(() -> readNamespace(service));
            assertTrue(started.await(15, TimeUnit.SECONDS));
            assertEquals("new", readNamespace(service));
            resume.countDown();
            assertEquals("old", pending.get(10, TimeUnit.SECONDS));
        } finally {
            resume.countDown();
            pool.shutdownNow();
            factory.closeAll();
            old.stop(0);
            next.stop(0);
        }
    }

    private String readNamespace(ExecutionClusterService service) {
        try (var lease = service.borrow("a")) {
            return lease.client().namespaces().withName("default").get().getMetadata().getUid();
        }
    }

    private CatalogExecutionClusterEntity config(HttpServer server, CredentialCipher cipher) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        var entity = new CatalogExecutionClusterEntity();
        entity.setCatalogId("a");
        entity.setClusterType("SELF_HOSTED");
        entity.setContextName("test");
        entity.setNamespace("default");
        entity.setApiServer(url);
        entity.setKubeconfigSealed(url);
        when(cipher.reveal(url)).thenReturn("""
                apiVersion: v1
                kind: Config
                current-context: test
                clusters:
                - name: local
                  cluster:
                    server: %s
                contexts:
                - name: test
                  context:
                    cluster: local
                    user: test
                users:
                - name: test
                  user:
                    token: fixture
                """.formatted(url));
        return entity;
    }

    private HttpServer endpoint(String uid, CountDownLatch started, CountDownLatch resume) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/namespaces/default", exchange -> {
            try (exchange) {
                started.countDown();
                if (!resume.await(10, TimeUnit.SECONDS)) return;
                byte[] body = """
                        {"apiVersion":"v1","kind":"Namespace","metadata":{"name":"default","uid":"%s"}}
                        """.formatted(uid).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        return server;
    }
}
