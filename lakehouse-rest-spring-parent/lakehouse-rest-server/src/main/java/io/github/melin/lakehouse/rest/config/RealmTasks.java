package io.github.melin.lakehouse.rest.config;

import io.github.melin.lakehouse.rest.service.RealmStorageBoundary;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.service.CatalogMetrics;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 专属库内的任务归属不可变。不能由回调、重试或恢复逻辑补认无归属的存量任务。 */
@Component
public class RealmTasks implements io.github.melin.lakehouse.rest.service.StorageRealmGuard {

    @Override
    public void requireActiveRealm() {
        checked();
    }

    public enum Kind { QUALITY, SCAN, OPTIMIZE, OUTBOX }

    private final RealmSettings settings;
    private final RealmDirectory directory;
    private final RealmContext local;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final RealmTraceWriter traces;
    private final ObjectProvider<CatalogMetrics> metrics;
    private final RestServerProperties properties;

    public RealmTasks(RealmSettings settings, RealmDirectory directory, RealmContext local, JdbcTemplate jdbc,
                      PlatformTransactionManager transactions, ObjectProvider<CatalogMetrics> metrics,
                      RestServerProperties properties) {
        this.settings = settings;
        this.directory = directory;
        this.local = local;
        this.jdbc = jdbc;
        this.traces = new RealmTraceWriter(jdbc);
        this.tx = new TransactionTemplate(transactions);
        this.metrics = metrics;
        this.properties = properties;
        if (local.managed()) {
            jdbc.queryForObject("select max_tasks from lakehouse_realm_quota q join lakehouse_member_guard g "
                    + "on q.store_id=g.store_id", Integer.class);
        }
    }

    public boolean standalone() {
        return settings.getMode() == RealmSettings.Mode.SINGLE;
    }

    private boolean control() {
        return settings.getMode() == RealmSettings.Mode.CONTROL;
    }

    public RealmContext active() {
        if (control()) throw denied();
        if (!local.managed()) return local;
        RealmContext current = directory.resolve(true);
        if (!current.instanceId().equals(local.instanceId()) || current.realmId() != local.realmId()) throw denied();
        return current;
    }

    public void bindWorker(RealmContext current) {
        if (current.managed()) {
            RequestContext.clear();
            RequestContext.bindRealm(current);
            RequestContext.setRequestId(UUID.randomUUID().toString());
        }
    }

    // 排队时捕获修订，工作线程启动时再查一次。过期任务不能自动切换到恢复后的新修订。
    public Runnable capture(Runnable task) {
        if (standalone()) return task;
        var expected = checked();
        return () -> {
            RequestContext.clear();
            try {
                if (!expected.equals(active())) return;
                bindWorker(expected);
                task.run();
            } finally {
                RequestContext.clear();
            }
        };
    }

    public void poll(Runnable task) {
        if (standalone()) {
            task.run();
            return;
        }
        if (control()) return;
        RequestContext.clear();
        try {
            try {
                bindWorker(active());
            } catch (ApiException denied) {
                if (denied.getStatus() == 403) return;
                throw denied;
            }
            task.run();
        } finally {
            RequestContext.clear();
        }
    }

    public String key(String value) {
        if (standalone()) return value;
        return io.github.melin.lakehouse.rest.support.Digests.sha256Hex(checked().namespace(), value);
    }

    public void checkAttempt(String id, Integer attempt) {
        if (standalone()) return;
        require(Kind.OPTIMIZE, id);
        // 已回收到 PENDING 但尚未递增代数的窗口也不能接受上一次的结果。
        if (attempt == null || attempt <= 0 || jdbc.query(
                "select id from lakehouse_optimization_job where id=? and claim_attempt=? "
                        + "and status_value <> 'PENDING' for update", (rs, row) -> rs.getString(1), id, attempt).isEmpty()) {
            throw ApiException.conflict("Missing or stale optimization attempt");
        }
    }

    private RealmContext checked() {
        RealmContext current = active();
        if (current.managed() && RequestContext.boundRealm().filter(current::equals).isEmpty()) throw denied();
        return current;
    }

    private static ApiException denied() {
        return ApiException.forbidden("Task realm unavailable");
    }

