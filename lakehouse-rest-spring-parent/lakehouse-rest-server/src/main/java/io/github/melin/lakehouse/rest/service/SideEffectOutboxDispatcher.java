package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RealmTasks;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.SideEffectOutboxEntity;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.support.DatabaseClock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * outbox 投递节拍：把「已经落库的副作用意图」送出去。
 *
 * <p>三个状态迁移（设计稿 §7.5）：
 * <ul>
 *   <li>{@code NEW → SENDING}：条件更新抢占，抢到才投；两条并发只有一个改到 1 行。</li>
 *   <li>{@code SENDING → CONFIRMED}：进程内监听器调用成功即视为确认（它们要么写库、
 *       要么写日志，没有「发出去了但不知道结果」的中间态）。</li>
 *   <li>{@code SENDING → NEW}：失败退避重排，{@code attempt} 封顶之后转 {@code FAILED}。</li>
 * </ul>
 *
 * <p><b>为什么要独立租约通道。</b>投递是「至少一次」语义：两个副本同时投同一条，
 * 靠下游幂等能兜住，但会白白放大外部调用量，也会让 {@code attempt} 的语义失真。
 *
 * <p><b>为什么不与优化提交共用节拍。</b>两者的周期与代价都不同：投递一条事件是毫秒级，
 * 而提交一个批次是秒级到分钟级。合在一起会让「优化提交卡住」把事件也堵在那里，
 * 而事件往往是排障最需要的那条信息。
 */
@Component
@RequiredArgsConstructor
public class SideEffectOutboxDispatcher {
    private final RealmTasks realmTasks;

    private static final Logger log = LoggerFactory.getLogger(SideEffectOutboxDispatcher.class);

    /** 单条重试上限：超过就转 {@code FAILED}，等人看，而不是无限重试刷日志。 */
    public static final int MAX_ATTEMPTS = 8;

    /** 退避基数：{@code 5s, 10s, 20s, ...} 封顶 10 分钟。 */
    private static final long BACKOFF_BASE_MILLIS = 5_000L;

    private static final long BACKOFF_MAX_MILLIS = Duration.ofMinutes(10).toMillis();

    /**
     * 「投递中」超时窗口：超过它仍是 {@code SENDING} 就认为消费者死在半路。
     *
     * <p>窗口要比一次投递的实际耗时大一个量级（进程内监听器是毫秒级），
     * 否则会把「正在投」的行抢回来重复投——那正是 {@code SENDING} 要防的事。
     */
    private static final long STUCK_WINDOW_MILLIS = Duration.ofMinutes(5).toMillis();

    private final SideEffectOutboxRepository repository;
    private final SideEffectOutbox outbox;
    private final SchedulerLease lease;
    private final DatabaseClock dbClock;
    private final RestServerProperties properties;

    @Scheduled(fixedDelayString = "${lakehouse.rest.event.outbox-interval:PT10S}",
            initialDelayString = "${lakehouse.rest.event.outbox-interval:PT10S}")
    public void tick() {
        long now;
        try {
            now = dbClock.nowMillis();
        } catch (RuntimeException exception) {
            log.warn("cannot read database time, skip outbox delivery this round: {}",
                    exception.getMessage());
            return;
        }
        try (SchedulerLease.Lease scope = lease.acquire(SchedulerLease.CHANNEL_OUTBOX)) {
            if (!scope.held()) {
                log.debug("skip outbox delivery: another execution holds {}",
                        SchedulerLease.CHANNEL_OUTBOX);
                return;
            }
            releaseStuck(now);
            if (scope.lost()) return;
            deliverDue(scope, now);
            if (!scope.lost()) purgeConfirmed(now);
        }
    }

    private void deliverDue(SchedulerLease.Lease scope, long now) {
        boolean events = properties.getEvent().isOutboxEnabled();
        var due = RequestContext.managedRealm()
                .map(realm -> repository.dueInRealm(realm.namespace(), now, events ? 1 : 0))
                .orElseGet(() -> events ? outbox.due(now)
                        : repository.findTop50ByTypeAndStatusAndNextRetryAtLessThanEqualOrderByNextRetryAtAsc(
                                "TABLE_PURGE", SideEffectOutboxEntity.NEW, now));
        for (SideEffectOutboxEntity row : due) {
            if (scope.lost()) {
                log.warn("stop outbox delivery: lease {} was taken over", scope.channel());
                return;
            }
            if (!realmTasks.matches(RealmTasks.Kind.OUTBOX, row.getId())) continue;
            if (repository.claim(row.getId(), row.getAttempt(), now) != 1) {
                // 另一条消费者已经拿走了：跳过，不是错误
                continue;
            }
            try {
                // 领取可能阻塞到租约失效，交给新持有者按过期机制回收。
                if (scope != null && scope.lost()) return;
                outbox.deliverAndConfirm(row, row.getAttempt() + 1, now);
            } catch (RuntimeException exception) {
                reschedule(row, now, exception);
            }
        }
    }

    /**
     * 退避重排；重试耗尽转 {@code FAILED}。
     *
     * <p>为什么失败不抛出去：一条坏事件（例如类型被删）不该让整拍停摆，
     * 它自己转 {@code FAILED} 并在日志里留下原因，其余行照常投递。
     */
    private void reschedule(SideEffectOutboxEntity row, long now, RuntimeException cause) {
        int attempt = row.getAttempt() + 1;
        // FileIO 异常可能包含临时签名 URL。清理任务只记录异常类别，不落盘原始地址。
        String error = "TABLE_PURGE".equals(row.getType())
                ? "Purge failed: " + cause.getClass().getSimpleName() : truncate(cause.getMessage(), 1000);
        if (attempt >= MAX_ATTEMPTS) {
            repository.markFailed(row.getId(), attempt, error, now);
            log.error("side effect {} failed after {} attempts, giving up: {}",
                    row.getIdempotencyKey(), attempt, error);
            return;
        }
        long delay = Math.min(BACKOFF_MAX_MILLIS, BACKOFF_BASE_MILLIS << Math.min(attempt - 1, 10));
        repository.reschedule(row.getId(), attempt, now + delay, error, now);
        log.warn("side effect {} delivery failed (attempt {}), retry in {} ms: {}",
                row.getIdempotencyKey(), attempt, delay, error);
    }

    private void releaseStuck(long now) {
        int released = repository.releaseStuck(now, now - STUCK_WINDOW_MILLIS, MAX_ATTEMPTS);
        if (released > 0) {
            // 这些行可能已经被投递过（消费者在 markDelivered 前被 kill）：
            // 重投靠下游幂等，这也是 outbox 与业务幂等必须同时存在的原因
            log.warn("re-queued {} outbox row(s) stuck in SENDING", released);
        }
    }

    private void purgeConfirmed(long now) {
        long before = now - Duration.ofDays(properties.getEvent().getOutboxRetentionDays()).toMillis();
        int deleted = repository.deleteConfirmedBefore(before);
        if (deleted > 0) {
            log.debug("purged {} confirmed outbox row(s) older than {} days",
                    deleted, properties.getEvent().getOutboxRetentionDays());
        }
    }

    private static String truncate(String value, int limit) {
        if (value == null) {
            return null;
        }
        return value.length() <= limit ? value : value.substring(0, limit);
    }
}
