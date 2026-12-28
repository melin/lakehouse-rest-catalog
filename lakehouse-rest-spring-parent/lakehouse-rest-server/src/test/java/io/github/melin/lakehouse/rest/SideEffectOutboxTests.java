package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.melin.lakehouse.rest.config.BearerAuthInterceptor;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.service.TransactionalCommitGuard;
import io.github.melin.lakehouse.rest.support.ApiException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.github.melin.lakehouse.rest.domain.entity.SideEffectOutboxEntity;
import io.github.melin.lakehouse.rest.domain.repo.AuditEventRepository;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.event.CatalogEvent;
import io.github.melin.lakehouse.rest.event.CatalogEventPublisher;
import io.github.melin.lakehouse.rest.event.CatalogEventType;
import io.github.melin.lakehouse.rest.service.SideEffectOutbox;
import io.github.melin.lakehouse.rest.service.SideEffectOutboxDispatcher;
import io.github.melin.lakehouse.rest.event.AuditEventPersistListener;
import io.github.melin.lakehouse.rest.event.CatalogEventListener;
import io.github.melin.lakehouse.rest.event.EventListenerSettings;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * outbox 的三条语义：同事务落库、唯一键去重、失败退避到封顶。
 *
 * <p>为什么不并进 {@code OptimizationApiTests}：outbox 是<b>开关</b>（默认同步投递），
 * 而这个类要把它打开。为了一个开关去污染那条主用例上下文的属性，
 * 会让「默认行为」再也没有干净的执行环境。
 *
 * <p>投递节拍设成 {@code PT1H}：这里手调 {@code tick()}，不让后台线程与断言竞争。
 * 这是这类测试唯一可靠的做法——靠 {@code sleep} 等一个节拍，
 * 在机器一卡时就会假失败。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "lakehouse.rest.event.outbox-enabled=true",
        "lakehouse.rest.event.outbox-interval=PT1H",
        "lakehouse.rest.optimization.scheduler-enabled=false"
})
class SideEffectOutboxTests {

    @Autowired
    private SideEffectOutbox outbox;
    @Autowired
    private SideEffectOutboxDispatcher dispatcher;
    @Autowired
    private SideEffectOutboxRepository repository;
    @Autowired
    private AuditEventRepository auditEventRepository;
    @Autowired
    private CatalogEventPublisher events;

    /**
     * 每个用例前清空 outbox。
     *
     * <p>清空是安全的：测试库（{@code jdbc:h2:mem:paimon}）在同一个 JVM 里跨测试类共享，
     * 但只有本类会写这张表——别的上下文的 outbox 开关是关的。
     */
    @BeforeEach
    void clear() {
        repository.deleteAll();
    }

    @Test
    void eventSubscriptionsAndAuditFollowTransaction(@Autowired PlatformTransactionManager manager) {
        var calls = new AtomicInteger();
        var ignored = new AtomicInteger();
        var subscriptions = new MockEnvironment()
                .withProperty("lakehouse.rest.event-listener.types", "broken,matched,other,db")
                .withProperty("lakehouse.rest.event-listener.matched.enabled-event-categories", "optimization")
                .withProperty("lakehouse.rest.event-listener.other.enabled-event-types", "table.created");
        List<CatalogEventListener> listeners = List.of(
                listener("broken", () -> { throw new IllegalStateException("test listener failure"); }),
                listener("matched", calls::incrementAndGet), listener("other", ignored::incrementAndGet),
                new AuditEventPersistListener(auditEventRepository));
        var publisher = new CatalogEventPublisher(listeners, new EventListenerSettings(subscriptions, listeners));
        var tx = new TransactionTemplate(manager);
        long before = auditEventRepository.count();
        for (boolean rollback : List.of(false, true)) {
            String key = "transaction-" + rollback;
            tx.executeWithoutResult(status -> {
                var event = events.newEvent(CatalogEventType.OPTIMIZATION_JOB_SUCCEEDED,
                        "events", CatalogEvent.TARGET_JOB, key, Map.of());
                outbox.enqueueEvent(event, key);
                publisher.publish(event);
                if (rollback) {
                    status.setRollbackOnly();
                }
            });
            assertEquals(!rollback, repository.existsByIdempotencyKey(key));
            assertEquals(before + 1, auditEventRepository.count());
        }
        assertEquals(2, calls.get(), "同步监听在事务完成之前执行");
        assertEquals(0, ignored.get());
    }

