package io.github.melin.lakehouse.rest.domain.repo;

import io.github.melin.lakehouse.rest.domain.entity.SideEffectOutboxEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * outbox 的抢占 / 投递 / 退避。
 *
 * <p>每条语句都是条件更新，返回受影响行数：`0` 表示「这条已经被别人拿去投了」，
 * 调用方直接跳过，不能退化成无条件写（那会让同一条副作用被投两次）。
 *
 * <p>与 {@code SchedulerLeaseRepository} 同一条约定：每条 {@code @Modifying} 自带
 * {@code @Transactional}，因为它们会被调度节拍（无外层事务）直接调用。
 */
public interface SideEffectOutboxRepository extends JpaRepository<SideEffectOutboxEntity, String> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.Optional<SideEffectOutboxEntity> findLockedByIdempotencyKey(String key);

    java.util.Optional<SideEffectOutboxEntity> findByIdempotencyKey(String key);

    /**
     * 到期待投递的一批。
     *
     * <p>按 {@code next_retry_at} 过滤而不是「扫全表再判断」：退避重排的行也在这个
     * 集合里（它们下一次被捞到是退避到期之后），因此 NEW 与「退避后的 NEW」共用一条查询。
     */
    List<SideEffectOutboxEntity> findTop50ByTypeAndStatusAndNextRetryAtLessThanEqualOrderByNextRetryAtAsc(
            String type, String status, long now);

    List<SideEffectOutboxEntity> findTop50ByStatusAndNextRetryAtLessThanEqualOrderByNextRetryAtAsc(
            String status, long now);

    /** MEMBER 必须先按当前修订筛选再分页，避免旧域积压堵住当前队列。 */
    @Query(value = """
            select o.* from lakehouse_side_effect_outbox o
            join lakehouse_realm_work w on w.task_id=o.id and w.kind='OUTBOX'
            where w.realm_scope=:scope and o.status='NEW' and o.next_retry_at<=:now
              and (:allTypes=1 or o.type='TABLE_PURGE')
            order by o.next_retry_at, o.id limit 50
            """, nativeQuery = true)
    List<SideEffectOutboxEntity> dueInRealm(@Param("scope") String scope, @Param("now") long now,
                                            @Param("allTypes") int allTypes);

    /** 幂等键是否已登记：写入方先查再写，避免唯一键冲突把业务事务标成 rollback-only。 */
    boolean existsByIdempotencyKey(String idempotencyKey);

    /**
     * 抢一条：{@code NEW → SENDING}，同时 {@code attempt + 1}。
     *
     * <p>同时核对读取时的次数和到期时间，防止旧消费者抢走已经回收或退避的同一行。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update SideEffectOutboxEntity o set o.status = 'SENDING', o.attempt = o.attempt + 1,"
            + " o.updatedAt = :now where o.id = :id and o.status = 'NEW'"
            + " and o.attempt = :previous and o.nextRetryAt <= :now")
    int claim(@Param("id") String id, @Param("previous") int previous, @Param("now") long now);

    /** 投递完成：{@code SENDING → SENT}（下游不要求确认）或直接 {@code CONFIRMED}。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update SideEffectOutboxEntity o set o.status = :status, o.updatedAt = :now, o.lastError = null"
            + " where o.id = :id and o.status = 'SENDING' and o.attempt = :attempt")
    int markDelivered(@Param("id") String id, @Param("attempt") int attempt, @Param("status") String status, @Param("now") long now);

    /**
     * 退避重排：{@code SENDING → NEW}，写下次可投递时刻与失败原因。
     *
     * <p><b>回到 NEW 而不是放宽条件里的 status 集合</b>：直接允许 {@code SENDING} 被抢，
     * 会让「正在被别的消费者投递」的行被重复抢到——那正是 SENDING 这一档要防的事。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update SideEffectOutboxEntity o set o.status = 'NEW', o.nextRetryAt = :next,"
            + " o.lastError = :error, o.updatedAt = :now where o.id = :id and o.status = 'SENDING' and o.attempt = :attempt")
    int reschedule(@Param("id") String id, @Param("attempt") int attempt, @Param("next") long next,
                   @Param("error") String error, @Param("now") long now);

    /**
     * 放弃：{@code SENDING → FAILED}，<b>保留失败原因</b>。
     *
     * <p>不复用 {@link #markDelivered} 是因为它会把 {@code last_error} 清空——
     * 「重试到上限」这个结论唯一有价值的上下文就是最后一次的错误，
     * 清掉之后运维只能看到一行 {@code FAILED}。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("update SideEffectOutboxEntity o set o.status = 'FAILED', o.lastError = :error,"
            + " o.updatedAt = :now where o.id = :id and o.status = 'SENDING' and o.attempt = :attempt")
    int markFailed(@Param("id") String id, @Param("attempt") int attempt, @Param("error") String error, @Param("now") long now);

    /**
     * 回收「投递中但超时」的行（消费者被 kill 在 {@code SENDING} 上）。
     *
     * <p>不回收的话这些行永远不会被再捞到：查询只看 {@code status = 'NEW'}。
     * 代价是「可能重复投一次」——所以下游必须幂等，这正是 outbox 与业务幂等
     * 必须同时存在的原因（设计稿 §5 I5）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
            update SideEffectOutboxEntity o set
              o.status = case when o.type = 'TABLE_PURGE' and o.attempt >= :limitAttempts then 'FAILED' else 'NEW' end,
              o.lastError = case when o.type = 'TABLE_PURGE' then 'Purge confirmation timed out' else o.lastError end,
              o.nextRetryAt = :now, o.updatedAt = :now
            where o.status = 'SENDING' and o.updatedAt < :staleBefore
            """)
    int releaseStuck(@Param("now") long now, @Param("staleBefore") long staleBefore,
                     @Param("limitAttempts") int limitAttempts);

    /** 清理已确认的旧行（由调度节拍按保留期调用，避免表无限增长）。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("delete from SideEffectOutboxEntity o where o.status = 'CONFIRMED' and o.updatedAt < :before")
    int deleteConfirmedBefore(@Param("before") long before);
}
