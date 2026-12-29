package io.github.melin.lakehouse.rest.config;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class RealmTraceWriterTests {
    private final RealmContext realm = new RealmContext(UUID.randomUUID(), 2, 1, "A");
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CompletableFuture<Void> release = new CompletableFuture<>();
    private final List<Integer> sizes = new CopyOnWriteArrayList<>();
    private final List<String> written = new CopyOnWriteArrayList<>();
    private final JdbcTemplate jdbc = new JdbcTemplate() {
        @Override public int update(String sql, Object... args) {
            sizes.add(args.length / 8);
            if ("hold".equals(args[0])) {
                entered.countDown();
                release.orTimeout(10, TimeUnit.SECONDS).join();
            }
            for (int i = 0; i < args.length; i += 8) {
                assertEquals(realm.instanceId().toString(), args[i + 1]);
                if ("bad".equals(args[i])) throw new DataIntegrityViolationException("invalid");
                if ("offline".equals(args[i])) throw new DataAccessResourceFailureException("offline");
            }
            for (int i = 0; i < args.length; i += 8) written.add((String) args[i]);
            return args.length / 8;
        }
    };
    private final RealmTraceWriter writer = new RealmTraceWriter(jdbc, 1);

    @Test void slowInsertDoesNotBlockIndependentWrite() throws Exception {
        var parallel = new RealmTraceWriter(jdbc);
        var hold = CompletableFuture.runAsync(() -> parallel.write(realm,
                new RealmTasks.Trace("hold", 2, 1, 1, "actor", "REQUEST", 200)));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            parallel.write(realm, new RealmTasks.Trace("other", 2, 1, 1, "actor", "REVOKE", 200));
            assertEquals(List.of("other"), written);
        } finally {
            release.complete(null);
            hold.get(5, TimeUnit.SECONDS);
        }
    }

    private void write(String id) {
        writer.write(realm, new RealmTasks.Trace(id, 2, 1, 1, "actor", "REQUEST", 200));
    }

    private CompletableFuture<Void> waiting(String id) {
        var result = new CompletableFuture<Void>();
        var thread = new Thread(() -> {
            try {
                write(id);
                result.complete(null);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        thread.start();
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            while (thread.getState() != Thread.State.WAITING && !result.isDone()) Thread.sleep(2);
        });
        assertFalse(result.isDone());
        return result;
    }

    private void contention(String second, boolean firstFails, boolean secondFails) throws Exception {
        var hold = CompletableFuture.runAsync(() -> write("hold"));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var first = waiting("ok");
            var next = waiting(second);
            release.complete(null);
            hold.get(5, TimeUnit.SECONDS);
            if (firstFails) assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> first.get(5, TimeUnit.SECONDS));
            else first.get(5, TimeUnit.SECONDS);
            if (secondFails) assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> next.get(5, TimeUnit.SECONDS));
            else next.get(5, TimeUnit.SECONDS);
        } finally {
            release.complete(null);
        }
    }

    @Test void joinsOnlyWaitingRowsAndWaitsForCommit() throws Exception {
        contention("other", false, false);
        assertEquals(List.of(1, 2), sizes);
        assertEquals(List.of("hold", "ok", "other"), written);
    }

    @Test void isolatesConstraintViolation() throws Exception {
        contention("bad", false, true);
        assertEquals(List.of(1, 2, 1, 1), sizes);
        assertEquals(List.of("hold", "ok"), written);
    }

    @Test void ambiguousFailureIsNotRetriedAndReleasesWaiters() throws Exception {
        contention("offline", true, true);
        write("after");
        assertEquals(List.of(1, 2, 1), sizes);
        assertEquals(List.of("hold", "after"), written);
    }

    @Test void transactionUsesItsOwnConnection() throws Exception {
        var hold = CompletableFuture.runAsync(() -> write("hold"));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            TransactionSynchronizationManager.setActualTransactionActive(true);
            write("tx");
            assertEquals(List.of("tx"), written);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            release.complete(null);
            hold.get(5, TimeUnit.SECONDS);
        }
    }
}