    private static CatalogEventListener listener(String name, Runnable action) {
        return new CatalogEventListener() {
            public String name() { return name; }
            public void onEvent(CatalogEvent event) { action.run(); }
        };
    }

    /** 同一次副作用登记两次只有一行：幂等键是业务键，重试不该产生第二行。 */
    @Test
    void enqueueIsIdempotentByBusinessKey() {
        CatalogEvent event = events.newEvent(CatalogEventType.OPTIMIZATION_JOB_SUCCEEDED,
                "catalog-a", CatalogEvent.TARGET_JOB, "job-1", Map.of("state", "SUCCESS"));
        outbox.enqueueEvent(event, "job-1:SUCCESS");
        outbox.enqueueEvent(event, "job-1:SUCCESS");

        assertEquals(1, repository.count(), "同一业务键只应有一行");
        SideEffectOutboxEntity row = repository.findAll().get(0);
        assertEquals(SideEffectOutboxEntity.NEW, row.getStatus());
        assertTrue(row.getPayload().contains("job-1"));
    }

    @Test
    void staleAttemptCannotConfirmOrRescheduleNewClaim() {
        var event = events.newEvent(CatalogEventType.OPTIMIZATION_JOB_SUCCEEDED,
                "test", CatalogEvent.TARGET_JOB, "stale", Map.of());
        outbox.enqueueEvent(event, "stale");
        var row = repository.findAll().get(0);
        long due = row.getNextRetryAt();
        assertEquals(0, repository.claim(row.getId(), 0, due - 1));
        assertEquals(1, repository.claim(row.getId(), 0, due));
        assertEquals(1, repository.releaseStuck(due + 10, due + 5, SideEffectOutboxDispatcher.MAX_ATTEMPTS));
        assertEquals(0, repository.claim(row.getId(), 0, due + 11));
        assertEquals(1, repository.claim(row.getId(), 1, due + 11));
        long before = auditEventRepository.count();
        outbox.deliverAndConfirm(row, 1, 12);
        assertEquals(before, auditEventRepository.count());
        assertEquals(0, repository.reschedule(row.getId(), 1, 30, "old", 12));
        assertEquals(0, repository.markFailed(row.getId(), 1, "old", 12));
        outbox.deliverAndConfirm(row, 2, 13);
        assertEquals(before + 1, auditEventRepository.count());
        assertEquals(SideEffectOutboxEntity.CONFIRMED, repository.findById(row.getId()).orElseThrow().getStatus());
    }

    /** 正常路径：{@code NEW → CONFIRMED}，事件真的被监听器收到（落进审计表）。 */
    @Test
    void deliveryPublishesTheEventAndConfirms() {
        CatalogEvent event = events.newEvent(CatalogEventType.OPTIMIZATION_JOB_SUCCEEDED,
                "catalog-b", CatalogEvent.TARGET_JOB, "job-2", Map.of("state", "SUCCESS"));
        outbox.enqueueEvent(event, "job-2:SUCCESS");
        long before = auditEventRepository.count();

        dispatcher.tick();

        SideEffectOutboxEntity row = repository.findAll().get(0);
        assertEquals(SideEffectOutboxEntity.CONFIRMED, row.getStatus(), "投递成功后转 CONFIRMED");
        assertEquals(before + 1, auditEventRepository.count(),
                "事件要真的投给监听器（审计监听器写一行）");
        assertNotNull(row.getUpdatedAt());
    }

    @Test
    void repeatedPurgeCrashesExhaustTheSameRetryBudget() {
        var row = new SideEffectOutboxEntity();
        row.setId(UUID.randomUUID().toString());
        row.setIdempotencyKey("purge:" + row.getId());
        row.setType("TABLE_PURGE");
        row.setPayload("{}");
        row.setStatus(SideEffectOutboxEntity.SENDING);
        row.setAttempt(SideEffectOutboxDispatcher.MAX_ATTEMPTS);
        row.setNextRetryAt(0L);
        row.setUpdatedAt(1L);
        repository.save(row);
        dispatcher.tick();
        dispatcher.tick();
        var failed = repository.findById(row.getId()).orElseThrow();
        assertEquals(SideEffectOutboxEntity.FAILED, failed.getStatus());
        assertEquals(SideEffectOutboxDispatcher.MAX_ATTEMPTS, failed.getAttempt());
        assertEquals("Purge confirmation timed out", failed.getLastError());
    }

