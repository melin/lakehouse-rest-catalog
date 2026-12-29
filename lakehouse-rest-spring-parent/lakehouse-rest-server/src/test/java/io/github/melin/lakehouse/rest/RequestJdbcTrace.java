package io.github.melin.lakehouse.rest;

import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** 仅固定速率测试启用。只记录同步请求线程中的业务池调用，不记录 SQL、参数和凭据。 */
final class RequestJdbcTrace {
    private static final ThreadLocal<RequestJdbcTrace> CURRENT = new ThreadLocal<>();
    private static final Pattern TABLE = Pattern.compile("\\blakehouse_[a-z0-9_]+", Pattern.CASE_INSENSITIVE);
    private final List<Lease> leases = new ArrayList<>();
    private final long start = System.nanoTime();
    long service;

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {
        @Bean
        @ConfigurationProperties("spring.datasource.hikari")
        HikariDataSource dataSource(DataSourceProperties settings) {
            return settings.initializeDataSourceBuilder().type(MeasuredPool.class).build();
        }
    }

    public static class MeasuredPool extends HikariDataSource {
        @Override public Connection getConnection() throws SQLException {
            var trace = CURRENT.get();
            if (trace == null) return super.getConnection();
            long requested = System.nanoTime();
            return trace.borrow(super.getConnection(), requested);
        }
    }

    static RequestJdbcTrace begin(boolean collect) {
        var trace = new RequestJdbcTrace();
        if (collect) CURRENT.set(trace);
        return trace;
    }

    void finish() {
        service = System.nanoTime() - start;
        CURRENT.remove();
    }

