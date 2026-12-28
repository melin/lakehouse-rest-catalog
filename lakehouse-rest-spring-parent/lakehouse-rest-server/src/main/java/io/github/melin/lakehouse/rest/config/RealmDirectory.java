// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.config;

import com.zaxxer.hikari.HikariDataSource;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Digests;
import io.github.melin.lakehouse.rest.support.Json;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

/** 运维库只管理路由和状态。业务进程用只读账号查询，不按请求切换业务数据源。 */
public final class RealmDirectory implements AutoCloseable {
    public enum State { PROVISIONING, ACTIVE, PAUSED, ARCHIVED }

    public record Entry(UUID instanceId, long realmId, String realmKey, UUID storeId, State state, long revision, String gatewayHost) {
        RealmContext context() {
            return new RealmContext(instanceId, realmId, revision, realmKey);
        }
    }

    private final RealmSettings settings;
    private final RealmContext store;
    private final HikariDataSource reader;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    RealmDirectory(RealmSettings settings, RealmContext store, DataSource source, RestServerProperties properties) {
        this.settings = settings;
        this.store = store;
        if (settings.getMode() == RealmSettings.Mode.MEMBER) {
            requireKey(settings.getKey());
            String marker = new JdbcTemplate(source).queryForObject("select store_id from lakehouse_member_guard", String.class);
            if (!store.instanceId().toString().equals(marker)) {
                throw new IllegalStateException("Realm store identity mismatch");
            }
            requireHost(settings.getGatewayHost());
            requireSecret(settings.getGatewaySecret());
            if (!properties.getAuth().isEnabled() || !properties.getAuthorization().isEnabled()
                    || properties.getAuth().getConsole().getOidc().isEnabled()
                    || settings.getRegistryUrl() == null || settings.getRegistryUsername() == null
                    || settings.getRegistryPassword() == null) {
                throw new IllegalStateException("Member requires local authentication, authorization and a registry reader");
            }
            reader = new HikariDataSource();
            reader.setJdbcUrl(settings.getRegistryUrl());
            reader.setUsername(settings.getRegistryUsername());
            reader.setPassword(settings.getRegistryPassword());
            reader.setReadOnly(true);
            reader.setMaximumPoolSize(4);
            reader.setConnectionTimeout(3000);
            jdbc = new JdbcTemplate(reader);
            jdbc.setQueryTimeout(3);
        } else {
            reader = null;
            jdbc = new JdbcTemplate(source);
            if (settings.getMode() == RealmSettings.Mode.CONTROL) {
                requireSecret(settings.getOperatorToken());
                new ResourceDatabasePopulator(new ClassPathResource("realm-control.sql")).execute(source);
            }
        }
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    private static void requireSecret(String value) {
        if (value == null || value.isBlank() || value.length() < 32) {
            throw new IllegalStateException("Missing or short realm credential");
        }
    }

    private static void requireKey(String key) {
        if (key == null || !key.matches("[A-Z][A-Z0-9_]{0,62}") || RealmContext.DEFAULT_KEY.equals(key)) {
            throw ApiException.badRequest("Invalid realm key");
        }
    }

    // 登记时只接受规范化 DNS 主机名。请求端不拆分列表，也不尝试推导域名。
    private static void requireHost(String host) {
        if (host == null || host.length() > 253 || !host.matches(
                "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?[.])+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?")) {
            throw ApiException.badRequest("Invalid gateway host");
        }
    }

    private static final String ENTRIES = "select d.*, r.gateway_host from lakehouse_realm_directory d "
            + "join lakehouse_realm_route r on r.realm_id=d.realm_id ";

    private static Entry entry(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Entry(UUID.fromString(rs.getString("instance_id")), rs.getLong("realm_id"),
                rs.getString("realm_key"), UUID.fromString(rs.getString("store_id")),
                State.valueOf(rs.getString("state_value")), rs.getLong("realm_revision"), rs.getString("gateway_host"));
    }

    private Entry find(String key) {
        return jdbc.query(ENTRIES + "where d.realm_key = ?", RealmDirectory::entry, key).stream().findFirst().orElse(null);
    }

    public record Page(List<Entry> items, Long nextAfter) {}

    public Page list(long after, int limit, String query, State state) {
        if (settings.getMode() != RealmSettings.Mode.CONTROL) throw ApiException.forbidden("CONTROL only");
        if (after < 0 || limit < 1 || limit > 100 || query.length() > 253) {
            throw ApiException.badRequest("Invalid realm list parameters");
        }
        String term = query.strip().toLowerCase(Locale.ROOT);
        var params = new java.util.ArrayList<Object>();
        String sql = ENTRIES + "where d.realm_id > ?";
        params.add(after);
        if (state != null) {
            sql += " and d.state_value = ?";
            params.add(state.name());
        }
        if (!term.isEmpty()) {
            sql += " and (position(? in lower(d.realm_key)) > 0 or position(? in r.gateway_host) > 0)";
            params.add(term);
            params.add(term);
        }
        params.add(limit + 1);
        var rows = jdbc.query(sql + " order by d.realm_id limit ?", RealmDirectory::entry, params.toArray());
        return rows.size() > limit ? new Page(rows.subList(0, limit), rows.get(limit - 1).realmId())
                : new Page(rows, null);
    }

    RealmContext resolve(boolean requireActive) {
        if (reader == null) {
            return store;
        }
        Entry entry = find(settings.getKey());
        if (entry == null || !settings.getGatewayHost().equals(entry.gatewayHost())
                || !entry.storeId().equals(store.instanceId())
                || !entry.realmKey().equals(settings.getKey()) || requireActive && entry.state() != State.ACTIVE) {
            throw ApiException.forbidden("Realm unavailable");
        }
        return entry.context();
    }

    public Entry get(String key) {
        requireKey(key);
        var entry = find(key);
        if (entry == null) {
            throw new ApiException(404, null, null, "Realm not found");
        }
        return entry;
    }

    public Entry apply(String key, String request, UUID storeId, String host, State target, long expected) {
        requireKey(key);
        if (settings.getMode() != RealmSettings.Mode.CONTROL || request == null || request.isBlank()
                || request.length() > 200 || target == null) {
            throw ApiException.badRequest("Invalid realm operation");
        }
        if (target == State.PROVISIONING) {
            requireHost(host);
        }
        String digest = Digests.sha256Hex(Json.write(target == State.PROVISIONING
                ? List.of(key, String.valueOf(storeId), target, expected, host)
                : List.of(key, String.valueOf(storeId), target, expected)));
        String requestHash = Digests.sha256Hex(request);
        return transactions.execute(status -> {
            // 注册库唯一的 DEFAULT 行串行化低频运维写入，先取锁再查回执，兼容 MySQL RR。
            jdbc.queryForObject("select realm_id from lakehouse_realm where realm_id=1 for update", Long.class);
            var receipts = jdbc.query("select * from lakehouse_realm_operation where request_hash=?", (rs, row) -> {
                if (!digest.equals(rs.getString("payload_hash"))) {
                    throw ApiException.conflict("Idempotency key reused");
                }
                return Json.read(rs.getString("result_json"), Entry.class);
            }, requestHash);
            if (!receipts.isEmpty()) {
                return receipts.get(0);
            }
            if (target == State.PROVISIONING) {
                if (expected != 0 || storeId == null || store.instanceId().equals(storeId)) {
                    throw ApiException.badRequest("Dedicated store required");
                }
                if (jdbc.queryForObject("select count(*) from lakehouse_realm_directory where realm_key=? or store_id=?",
                        Long.class, key, storeId.toString()) != 0
                        || jdbc.queryForObject("select count(*) from lakehouse_realm_route where gateway_host=?",
                                Long.class, host) != 0) {
                    throw ApiException.conflict("Realm or store already registered");
                }
                long id = jdbc.queryForObject("select coalesce(max(realm_id),1)+1 from lakehouse_realm_directory", Long.class);
                jdbc.update("insert into lakehouse_realm_directory "
                        + "(realm_id,instance_id,realm_key,store_id,state_value,realm_revision) values(?,?,?,?,?,1)",
                        id, store.instanceId().toString(), key, storeId.toString(), target.name());
                jdbc.update("insert into lakehouse_realm_route (realm_id,gateway_host) values (?,?)", id, host);
            } else {
                Entry old = get(key);
                if (old.revision() != expected) {
                    throw new ApiException(412, null, null, "Stale realm revision");
                }
                boolean allowed = switch (old.state()) {
                    case PROVISIONING, PAUSED -> target == State.ACTIVE || target == State.ARCHIVED;
                    case ACTIVE -> target == State.PAUSED;
                    case ARCHIVED -> false;
                };
                if (!allowed || storeId != null) {
                    throw ApiException.conflict("Invalid realm transition");
                }
                jdbc.update("update lakehouse_realm_directory set state_value=?, realm_revision=realm_revision+1 "
                        + "where realm_key=?", target.name(), key);
            }
            Entry result = get(key);
            jdbc.update("insert into lakehouse_realm_operation "
                    + "(request_hash,payload_hash,realm_id,operation_name,operator_hash,recorded_at,result_json) "
                    + "values(?,?,?,?,?,?,?)", requestHash, digest, result.realmId(), target.name(),
                    Digests.sha256Hex(settings.getOperatorToken()), System.currentTimeMillis(), Json.write(result));
            return result;
        });
    }

    @Override
    public void close() {
        if (reader != null) {
            reader.close();
        }
    }
}