    public boolean matches(Kind kind, String id) {
        if (!checked().managed()) return true;
        return jdbc.queryForObject("select count(*) from lakehouse_realm_work where kind=? and task_id=? and realm_scope=?",
                Integer.class, kind.name(), id, RequestContext.realm().namespace()) == 1;
    }

    public void require(Kind kind, String id) {
        if (!matches(kind, id)) throw denied();
    }

    public void table(String id) {
        if (!checked().managed()) return;
        var path = jdbc.query("select path_value from lakehouse_table where id=?", (rs, row) -> rs.getString(1), id);
        if (path.size() != 1) throw denied();
        RealmStorageBoundary.requireOwned(properties.getCredential().getRealmRoots(), RequestContext.realm(), path.get(0));
    }

    // 入队与绑定同事务，扫描服务本身没有外围事务，不能在它的整个读表阶段持锁。
    public void create(Kind kind, String id, Runnable persist) {
        if (!checked().managed()) {
            persist.run();
            return;
        }
        tx.executeWithoutResult(status -> {
            if (kind != Kind.OUTBOX) {
                int limit = jdbc.queryForObject("select max_tasks from lakehouse_realm_quota q "
                        + "join lakehouse_member_guard g on q.store_id=g.store_id for update", Integer.class);
                // MySQL RR 可能已在鉴权时建立快照。锁定读才能看见上一位持锁者刚提交的任务。
                int count = pending("QUALITY", "lakehouse_quality_run", "result_json is null")
                        + pending("SCAN", "lakehouse_sensitivity_scan", "status_value in ('PENDING','SUBMITTING','RUNNING')")
                        + pending("OPTIMIZE", "lakehouse_optimization_job", "status_value in ('PENDING','SUBMITTING','RUNNING')");
                if (count >= limit) {
                    metric("quota_denied", kind.name());
                    throw new ApiException(429, null, null, "Realm task quota reached");
                }
            }
            jdbc.update("insert into lakehouse_realm_work(kind,task_id,realm_scope) values (?,?,?)",
                    kind.name(), id, checked().namespace());
            persist.run();
        });
    }

    private int pending(String kind, String table, String condition) {
        return jdbc.query("select w.task_id from lakehouse_realm_work w join " + table
                + " t on t.id=w.task_id where w.kind=? and w.realm_scope=? and t." + condition + " for update",
                (rs, i) -> 1, kind, RequestContext.realm().namespace()).size();
    }

    private void metric(String result, String operation) {
        metrics.ifAvailable(m -> m.realm(local.instanceId(), local.realmId(), operation, result));
    }

    public record Trace(String traceId, long realmId, long revision, long occurredAt, String actor,
                        String operation, int status) {}

    void record(RealmContext realm, String trace, String actor, String operation, int status) {
        metric(status < 400 ? "success" : "rejected", operation);
        if (!settings.isBatchAudit()) {
            jdbc.update("insert into lakehouse_realm_trace(trace_id,instance_id,realm_id,revision,occurred_at,actor,"
                    + "operation_name,http_status) values(?,?,?,?,?,?,?,?)", trace, realm.instanceId().toString(),
                    realm.realmId(), realm.realmRevision(), System.currentTimeMillis(), actor, operation, status);
            return;
        }
        traces.write(realm, new Trace(trace, realm.realmId(), realm.realmRevision(), System.currentTimeMillis(),
                actor, operation, status));
    }

    public List<Trace> timeline(UUID trace) {
        RealmContext realm = checked();
        if (!realm.managed()) throw denied();
        return jdbc.query("select * from lakehouse_realm_trace where instance_id=? and realm_id=?"
                        + (trace == null ? "" : " and trace_id=?") + " order by occurred_at desc, trace_id limit 100",
                (rs, i) -> new Trace(rs.getString("trace_id"), rs.getLong("realm_id"), rs.getLong("revision"),
                        rs.getLong("occurred_at"), rs.getString("actor"), rs.getString("operation_name"),
                        rs.getInt("http_status")),
                trace == null ? new Object[]{realm.instanceId().toString(), realm.realmId()}
                        : new Object[]{realm.instanceId().toString(), realm.realmId(), trace.toString()});
    }
}
