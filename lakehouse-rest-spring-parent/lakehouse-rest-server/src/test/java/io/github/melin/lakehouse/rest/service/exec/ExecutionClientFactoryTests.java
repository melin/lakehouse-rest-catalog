package io.github.melin.lakehouse.rest.service.exec;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.melin.lakehouse.rest.config.RestServerProperties.ExecutionClientCache;
import io.github.melin.lakehouse.rest.domain.entity.CatalogExecutionClusterEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogExecutionClusterRepository;
import io.github.melin.lakehouse.rest.support.CredentialCipher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExecutionClientFactoryTests {
    @Test
    void concurrentBuildSharesOneClientWithoutBlockingOtherCatalogs() throws Exception {
        var factory = spy(new ExecutionClientFactory());
        var first = mock(ResolvedCluster.class);
        var other = mock(ResolvedCluster.class);
        var client = mock(KubernetesClient.class);
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            assertTrue(resume.await(10, TimeUnit.SECONDS));
            return client;
        }).when(factory).build(first);
        doReturn(mock(KubernetesClient.class)).when(factory).build(other);
        var pool = Executors.newFixedThreadPool(3);
        try {
            var a = pool.submit(() -> factory.borrow("a", "1", () -> first));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var b = pool.submit(() -> factory.borrow("a", "1", () -> fail("重复解析")));
            var c = pool.submit(() -> factory.borrow("b", "1", () -> other));
            c.get(5, TimeUnit.SECONDS).close();
            resume.countDown();
            try (var x = a.get(5, TimeUnit.SECONDS); var y = b.get(5, TimeUnit.SECONDS)) {
                assertSame(client, x.client());
                assertSame(client, y.client());
                factory.invalidate("a", "1");
                x.close();
                x.close();
                verify(client, never()).close();
            }
            verify(client).close();
            verify(factory).build(first);
        } finally {
            resume.countDown();
            pool.shutdownNow();
            factory.closeAll();
        }
    }

    @Test
    void failedRotationNeverFallsBackAndOldLeaseDrains() {
        var factory = spy(new ExecutionClientFactory());
        var old = mock(KubernetesClient.class);
        var next = mock(KubernetesClient.class);
        doReturn(old, next).when(factory).build(any());
        var config = mock(ResolvedCluster.class);
        try (var held = factory.borrow("c", "old", () -> config)) {
            assertThrows(IllegalArgumentException.class, () -> factory.borrow("c", "new", () -> {
                throw new IllegalArgumentException("配置不可用");
            }));
            assertEquals(0, factory.cachedClients());
            try (var current = factory.borrow("c", "new", () -> config)) {
                factory.invalidate("c", "old");
                assertEquals(1, factory.cachedClients());
                factory.closeAll();
                assertSame(next, current.client());
                assertSame(old, held.client());
                verify(old, never()).close();
                verify(next, never()).close();
            }
            verify(next).close();
        }
        verify(old).close();
        assertThrows(IllegalStateException.class, () -> factory.borrow("c", "new", () -> config));
    }

    @Test
    void evictionWaitsForActiveRequest() {
        var factory = spy(new ExecutionClientFactory());
        doAnswer(call -> mock(KubernetesClient.class)).when(factory).build(any());
        var config = mock(ResolvedCluster.class);
        var held = factory.borrow("first", "1", () -> config);
        var client = held.client();
        for (int i = 0; i < 32; i++) factory.borrow("c" + i, "1", () -> config).close();
        assertEquals(32, factory.cachedClients());
        assertFalse(factory.cachedCatalogIds().contains("first"));
        verify(client, never()).close();
        held.close();
        verify(client).close();
        factory.closeAll();
    }

    @Test
    void rereadsCurrentJobSettingsButOnlyDecryptsConnectionOnMiss() {
        var repository = mock(CatalogExecutionClusterRepository.class);
        var cipher = mock(CredentialCipher.class);
        var factory = spy(new ExecutionClientFactory());
        var first = mock(KubernetesClient.class);
        var second = mock(KubernetesClient.class);
        doReturn(first, second).when(factory).build(any());
        var service = new ExecutionClusterService(repository, null, cipher, factory, Clock.systemUTC(), null, null);
        var entity = new CatalogExecutionClusterEntity();
        entity.setClusterType("SELF_HOSTED");
        entity.setCatalogId("a");
        entity.setKubeconfigSealed("one");
        when(repository.findByCatalogId("a")).thenReturn(Optional.of(entity));
        try (var held = service.borrow("a")) {
            entity.setImage("changed");
            entity.setScanSparkConf("spark.driver.memory=4g");
            entity.setCatalogTokenSealed("job");
            try (var job = service.borrowForSubmission("a")) {
                assertSame(first, job.lease().client());
                assertEquals("changed", job.cluster().image());
                assertEquals("spark.driver.memory=4g", job.cluster().scanSparkConf().get(0));
            }
            entity.setKubeconfigSealed("two");
            try (var next = service.borrow("a")) {
                assertSame(second, next.client());
                verify(first, never()).close();
            }
            verify(cipher).reveal("one");
            verify(cipher).reveal("two");
            verify(cipher).reveal("job");
            verify(repository, times(3)).findByCatalogId("a");
        }
        verify(first).close();
        factory.closeAll();
    }

    @Test
    void rollbackKeepsClientAndDeleteRetiresItOnlyAfterCommit() {
        var repository = mock(CatalogExecutionClusterRepository.class);
        var catalogs = mock(io.github.melin.lakehouse.rest.domain.repo.CatalogRepository.class);
        var catalog = new io.github.melin.lakehouse.rest.domain.entity.CatalogEntity();
        catalog.setId("a");
        when(catalogs.findByPrefix("a")).thenReturn(Optional.of(catalog));
        var entity = new CatalogExecutionClusterEntity();
        entity.setCatalogId("a");
        entity.setClusterType("SELF_HOSTED");
        when(repository.findByCatalogId("a")).thenReturn(Optional.of(entity));
        var factory = spy(new ExecutionClientFactory());
        var client = mock(KubernetesClient.class);
        doReturn(client).when(factory).build(any());
        var service = new ExecutionClusterService(repository, catalogs, null, factory, Clock.systemUTC(), null, null);
        service.borrow("a").close();
        for (boolean commit : new boolean[]{false, true}) {
            TransactionSynchronizationManager.initSynchronization();
            try {
                service.delete("a");
                assertEquals(1, factory.cachedClients());
                if (commit) TransactionSynchronizationUtils.triggerAfterCommit();
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
            assertEquals(commit ? 0 : 1, factory.cachedClients());
        }
        verify(client).close();
        factory.closeAll();
    }

    @Test
    void rejectsInvalidLimits() {
        var settings = new ExecutionClientCache();
        settings.setMaxEntries(0);
        assertThrows(IllegalArgumentException.class, () -> new ExecutionClientFactory(settings, System::nanoTime));
        settings.setMaxEntries(1);
        settings.setIdleTimeout(Duration.ZERO);
        assertThrows(IllegalArgumentException.class, () -> new ExecutionClientFactory(settings, System::nanoTime));
    }

    @Test
    void idleClockStartsAtLastReleaseAndExpiredHitRebuilds() {
        var clock = new AtomicLong();
        var settings = new ExecutionClientCache();
        settings.setIdleTimeout(Duration.ofSeconds(60));
        long ttl = settings.getIdleTimeout().toNanos();
        var factory = spy(new ExecutionClientFactory(settings, clock::get));
        var first = mock(KubernetesClient.class);
        var second = mock(KubernetesClient.class);
        doReturn(first, second).when(factory).build(any());
        var registry = new SimpleMeterRegistry();
        try {
            factory.bindTo(registry);
            var held = factory.borrow("a", "1", () -> null);
            factory.borrow("a", "1", () -> fail()).close();
            clock.set(ttl);
            factory.evictIdle();
            verifyNoInteractions(first);
            held.close();
            held.close();
            clock.set(2 * ttl - 1);
            factory.evictIdle();
            assertEquals(1, factory.cachedClients());
            clock.incrementAndGet();
            try (var next = factory.borrow("a", "1", () -> null)) {
                assertSame(second, next.client());
                verify(first).close();
            }
            clock.addAndGet(ttl);
            factory.evictIdle();
            verify(second).close();
            assertEquals(0, factory.cachedClients());
            assertEquals(2, registry.get("lakehouse.execution.client.evictions").tag("reason", "idle").functionCounter().count());
            assertEquals(0, registry.get("lakehouse.execution.client.open").gauge().value());
            assertEquals(0, registry.get("lakehouse.execution.client.leases").gauge().value());
        } finally {
            factory.closeAll();
            registry.close();
        }
    }

    @Test
    void failedBuildAndCloseAreVisible() {
        var factory = spy(new ExecutionClientFactory());
        var client = mock(KubernetesClient.class);
        doReturn(client).when(factory).build(any());
        doThrow(new IllegalStateException()).when(client).close();
        var registry = new SimpleMeterRegistry();
        try {
            factory.bindTo(registry);
            assertThrows(IllegalArgumentException.class, () -> factory.borrow("a", "1", () -> {
                throw new IllegalArgumentException();
            }));
            factory.borrow("a", "2", () -> null).close();
            factory.invalidate("a", "2");
            for (String phase : new String[]{"build", "close"}) {
                assertEquals(1, registry.get("lakehouse.execution.client.errors").tag("phase", phase).functionCounter().count());
            }
            assertEquals(1, registry.get("lakehouse.execution.client.open").gauge().value());
            assertEquals(0, registry.get("lakehouse.execution.client.leases").gauge().value());
        } finally {
            factory.closeAll();
            registry.close();
        }
    }
}