    Connection borrow(Connection source, long requested) {
        var lease = new Lease(requested);
        leases.add(lease);
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> lease.call(source, method, args));
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException error) {
            throw error.getCause();
        }
    }

    private static String category(String sql) {
        var match = TABLE.matcher(sql);
        return match.find() ? match.group().toLowerCase(Locale.ROOT) : "other";
    }

    enum Control {
        AUTO_OFF, AUTO_ON, READ_ONLY, READ_WRITE, GET_ISOLATION, SET_ISOLATION, COMMIT, ROLLBACK, CLOSE;

        static Control operation(String method, Object[] args) {
            return switch (method) {
                case "setAutoCommit" -> Boolean.TRUE.equals(args[0]) ? AUTO_ON : AUTO_OFF;
                case "setReadOnly" -> Boolean.TRUE.equals(args[0]) ? READ_ONLY : READ_WRITE;
                case "getTransactionIsolation" -> GET_ISOLATION;
                case "setTransactionIsolation" -> SET_ISOLATION;
                case "commit" -> COMMIT;
                case "rollback" -> ROLLBACK;
                case "close" -> CLOSE;
                default -> null;
            };
        }
    }

    static final class Lease {
        final long[] elapsed = new long[Control.values().length];
        final int[] calls = new int[Control.values().length];
        final long requested;
        final long acquired = System.nanoTime();
        long released, txStart, tx, sql, control, longest;
        int statements, versionReads;
        long versionNanos;
        String slowest = "none";

        Lease(long requested) { this.requested = requested; }

        Object call(Connection source, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            long before = System.nanoTime();
            Object value;
            try {
                value = invoke(source, method, args);
            } finally {
                long end = System.nanoTime();
                Control op = Control.operation(name, args);
                if (op != null) {
                    control += end - before;
                    elapsed[op.ordinal()] += end - before;
                    calls[op.ordinal()]++;
                }
                if (name.equals("close") && released == 0) released = end;
                if (txStart != 0 && (name.equals("close") || name.equals("commit")
                        || (name.equals("rollback") && args == null)
                        || (name.equals("setAutoCommit") && Boolean.TRUE.equals(args[0])))) {
                    tx += end - txStart;
                    txStart = 0;
                }
            }
            if (name.equals("setAutoCommit") && Boolean.FALSE.equals(args[0]) && txStart == 0) {
                txStart = System.nanoTime();
            }
            if (!(value instanceof Statement stmt)) return value;
            String group = args != null && args[0] instanceof String text ? category(text) : "other";
            boolean versionQuery = "lakehouse_catalog".equals(group) && args[0] instanceof String sqlText
                    && sqlText.toLowerCase(Locale.ROOT).contains("credential_epoch")
                    && sqlText.toLowerCase(Locale.ROOT).contains("count(");
            Class<?> type = stmt instanceof CallableStatement ? CallableStatement.class
                    : stmt instanceof PreparedStatement ? PreparedStatement.class : Statement.class;
            return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, (proxy, op, params) -> {
                if (!op.getName().startsWith("execute")) return invoke(stmt, op, params);
                long begin = System.nanoTime();
                try {
                    return invoke(stmt, op, params);
                } finally {
                    long elapsed = System.nanoTime() - begin;
                    if (versionQuery) {
                        versionReads++;
                        versionNanos += elapsed;
                    }
                    statements++;
                    sql += elapsed;
                    if (elapsed > longest) {
                        longest = elapsed;
                        slowest = params != null && params[0] instanceof String text ? category(text) : group;
                    }
                }
            });
        }
    }

    record Row(RealmLoadClient.Sample sample, RequestJdbcTrace trace) {
        long waitNs() { return trace.leases.stream().mapToLong(l -> l.acquired - l.requested).sum(); }
        long held() { return trace.leases.stream().mapToLong(l -> l.released - l.acquired).sum(); }
        long tx() { return trace.leases.stream().mapToLong(l -> l.tx).sum(); }
        long sql() { return trace.leases.stream().mapToLong(l -> l.sql).sum(); }
        long control() { return trace.leases.stream().mapToLong(l -> l.control).sum(); }
    }

    static void report(String vendor, List<Row> rows) {
        rows.sort(Comparator.comparingLong((Row row) -> row.trace.service).reversed());
        if (rows.isEmpty() || rows.stream().anyMatch(row -> row.trace.leases.isEmpty()
                || row.trace.leases.stream().anyMatch(l -> l.released == 0))) {
            throw new AssertionError("取票请求缺少完整连接记录");
        }
        var tail = rows.subList(0, (rows.size() + 99) / 100);
        for (var group : List.of(rows, tail)) {
            System.out.printf("JDBC %s group=%s n=%d leases=%d empty=%d serverMs=%d waitMs=%d heldMs=%d txMs=%d sqlMs=%d controlMs=%d%n",
                    vendor, group == rows ? "reads" : "slowest1pct", group.size(),
                    group.stream().mapToInt(r -> r.trace.leases.size()).sum(),
                    group.stream().flatMap(r -> r.trace.leases.stream()).filter(l -> l.statements == 0).count(),
                    group.stream().mapToLong(r -> r.trace.service).sum() / 1000000,
                    group.stream().mapToLong(Row::waitNs).sum() / 1000000,
                    group.stream().mapToLong(Row::held).sum() / 1000000,
                    group.stream().mapToLong(Row::tx).sum() / 1000000,
                    group.stream().mapToLong(Row::sql).sum() / 1000000,
                    group.stream().mapToLong(Row::control).sum() / 1000000);
        }
        // 固定速率夹具使用带密钥的 S3 目录，每次成功取票都必须在本请求中复查版本。
        if (rows.stream().anyMatch(row -> row.trace.leases.stream().noneMatch(lease -> lease.versionReads > 0))) {
            throw new AssertionError("成功取票缺少目录版本复查");
        }
        // 只把专用于代次复查的借用计入复查排队，复用判权连接时不能重复计算。
        var checks = rows.stream().flatMap(row -> row.trace.leases.stream())
                .filter(lease -> lease.versionReads > 0).toList();
        var dedicated = checks.stream().filter(lease -> lease.statements == lease.versionReads).toList();
        System.out.printf("VERSION %s reads=%d dedicated=%d waitUs=%d sqlUs=%d%n", vendor,
                checks.stream().mapToInt(lease -> lease.versionReads).sum(), dedicated.size(),
                dedicated.stream().mapToLong(lease -> lease.acquired - lease.requested).sum() / 1000,
                checks.stream().mapToLong(lease -> lease.versionNanos).sum() / 1000);
        for (Control op : Control.values()) {
            var leases = rows.stream().flatMap(row -> row.trace.leases.stream());
            var totals = leases.mapToLong(l -> l.elapsed[op.ordinal()]).summaryStatistics();
            int calls = rows.stream().flatMap(row -> row.trace.leases.stream())
                    .mapToInt(l -> l.calls[op.ordinal()]).sum();
            System.out.printf("CONTROL %s op=%s calls=%d totalUs=%d maxLeaseUs=%d%n",
                    vendor, op, calls, totals.getSum() / 1000, totals.getMax() / 1000);
        }
        for (Row row : rows.subList(0, Math.min(5, rows.size()))) {
            var s = row.sample;
            String trace = java.util.UUID.fromString(s.trace()).toString();
            System.out.printf("REQUEST %s id=%s node=%d clientMs=%d httpMs=%d serverMs=%d waitMs=%d heldMs=%d txMs=%d sqlMs=%d controlMs=%d%n",
                    vendor, trace, s.node(), (s.schedule() + s.queue()) / 1000000, s.http() / 1000000,
                    row.trace.service / 1000000, row.waitNs() / 1000000, row.held() / 1000000,
                    row.tx() / 1000000, row.sql() / 1000000, row.control() / 1000000);
            for (var l : row.trace.leases) {
                System.out.printf("LEASE id=%s atUs=%d waitUs=%d heldUs=%d txUs=%d sqlUs=%d controlUs=%d calls=%d slowest=%s maxUs=%d%n",
                        trace, (l.requested - row.trace.start) / 1000, (l.acquired - l.requested) / 1000,
                        (l.released - l.acquired) / 1000, l.tx / 1000, l.sql / 1000, l.control / 1000,
                        l.statements, l.slowest, l.longest / 1000);
            }
        }
    }
}
