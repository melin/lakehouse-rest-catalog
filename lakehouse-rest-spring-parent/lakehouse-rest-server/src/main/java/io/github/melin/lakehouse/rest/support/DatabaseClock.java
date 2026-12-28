// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.support;

import java.sql.Timestamp;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 数据库时间：租约比较两端的唯一来源（{@code docs/lease-fencing-idempotency-design.md} §5 I1）。
 *
 * <p><b>为什么不继续用 {@code clock.millis()}。</b>租约的正确性依赖「所有参与者对『现在几点』
 * 与『到期了没』的判断一致」，而 JVM 的时间会被 NTP {@code makestep}、VM 冷迁移、容器
 * {@code suspend}/{@code resume} 改变。漂移回拨时租约<b>永不过期</b>（僵尸持有者），
 * 步进时<b>提前过期</b>（双持有）——两种都不报错，只在高负载的某个晚上表现为
 * 「同一张表被合了两遍」。
 *
 * <p><b>为什么 {@code REQUIRES_NEW} 不能省。</b>PostgreSQL 的 {@code current_timestamp}
 * 是<b>事务开始时刻</b>：写在调用方的事务里，取到的就是这个事务开始的时间，
 * 事务跑得越久偏差越大，比 JVM 时钟还不可信（真实取值用 {@code clock_timestamp()}，
 * 见 {@link #statementFor}）。{@code REQUIRES_NEW} 让这条 {@code select} 落在自己的
 * 事务里，读到的是「刚刚」。
 *
 * <p><b>为什么 MySQL / PostgreSQL 各写一条表达式。</b>全仓 80 个时间列都是 epoch 毫秒
 * bigint（{@code AuditedEntity} 亦然），而 MySQL 的 {@code CURRENT_TIMESTAMP} 默认只到秒
 * ——统一取 {@code Timestamp} 会让 TTL 的精度悄悄退化成秒。两个生产方言因此各写一条
 * 能直接产出毫秒的表达式；其余（H2、未知）走 {@code Timestamp.getTime()}。
 *
 * <p>取不到数据库时间时<b>抛异常而不是回落 JVM 时间</b>：回落会让 I1 静默失效，
 * 而调用方（租约）把异常当成「本拍不跑」，这个降级方向是安全的。
 */
@Component
public class DatabaseClock {

    private static final Logger log = LoggerFactory.getLogger(DatabaseClock.class);

    /** MySQL / MariaDB：{@code UNIX_TIMESTAMP} 带 3 位小数，乘 1000 得到毫秒。 */
    private static final String MYSQL = "select cast(unix_timestamp(now(3)) * 1000 as signed)";

    /** PostgreSQL：{@code clock_timestamp()} 而不是 {@code now()}，后者是事务开始时刻。 */
    private static final String POSTGRES = "select cast(extract(epoch from clock_timestamp()) * 1000 as bigint)";

    private final JdbcTemplate jdbc;

    /** 已解析的取时语句；{@code null} 表示方言未知，走 {@link #FALLBACK}。 */
    private volatile String resolved;

    private volatile boolean resolvedOnce;

    public DatabaseClock(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    /**
     * 数据库当前时刻（epoch 毫秒）。
     *
     * @throws org.springframework.dao.DataAccessException 取不到时（调用方按「本拍不跑」处理）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public long nowMillis() {
        String statement = statement();
        if (statement == null) {
            return fallback();
        }
        Long millis = jdbc.queryForObject(statement, Long.class);
        if (millis == null) {
            throw new IllegalStateException("database returned no current timestamp");
        }
        return millis;
    }

    /**
     * 取不到时给一个「能继续但不能依赖」的值。
     *
     * <p>只用于启动阶段补租约行这类**不参与比较**的写入（新行的 {@code expires_at} 为空，
     * 谁都能抢）。租约的比较路径一律用 {@link #nowMillis()} 并在失败时放弃本拍。
     */
    public long nowMillisOrLocal() {
        try {
            return nowMillis();
        } catch (RuntimeException exception) {
            log.warn("cannot read database time, falling back to the JVM clock for a non-critical value: {}",
                    exception.getMessage());
            return System.currentTimeMillis();
        }
    }

    private long fallback() {
        Timestamp stamp = jdbc.queryForObject("select current_timestamp", Timestamp.class);
        if (stamp == null) {
            throw new IllegalStateException("database returned no current timestamp");
        }
        return stamp.getTime();
    }

    /** 方言 → 取时语句。产品名只需问一次连接，解析结果缓存。 */
    private String statement() {
        if (!resolvedOnce) {
            synchronized (this) {
                if (!resolvedOnce) {
                    resolved = statementFor(productName());
                    resolvedOnce = true;
                    log.info("database time source: {}", resolved == null ? "current_timestamp" : resolved);
                }
            }
        }
        return resolved;
    }

    static String statementFor(String product) {
        String name = product == null ? "" : product.toLowerCase();
        if (name.contains("mysql") || name.contains("mariadb")) {
            return MYSQL;
        }
        if (name.contains("postgres")) {
            return POSTGRES;
        }
        // H2 / 未知方言走 current_timestamp 的 Timestamp 分支：H2 的 timestamp 字面量是
        // **本地墙上时间**，用 datediff 减 1970-01-01 会带上时区偏移（实测东八区多 8 小时），
        // 而 JDBC 的 Timestamp.getTime() 自己处理偏移。测试要的是不依赖时区。
        return null;
    }

    private String productName() {
        try {
            return jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<String>) connection ->
                    connection.getMetaData().getDatabaseProductName());
        } catch (RuntimeException exception) {
            log.warn("cannot determine the database product, falling back to current_timestamp: {}",
                    exception.getMessage());
            return null;
        }
    }
}
