package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RealmTasks;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.SideEffectOutboxEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.event.CatalogEvent;
import io.github.melin.lakehouse.rest.event.CatalogEventPublisher;
import io.github.melin.lakehouse.rest.event.CatalogEventType;
import io.github.melin.lakehouse.rest.support.DatabaseClock;
import io.github.melin.lakehouse.rest.support.Json;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * outbox 的写入与投递：外部副作用的「至多一次 + 不丢失」都收口在这里。
 *
 * <p>用法只有两步（设计稿 §8 第 5、6 步）：
 * <ol>
 *   <li>{@link #enqueueEvent} 与业务状态变更<b>同一个事务</b>：状态提交了，意图就落库了；
 *       状态回滚了，意图也跟着消失——不存在「状态是终态、副作用没发」这个窗口。
 *   <li>{@link SideEffectOutboxDispatcher} 异步投递：{@code NEW → SENDING → CONFIRMED}，
 *       失败按指数退避重排，{@code SENDING} 超时由 {@code releaseStuck} 捞回来。
 * </ol>
 *
 * <p><b>这里不发任何外部请求。</b>写入方在事务里，发 HTTP 会把事务时长交给网络；
 * 投递是另一个节拍的事。
 */
@Component
@RequiredArgsConstructor
public class SideEffectOutbox implements PurgeQueue {
    private final StorageLocations locations;
    private final StorageFileAccess files;
    private final CatalogRepository catalogs;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueuePurge(Task task) {
        enqueue(realmTasks.key("purge:" + task.tableId()), "TABLE_PURGE", Json.write(task),
                RequestContext.auditPrincipal());
    }

    private final RealmTasks realmTasks;

    private static final Logger log = LoggerFactory.getLogger(SideEffectOutbox.class);

    /** 一条行的 payload 上限；超了就截断并记日志（正常事件远小于它）。 */
    private static final int PAYLOAD_LIMIT = 60000;

    private final SideEffectOutboxRepository repository;
    private final CatalogEventPublisher events;
    private final QualityWebhook webhook;
    private final TableRepository tables;
    /**
     * 时间源：投递节拍按 {@code next_retry_at <= DB now} 捞行，因此这两列必须写 DB 时间。
     * 用 JVM 时钟的话，一台钟慢的实例写下的行会被所有实例「还没到点」地跳过。
     */
    private final DatabaseClock dbClock;

    /**
     * 登记一条事件副作用（在调用方的事务里）。
     *
     * <p>幂等键用业务键（{@code jobId:状态}），因此「同一个批次同一终态」重复登记只会有一行。
     * 先查再写而不是「靠唯一键冲突」：唯一键冲突会把当前事务标成 rollback-only，
     * 连带把业务状态一起回滚——那是本末倒置。
     *
     * @param event          要投递的事件（字段在这里定死，重放时不变）
     * @param idempotencyKey 业务键，重试时保持不变
     */
    @Transactional
    public void enqueueEvent(CatalogEvent event, String idempotencyKey) {
        String key = truncate(realmTasks.key(idempotencyKey), 200);
        if (repository.existsByIdempotencyKey(key)) {
            log.debug("side effect {} already queued, skip", key);
            return;
        }
        enqueue(key, SideEffectOutboxEntity.TYPE_EVENT, serialize(event), event.principal());
    }

    /** 在结果事务中按表串行登记。使用当前读，避免重复读隔离下看到旧快照。 */
    @Transactional
    public void enqueueAlert(QualityWebhook.Alert alert) {
        tables.findLockedById(alert.tableId());
        String key = realmTasks.key(alert.key());
        if (repository.findLockedByIdempotencyKey(key).isEmpty()) {
            enqueue(key, QualityWebhook.TYPE, Json.write(alert), "quality");
        }
    }

    private void enqueue(String key, String type, String payload, String owner) {
        SideEffectOutboxEntity row = new SideEffectOutboxEntity();
        row.setId(UUID.randomUUID().toString());
        row.setIdempotencyKey(key);
        row.setType(type);
        row.setPayload(payload);
        row.setStatus(SideEffectOutboxEntity.NEW);
        row.setAttempt(0);
        // 取不到库时间时回落 JVM 时钟：这一行最坏是「晚一点被投递」，
        // 比让一次已经完成的业务变更因为取时失败而回滚要好
        long now = dbClock.nowMillisOrLocal();
        // 立刻可投递：查询按 next_retry_at <= now 过滤，留空会让这一行永远捞不到
        row.setNextRetryAt(now);
        row.setFence(null);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setOwner(owner);
        realmTasks.create(RealmTasks.Kind.OUTBOX, row.getId(), () -> repository.save(row));
        log.debug("queued side effect {} for {}", key, type);
    }

    /** 把 payload 还原成事件；类型不认识时抛异常（让这条行走向失败而不是静默丢弃）。 */
    public CatalogEvent toEvent(SideEffectOutboxEntity row) {
        EventPayload payload;
        try {
            payload = Json.read(row.getPayload(), EventPayload.class);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("cannot parse outbox payload " + row.getId(), exception);
        }
        CatalogEventType type = CatalogEventType.byWire(payload.type())
                .orElseThrow(() -> new IllegalStateException("unknown event type " + payload.type()));
        Map<String, Object> attributes = payload.attributes() == null
                ? Map.of() : new LinkedHashMap<>(payload.attributes());
        return new CatalogEvent(payload.eventId(), type, payload.catalog(), payload.principal(),
                payload.requestId(), payload.occurredAt(), payload.targetType(), payload.target(),
                attributes);
    }

    /**
     * 按领取批次锁定本行，确认状态和数据库审计一起提交。投递中退出时两者一起回滚，
     * 行仍为 SENDING。外部监听器仍须以稳定的 eventId 去重。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deliverAndConfirm(SideEffectOutboxEntity row, int attempt, long now) {
        realmTasks.require(RealmTasks.Kind.OUTBOX, row.getId());
        if (repository.markDelivered(row.getId(), attempt, SideEffectOutboxEntity.CONFIRMED, now) != 1) {
            return;
        }
        if ("TABLE_PURGE".equals(row.getType())) {
            Task task = Json.read(row.getPayload(), Task.class);
            var catalog = catalogs.findById(task.catalogId()).orElseThrow();
            if (tables.existsById(task.tableId())
                    || !task.equals(locations.purgeTask(catalog, task.tableId(), task.path()))) {
                throw new IllegalStateException("Purge ownership changed");
            }
            files.deleteDirectory(task.catalogId(), task.path());
            return;
        }
        if (QualityWebhook.TYPE.equals(row.getType())) {
            webhook.send(row.getIdempotencyKey(), row.getPayload());
            return;
        }
        if (!row.event()) {
            throw new IllegalStateException("unsupported side effect type " + row.getType());
        }
        events.publish(toEvent(row));
    }

    private String serialize(CatalogEvent event) {
        EventPayload payload = new EventPayload(event.eventId(), event.type().wire(), event.catalog(),
                event.principal(), event.requestId(), event.occurredAt(), event.targetType(),
                event.target(), event.attributes());
        try {
            String json = Json.write(payload);
            if (json.length() > PAYLOAD_LIMIT) {
                log.warn("event {} payload is {} chars, truncated to {}", event.eventId(),
                        json.length(), PAYLOAD_LIMIT);
                return json.substring(0, PAYLOAD_LIMIT);
            }
            return json;
        } catch (RuntimeException exception) {
            // 序列化失败不该让业务回滚：把事件降级成「只有主干字段」的一条记录
            log.error("cannot serialize event {}, falling back to a minimal payload: {}",
                    event.eventId(), exception.getMessage());
            return "{\"eventId\":\"" + event.eventId() + "\",\"type\":\"" + event.type().wire() + "\""
                    + ",\"catalog\":\"" + event.catalog() + "\",\"targetType\":\"" + event.targetType()
                    + "\",\"target\":\"" + event.target() + "\",\"occurredAt\":" + event.occurredAt()
                    + ",\"attributes\":{}}";
        }
    }

    private static String truncate(String value, int limit) {
        if (value == null) {
            return "";
        }
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    /** 需要投递的事件的最小序列化形态；字段名与 {@link CatalogEvent} 一致，便于人读。 */
    public record EventPayload(String eventId, String type, String catalog, String principal,
                               String requestId, long occurredAt, String targetType, String target,
                               Map<String, Object> attributes) {
    }

    /** 供 dispatcher 判空用（避免在 dispatcher 里再注入一个仓储）。 */
    public List<SideEffectOutboxEntity> due(long now) {
        return repository.findTop50ByStatusAndNextRetryAtLessThanEqualOrderByNextRetryAtAsc(
                SideEffectOutboxEntity.NEW, now);
    }
}
