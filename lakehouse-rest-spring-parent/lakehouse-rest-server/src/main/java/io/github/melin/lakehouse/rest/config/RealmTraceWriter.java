package io.github.melin.lakehouse.rest.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 每个 MEMBER 独占一个写入器。空闲时直接写，繁忙时只合并正在等候的请求。
 * 不开后台线程，不引入定时窗口。调用方等到自己的记录写入完成或失败才返回。
 */
final class RealmTraceWriter {
    private static final int LIMIT = 32;
    private static final String INSERT = "insert into lakehouse_realm_trace(trace_id,instance_id,realm_id,"
            + "revision,occurred_at,actor,operation_name,http_status) values ";
    private final JdbcTemplate jdbc;
    // 允许另一条写入越过慢 SQL，同时限制竞争业务连接的审计批次。
    private final Semaphore writers;
    private final Object monitor = new Object();
    private List<Row> pending;

    private record Row(String instance, RealmTasks.Trace trace, CompletableFuture<Void> done) {}

    RealmTraceWriter(JdbcTemplate jdbc) {
        this(jdbc, 2);
    }

    RealmTraceWriter(JdbcTemplate jdbc, int concurrency) {
        this.jdbc = jdbc;
        writers = new Semaphore(concurrency, true);
    }

    void write(RealmContext realm, RealmTasks.Trace trace) {
        var row = new Row(realm.instanceId().toString(), trace, new CompletableFuture<>());
        // 事务内的记录必须沿用调用方连接和回滚边界，不能等候另一个事务释放连接。
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            insert(List.of(row));
            return;
        }
        List<Row> batch;
        boolean leader;
        synchronized (monitor) {
            leader = pending == null;
            if (leader) pending = new ArrayList<>();
            batch = pending;
            batch.add(row);
            if (batch.size() == LIMIT) pending = null;
        }
        if (leader) {
            writers.acquireUninterruptibly();
            try {
                synchronized (monitor) {
                    if (pending == batch) pending = null;
                }
                flush(batch);
            } catch (Error fatal) {
                batch.forEach(item -> item.done.completeExceptionally(fatal));
                throw fatal;
            } finally {
                writers.release();
            }
        }
        row.done.join();
    }

    private void flush(List<Row> batch) {
        try {
            insert(batch);
            batch.forEach(row -> row.done.complete(null));
        } catch (DataIntegrityViolationException invalid) {
            // 两种受支持数据库的单条 INSERT 均为原子语句。明确的约束错误可隔离到单行。
            if (batch.size() == 1) {
                batch.get(0).done.completeExceptionally(invalid);
            } else {
                for (Row row : batch) flush(List.of(row));
            }
        } catch (RuntimeException failure) {
            // 断连时提交状态可能未知，不重试，不误报成功。
            batch.forEach(row -> row.done.completeExceptionally(failure));
        }
    }

    private void insert(List<Row> batch) {
        Object[] values = new Object[batch.size() * 8];
        int i = 0;
        for (Row row : batch) {
            RealmTasks.Trace t = row.trace;
            values[i++] = t.traceId();
            values[i++] = row.instance;
            values[i++] = t.realmId();
            values[i++] = t.revision();
            values[i++] = t.occurredAt();
            values[i++] = t.actor();
            values[i++] = t.operation();
            values[i++] = t.status();
        }
        String sql = INSERT + String.join(",", Collections.nCopies(batch.size(), "(?,?,?,?,?,?,?,?)"));
        if (jdbc.update(sql, values) != batch.size()) {
            throw new IllegalStateException("Unexpected realm audit row count");
        }
    }
}
