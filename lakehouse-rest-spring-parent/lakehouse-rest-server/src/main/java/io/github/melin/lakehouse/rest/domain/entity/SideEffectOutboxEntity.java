// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/**
 * 外部副作用 outbox：把「必须送达的副作用」与业务状态变更写在同一个事务里。
 *
 * <p>解决的是这样一个窗口（{@code docs/lease-fencing-idempotency-design.md} §8）：
 * 状态的条件更新提交了，但事件 / 通知没发出去，而这个缺口<b>没有任何一层能兜住</b>——
 * 租约只管「谁在跑」，fencing 只管「谁能写库」，幂等的前提是「意图先落库」。
 * 意图先落库，就是这张表。
 *
 * <p><b>为什么不能「反正监听器在进程内，同步发就行」。</b>同步发是在事务<b>提交前</b>
 * 触发的：提交失败时外部已经看到「成功」而库里什么都没有；反过来，提交成功后进程
 * 在发送前被 kill，外部永远收不到。两个方向都不报错，都只能靠「意图先落库」修掉。
 *
 * <p><b>唯一键用业务键，不是执行 id。</b>{@code jobId:状态} 这类键在重试时保持不变；
 * 用「执行实例 id」当幂等键的话，重试换了 id，两次都被当成新请求——这是幂等键
 * 最典型的选错方式。
 *
 * <p>{@code SENDING} 单独一档是这套东西的全部价值所在：「已发送但未确认」
 * （HTTP 200 但连接被切断、消息投递后确认丢失）必须能被识别，
 * 否则要么重复发、要么永远不发。
 */
@Entity
@Table(name = "lakehouse_side_effect_outbox",
        comment = "外部副作用 outbox（与状态变更同事务落库，异步投递）",
        uniqueConstraints = @UniqueConstraint(name = "uk_side_effect_outbox_key",
                columnNames = "idempotency_key"),
        indexes = @Index(name = "ix_side_effect_outbox_due", columnList = "status,next_retry_at"))
@Getter
@Setter
public class SideEffectOutboxEntity extends AuditedEntity {

    /** 待投递：可以（且只可以由一个消费者）抢。 */
    public static final String NEW = "NEW";
    /** 已抢到、正在投递。超过退避窗口仍是这个状态 = 「发了但没确认」。 */
    public static final String SENDING = "SENDING";
    /** 已交给下游，但未收到确认。 */
    public static final String SENT = "SENT";
    /** 下游确认（或进程内投递完成）。这个状态的行可以被清理。 */
    public static final String CONFIRMED = "CONFIRMED";
    /** 重试次数耗尽（需要人看）。 */
    public static final String FAILED = "FAILED";

    /** 事件类副作用：重放给 {@code CatalogEventPublisher}。 */
    public static final String TYPE_EVENT = "EVENT";

    @Id
    @Column(name = "id", length = 64, nullable = false, comment = "主键（UUID）")
    private String id;

    /** 业务键：重试时不变，撞键即「同一次副作用」，不会重复投递。 */
    @Column(name = "idempotency_key", length = 200, nullable = false,
            comment = "幂等键（业务键，如 jobId:state；重试时不变）")
    private String idempotencyKey;

    @Column(name = "type", length = 32, nullable = false, comment = "副作用类型（EVENT/NOTIFY/...）")
    private String type;

    /**
     * 投递内容（JSON）。
     *
     * <p>用 {@code text} 而不是 {@code varchar}：MySQL 的行内长度上限是 65535 字节，
     * 一条事件的属性 + 目标名很容易把一行撑过上限，而这类失败只在生产上才出现。
     */
    @Column(name = "payload", columnDefinition = "text", comment = "投递内容（JSON）")
    private String payload;

    @Column(name = "status", length = 16, nullable = false,
            comment = "投递状态（NEW/SENDING/SENT/CONFIRMED/FAILED）")
    private String status;

    /** 提交时携带的代数，供下游校验「是不是旧代」。 */
    @Column(name = "fence", comment = "提交时携带的 fence（供下游校验旧代）")
    private Long fence;

    @Column(name = "attempt", nullable = false, comment = "已投递次数")
    private int attempt;

    /** 下次可投递时刻（epoch 毫秒）：退避重排写它，抢的时候按它过滤。 */
    @Column(name = "next_retry_at", comment = "下次可投递时刻（epoch 毫秒）")
    private Long nextRetryAt;

    @Column(name = "last_error", length = 1000, comment = "最近一次投递失败原因（截断）")
    private String lastError;

    public boolean event() {
        return TYPE_EVENT.equals(type);
    }
}
