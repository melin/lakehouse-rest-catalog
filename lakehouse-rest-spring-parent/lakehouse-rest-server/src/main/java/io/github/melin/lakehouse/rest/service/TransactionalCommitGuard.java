package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.SideEffectOutboxEntity;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.Digests;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 与业务 CAS 同事务写确认凭据。只记录摘要与小型结果，不复制元数据、请求体或存储凭据。 */
@Service
public class TransactionalCommitGuard implements CommitGuard {
    private final SideEffectOutboxRepository receipts;
    private final TransactionTemplate tx;

    public TransactionalCommitGuard(SideEffectOutboxRepository receipts, PlatformTransactionManager manager) {
        this.receipts = receipts;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    record Receipt(String fingerprint, String identity, String result) {}

    @Override
    public <T> T execute(Object target, Object body, Supplier<String> identity, Supplier<T> action,
                         Function<T, String> encode, Function<String, T> replay) {
        String explicit = RequestContext.idempotencyKey();
        String key = "commit:" + hash(RequestContext.boundRealm().orElse(null), RequestContext.principal(),
                target, explicit == null ? UUID.randomUUID() : explicit);
        String fingerprint = explicit == null ? "" : hash(body);
        var state = new Attempt<T>();
        try {
            return tx.execute(status -> {
                if (explicit != null) {
                    var prior = receipts.findByIdempotencyKey(key);
                    if (prior.isPresent()) return restore(prior.get(), fingerprint, identity, replay);
                }
                SideEffectOutboxEntity row = new SideEffectOutboxEntity();
                row.setId(state.receiptId);
                row.setIdempotencyKey(key);
                row.setType("COMMIT_RECEIPT");
                row.setPayload("{}");
                row.setStatus(SideEffectOutboxEntity.CONFIRMED);
                row.markCreated(RequestContext.auditPrincipal(), RequestContext.now());
                state.reserving = true;
                var reserved = explicit == null ? row : receipts.saveAndFlush(row);
                state.reserving = false;
                T result = action.get();
                // 批量 JPQL 更新可能 clear persistence context，需要显式保存。
                if (explicit != null) {
                    reserved.setPayload(Json.write(new Receipt(fingerprint, hash(identity.get()), encode.apply(result))));
                }
                receipts.saveAndFlush(reserved);
                state.completed = true;
                state.result = result;
                return result;
            });
        } catch (RuntimeException failure) {
            if (!state.completed && !state.reserving) throw failure;
            // 原事务已经结束。丢失 COMMIT 响应时只读回执，不能重做文件写入。
            try {
                var row = tx.execute(status -> receipts.findByIdempotencyKey(key));
                if (row != null && row.isPresent()) {
                    // 事务回滚释放唯一键后，另一个请求可能先于回读占用同一个键。
                    // 只有本次写入的回执才能证明内存里的结果已提交。
                    if (state.completed && state.receiptId.equals(row.get().getId())) return state.result;
                    return tx.execute(status -> restore(row.get(), fingerprint, identity, replay));
                }
            } catch (ApiException conflict) {
                throw conflict;
            } catch (RuntimeException unavailable) {
                failure.addSuppressed(unavailable);
            }
            if (!state.completed) throw failure;
            throw new ApiException(503, null, null, "Commit outcome unknown. Retry with the same Idempotency-Key",
                    "CommitStateUnknownException");
        }
    }

    private static final class Attempt<T> {
        final String receiptId = UUID.randomUUID().toString();
        boolean reserving;
        boolean completed;
        T result;
    }

    private static <T> T restore(SideEffectOutboxEntity row, String fingerprint,
                                 Supplier<String> identity, Function<String, T> replay) {
        var prior = Json.read(row.getPayload(), Receipt.class);
        if (!prior.fingerprint().equals(fingerprint) || !prior.identity().equals(hash(identity.get()))) {
            throw ApiException.conflict("Idempotency-Key already used for a different commit or resource");
        }
        return replay.apply(prior.result());
    }

    private static String hash(Object... values) {
        return Digests.sha256Hex(Json.write(values));
    }
}