    /** 投递失败的副作用退避重排，重试封顶之后转 {@code FAILED}，不会无限刷。 */
    @Test
    void failedDeliveryBacksOffAndEventuallyGivesUp() {
        // 不认识的类型：投递必然失败（deliver 抛异常），用来验证退避与封顶
        SideEffectOutboxEntity row = new SideEffectOutboxEntity();
        row.setId(UUID.randomUUID().toString());
        row.setIdempotencyKey("unknown-type:1");
        row.setType("NOTIFY");
        row.setPayload("{}");
        row.setStatus(SideEffectOutboxEntity.NEW);
        row.setAttempt(0);
        long now = System.currentTimeMillis();
        row.setNextRetryAt(now - 1_000);
        row.setUpdatedAt(now);
        repository.save(row);

        // 每一次都把「下次可投递时刻」拨到过去，模拟退避到点
        for (int i = 1; i <= SideEffectOutboxDispatcher.MAX_ATTEMPTS; i++) {
            repository.findById(row.getId()).ifPresent(current -> {
                current.setStatus(SideEffectOutboxEntity.NEW);
                current.setNextRetryAt(0L);
                repository.save(current);
            });
            dispatcher.tick();
        }

        SideEffectOutboxEntity failed = repository.findById(row.getId()).orElseThrow();
        assertEquals(SideEffectOutboxEntity.FAILED, failed.getStatus(),
                "重试到上限之后必须停下（否则日志会被一条坏事件刷满）");
        assertNotNull(failed.getLastError(), "失败原因要留下来，否则只知道「没发出去」");
    }

    @Test
    void lostCommitResponseReadsTheReceiptWithoutRepeatingTheAction(@Autowired PlatformTransactionManager manager) {
        var calls = new AtomicInteger();
        var commits = new AtomicInteger();
        var unreliable = new PlatformTransactionManager() {
            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                return manager.getTransaction(definition);
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
                manager.commit(status);
                if (commits.incrementAndGet() == 1) throw new IllegalStateException("lost acknowledgement");
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
                manager.rollback(status);
            }
        };
        var guard = new io.github.melin.lakehouse.rest.service.TransactionalCommitGuard(repository, unreliable);
        Integer result = guard.execute("test", "payload", () -> "id", calls::incrementAndGet,
                Object::toString, Integer::valueOf);
        assertEquals(1, result);
        assertEquals(1, calls.get());
        assertEquals(2, commits.get());
        assertEquals(1, repository.count());
        assertTrue(outbox.due(Long.MAX_VALUE).isEmpty());
    }

    @Test
    void lostRollbackCannotClaimAnotherRequestsReceipt(@Autowired PlatformTransactionManager manager,
                                                        @Autowired BearerAuthInterceptor interceptor) {
        var request = new MockHttpServletRequest("POST", "/v1/catalog/transactions/commit");
        request.addHeader("Idempotency-Key", UUID.randomUUID().toString());
        var winner = new TransactionalCommitGuard(repository, manager);
        var racing = new PlatformTransactionManager() {
            private boolean first = true;

            @Override
            public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                return manager.getTransaction(definition);
            }

            @Override
            public void commit(org.springframework.transaction.TransactionStatus status) {
                if (first) {
                    first = false;
                    manager.rollback(status);
                    winner.execute("table", "second", () -> "id", () -> "winner", s -> s, s -> s);
                    throw new IllegalStateException("connection lost before commit");
                }
                manager.commit(status);
            }

            @Override
            public void rollback(org.springframework.transaction.TransactionStatus status) {
                manager.rollback(status);
            }
        };
        try {
            interceptor.preHandle(request, new MockHttpServletResponse(), this);
            var guard = new TransactionalCommitGuard(repository, racing);
            var conflict = assertThrows(ApiException.class, () -> guard.execute(
                    "table", "first", () -> "id", () -> "aborted", s -> s, s -> s));
            assertEquals(409, conflict.getStatus());
            String replay = winner.execute("table", "second", () -> "id", () -> "unexpected", s -> s, s -> s);
            assertEquals("winner", replay);
            assertEquals(1, repository.count());
        } finally {
            RequestContext.clear();
        }
    }
}
