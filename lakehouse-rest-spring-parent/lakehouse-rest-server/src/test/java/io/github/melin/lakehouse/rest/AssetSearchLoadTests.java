package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.lance.LanceManifestFixture;
import io.github.melin.lakehouse.rest.lance.service.LanceCatalogSupport;
import io.github.melin.lakehouse.rest.service.AssetSearchExecution;
import io.github.melin.lakehouse.rest.service.AssetSearchService;
import io.github.melin.lakehouse.rest.service.AssetSearchService.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@SpringBootTest(properties = {"lakehouse.rest.authorization.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true",
        "spring.datasource.hikari.maximum-pool-size=12",
        "logging.level.org.apache.paimon.utils.HadoopUtils=ERROR"})
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "search.live", matches = "true")
class AssetSearchLoadTests {
    private static final String VENDOR = System.getenv("SEARCH_VENDOR");
    private static final boolean MYSQL = "mysql".equals(VENDOR);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry config) {
        int port = Integer.parseInt(System.getenv("SEARCH_PORT"));
        String url = "jdbc:" + (MYSQL ? "mysql" : "postgresql") + "://127.0.0.1:" + port + "/search_live";
        config.add("spring.flyway.locations", () -> "classpath:db/migration/" + (MYSQL ? "mysql" : "postgresql"));
        config.add("spring.datasource.url", () -> url + (MYSQL ? "?sslMode=DISABLED&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true" : "?reWriteBatchedInserts=true"));
        config.add("spring.datasource.driver-class-name", () -> MYSQL ? "com.mysql.cj.jdbc.Driver" : "org.postgresql.Driver");
        config.add("spring.jpa.properties.hibernate.session.events.auto", () -> SqlListener.class.getName());
        config.add("spring.datasource.username", () -> MYSQL ? "root" : "postgres");
        config.add("spring.datasource.password", () -> System.getenv("SEARCH_DB_PASS"));
    }

    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.zaxxer.hikari.HikariDataSource source;
    @Autowired PermissionAssignmentRepository grants;
    @Autowired AssetSearchService search;
    @TempDir Path root;
    private static final ThreadLocal<AtomicInteger> reads = ThreadLocal.withInitial(AtomicInteger::new);

    static final class Timing {
        long queue, sql, lance, total, fetchedSchemas;
    }

    private static final ThreadLocal<Timing> current = new ThreadLocal<>();

    public static class SqlListener implements org.hibernate.SessionEventListener {
        private long start;

        @Override public void jdbcExecuteStatementStart() { start = System.nanoTime(); }
        @Override public void jdbcExecuteStatementEnd() {
            var timing = current.get();
            if (timing != null) timing.sql += System.nanoTime() - start;
        }
    }

    static final java.util.concurrent.atomic.AtomicLong maxBatch = new java.util.concurrent.atomic.AtomicLong();
    static final AtomicInteger refills = new AtomicInteger();
    private static final AtomicInteger oversized = new AtomicInteger();

    private static Object measuredRepository(Object bean) {
        var proxy = new ProxyFactory(bean);
        proxy.addAdvice((MethodInterceptor) call -> {
            Object result = call.proceed();
            String method = call.getMethod().getName();
            if (method.equals("searchRows") || method.equals("searchNamedRows") || method.equals("searchByIds")) {
                if (method.equals("searchByIds")) refills.incrementAndGet();
                List<?> rows = (List<?>) result;
                if (current.get() != null && method.equals("searchByIds")) current.get().fetchedSchemas += rows.size();
                long bytes = 0;
                for (var item : rows) {
                    var row = (TableRepository.SearchRow) item;
                    if (row.schemaDoc() == null) continue;
                    if (current.get() == null) {
                        // 仅串行预检额外编码，避免计时阶段为统计再分配一份大字节数组。
                        assertEquals(row.schemaDoc().getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                                row.schemaBytes());
                    }
                    bytes += row.schemaBytes();
                }
                if (bytes > TableRepository.SEARCH_BATCH_BYTES) {
                    assertEquals(1, rows.size(), "超出字节预算必须单独读取");
                    oversized.incrementAndGet();
                } else {
                    maxBatch.accumulateAndGet(bytes, Math::max);
                }
            }
            return result;
        });
        return proxy.getProxy();
    }

    // 长时间压测不保留调用历史，只统计当前线程在本次搜索中读取了几份真实清单。
    @TestConfiguration(proxyBeanMethods = false)
    static class ManifestCounter {
        @Bean
        @org.springframework.context.annotation.Primary
        AssetSearchExecution timedExecution(org.springframework.transaction.PlatformTransactionManager manager,
                @org.springframework.beans.factory.annotation.Value("${spring.datasource.hikari.maximum-pool-size}") int size,
                @org.springframework.beans.factory.annotation.Value("${lakehouse.rest.search.max-concurrent:0}") int limit) {
            return new AssetSearchExecution(manager, size, limit) {
                @Override protected boolean acquirePermit() throws InterruptedException {
                    long start = System.nanoTime();
                    boolean held = super.acquirePermit();
                    if (current.get() != null) current.get().queue += System.nanoTime() - start;
                    return held;
                }
            };
        }

        @Bean
        static BeanPostProcessor countManifestReads() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof TableRepository) return measuredRepository(bean);
                    if (!(bean instanceof LanceCatalogSupport)) return bean;
                    var proxy = new ProxyFactory(bean);
                    proxy.setProxyTargetClass(true);
                    proxy.addAdvice((MethodInterceptor) call -> {
                        if (!call.getMethod().getName().equals("manifest") || current.get() == null) {
                            return call.proceed();
                        }
                        reads.get().incrementAndGet();
                        long start = System.nanoTime();
                        try {
                            return call.proceed();
                        } finally {
                            current.get().lance += System.nanoTime() - start;
                        }
                    });
                    return proxy.getProxy();
                }
            };
        }
    }

    @AfterEach void clear() { RequestContext.clear(); }

    @Test void largeCatalog() throws Exception {
        var names = new ArrayList<String>();
        for (String format : List.of("PAIMON", "ICEBERG", "LANCE")) {
            String id = "bench_" + format.toLowerCase(Locale.ROOT);
            var catalog = new CatalogEntity();
            catalog.setId(id);
            catalog.setPrefix(id);
            catalog.setCatalogFormat(format);
            catalog.setWarehouse(root.toUri().toString());
            catalog.setAllowedLocations(List.of(catalog.getWarehouse()));
            catalog.markCreated("root", 1);
            catalogs.save(catalog);
            var db = new DatabaseEntity();
            db.setId(id);
            db.setName("dw");
            db.setCatalogId(id);
            db.markCreated("root", 1);
            databases.save(db);
            var grant = new PermissionAssignmentEntity();
            grant.setId(id);
            grant.setCatalogId(id);
            grant.setResourceType("TABLE");
            grant.setDatabaseName("dw");
            grant.setObjectName("orders_0");
            grant.setAccess("SELECT");
            grant.setPrincipal("reader");
            grants.save(grant);
            boolean external = format.equals("LANCE");
            var rows = new ArrayList<Object[]>();
            for (int i = 0; i < (external ? 100 : 5000); i++) {
                String name = "orders_" + i;
                names.add(name + "/" + id);
                String path = null;
                if (external) {
                    Path dir = root.resolve(name);
                    Files.write(Files.createDirectories(dir.resolve("_versions")).resolve("1.manifest"),
                            LanceManifestFixture.manifest(1, null,
                                    List.of(new LanceManifestFixture.FieldSpec(2, "amount", 1, 0, "int64", false)), 0, 0));
                    path = dir.toUri().toString();
                }
                String schema = """
                        {"fields":[{"id":1,"name":"amount","type":"int"}],"comment":"销售"}
                        """;
                var key = UUID.nameUUIDFromBytes((id + i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                rows.add(new Object[]{key.toString(),id,id,name,format,path,external ? null : schema});
            }
            if (format.equals("PAIMON") && Boolean.parseBoolean(System.getenv("SEARCH_MIXED_WIDTH"))) {
                // 按搜索游标排列，让第一批全是窄表，随后连续的宽表落在扩容页内。
                rows.sort(Comparator.comparing(row -> (String) row[0]));
                String profile = System.getenv().getOrDefault("SEARCH_SCHEMA_PROFILE", "same");
                assertTrue(Set.of("same", "distinct", "ultra", "continuous").contains(profile));
                int width = profile.equals("ultra") || profile.equals("continuous") ? 4096 : 512;
                int count = profile.equals("ultra") ? 128 : 512;
                var fields = new StringJoiner(",", "{\"fields\":[", "");
                fields.add("{\"id\":1,\"name\":\"amount\",\"type\":\"int\"}");
                for (int field = 2; field < width; field++) {
                    fields.add("{\"id\":" + field + ",\"name\":\"field_" + field + "\",\"type\":\"int\"}");
                }
                String prefix = fields + ",{\"id\":" + width + ",\"name\":\"";
                for (int i = 0; i < count; i++) {
                    String last = profile.equals("same") ? "field_" + width : "marker_" + i + "_end";
                    rows.get(512 + i)[6] = prefix + last + "\",\"type\":\"int\"}],\"comment\":\"销售\"}";
                }
                System.out.printf("LOAD wide=%d fields=%d profile=%s chars=%d%n",
                        count, width, profile, rows.get(512)[6].toString().length());
            }
            // 分段插入，避免超宽表夹具本身触发驱动报文上限。
            for (int from = 0; from < rows.size(); from += 64) {
                jdbc.batchUpdate("""
                    insert into lakehouse_table (id,catalog_id,database_id,name,table_type,path_value,schema_doc,
                      managed_versioning,external_flag,schema_id,properties_json,owner)
                    values (?,?,?,?,?,?,?,false,false,0,'{}','root')
                    """, rows.subList(from, Math.min(from + 64, rows.size())));
            }
        }
        jdbc.execute(MYSQL ? "analyze table lakehouse_table" : "analyze lakehouse_table");
        System.out.println("LOAD version=" + jdbc.queryForObject("select version()", String.class));
        names.sort(Comparator.naturalOrder());
        if (Boolean.parseBoolean(System.getenv("SEARCH_MIXED_WIDTH"))
                && !"same".equals(System.getenv().getOrDefault("SEARCH_SCHEMA_PROFILE", "same"))) {
            // 独立从主键顺序确定目标，不允许把首张表的列定义误用于后续表。
            int count = "ultra".equals(System.getenv("SEARCH_SCHEMA_PROFILE")) ? 128 : 512;
            if ("continuous".equals(System.getenv("SEARCH_SCHEMA_PROFILE"))) {
                checkOversized();
            }
            for (int index : List.of(0, count - 1)) {
                String expected = jdbc.queryForObject("""
                        select name from lakehouse_table where catalog_id='bench_paimon'
                        order by id limit 1 offset ?
                        """, String.class, 512 + index);
                String last = "marker_" + index + "_end";
                RequestContext.setPrincipal("root");
                try {
                    var result = search.search(new Query(last, Kind.COLUMN, "bench_paimon", null, null, 0, 20));
                    assertEquals(1, result.total());
                    assertEquals(expected, result.hits().get(0).table());
                    assertEquals(last, result.hits().get(0).column());
                } finally {
                    RequestContext.clear();
                }
            }
        }
        var duration = System.getenv("SEARCH_SOAK_SECONDS");
        if (duration != null) {
            AssetSearchSoak.run(this, Integer.parseInt(duration));
            return;
        }
        var queries = List.of(
                new Case("front", "root", Kind.TABLE, 0, 10100, 0, names.subList(0, 20)),
                new Case("deep", "root", Kind.TABLE, 8000, 10100, 0, names.subList(8000, 8020)),
                new Case("limited", "reader", Kind.COLUMN, 0, 3, 1, names.subList(0, 3)),
                new Case("denied", "outsider", Kind.COLUMN, 0, 0, 0, List.of()),
                new Case("all", "root", null, 0, 10100, 100, names.stream()
                        .sorted(Comparator.comparing(s -> s.split("/")[1])).limit(20).toList()),
                new Case("tags", "root", Kind.TAG, 0, 0, 0, List.of()));
        for (var q : queries) execute(q);
        measure(queries, 1, 3);
        measure(queries, 24, 24);
        measure(queries, 48, 80);
        grants.deleteById("bench_lance");
        execute(new Case("revoke", "reader", Kind.COLUMN, 0, 2, 0,
                List.of("orders_0/bench_iceberg", "orders_0/bench_paimon")));
    }

    private void checkOversized() {
        String id = jdbc.queryForObject("""
                select id from lakehouse_table where catalog_id='bench_paimon' order by id limit 1 offset 512
                """, String.class);
        String original = jdbc.queryForObject("select schema_doc from lakehouse_table where id=?", String.class, id);
        String large = "{\"padding\":\"" + "界".repeat(700000) + "\"," + original.substring(1);
        int before = oversized.get();
        try {
            jdbc.update("update lakehouse_table set schema_doc=? where id=?", large, id);
            RequestContext.setPrincipal("root");
            assertEquals(1, search.search(new Query("marker_0_end", Kind.COLUMN,
                    "bench_paimon", null, null, 0, 20)).total());
            assertEquals(before + 1, oversized.get());
            System.out.println("LOAD oversizedBytes=" + large.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        } finally {
            RequestContext.clear();
            jdbc.update("update lakehouse_table set schema_doc=? where id=?", original, id);
        }
    }

    record Case(String label, String user, Kind kind, int offset, int total, int manifests,
                        List<String> expected) {}

    long execute(Case q) { return timed(q).total; }

    Timing timed(Case q) {
        var timing = new Timing();
        current.set(timing);
        RequestContext.setPrincipal(q.user);
        var query = new Query(q.kind == Kind.TABLE ? "orders" : "amount", q.kind, null, null, null, q.offset, 20);
        try {
            long start = System.nanoTime();
            var result = search.search(query);
            long duration = System.nanoTime() - start;
            assertEquals(q.total, result.total(), q.label);
            if (q.kind == Kind.TABLE) {
                assertTrue(timing.fetchedSchemas <= result.hits().size(), "表名命中只回查当前页");
            }
            assertEquals(q.expected, result.hits().stream().map(h -> h.table() + "/" + h.catalog()).toList(), q.label);
            assertEquals(q.manifests, reads.get().get(), q.label);
            timing.total = duration;
            assertTrue(timing.queue > 0 && timing.sql > 0, "未采集到搜索排队或 SQL 耗时");
            assertEquals(q.manifests > 0, timing.lance > 0);
            return timing;
        } finally {
            current.remove();
            reads.remove();
            RequestContext.clear();
        }
    }

    // 仅统计物理表投影 SELECT。MySQL 的扫描行数与 PostgreSQL 的共享块访问不能横向比较。
    long[] counters() {
        return jdbc.queryForObject(MYSQL ? """
                select coalesce(sum(count_star),0), coalesce(sum(sum_timer_wait)/1e9,0),
                       coalesce(sum(sum_rows_sent),0), coalesce(sum(sum_rows_examined),0)
                from performance_schema.events_statements_summary_by_digest
                where schema_name='search_live' and digest_text like 'SELECT %'
                  and digest_text like '%lakehouse_table%' and digest_text not like '%events_statements%'
                """ : """
                select coalesce(sum(calls),0), coalesce(sum(total_exec_time),0), coalesce(sum(rows),0),
                       coalesce(sum(shared_blks_hit+shared_blks_read),0)
                from pg_stat_statements where dbid=(select oid from pg_database where datname=current_database())
                  and query ilike 'select %' and query ilike '%lakehouse_table %' and query not like '%pg_stat_statements%'
                """, (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)});
    }

    private void measure(List<Case> queries, int clients, int rounds) throws Exception {
        // 每轮固定六种请求，延迟包含事务前排队。只对结果、清单和采集完整性做断言。
        var pool = Executors.newFixedThreadPool(clients);
        var sampler = Executors.newSingleThreadScheduledExecutor();
        var active = new AtomicInteger();
        var waiting = new AtomicInteger();
        var gate = new CountDownLatch(1);
        var times = new long[queries.size()][rounds];
        var pending = new ArrayList<Future<?>>();
        try {
            for (int i = 0; i < rounds * queries.size(); i++) {
                int slot = i % queries.size(), iteration = i / queries.size();
                pending.add(pool.submit(() -> {
                    gate.await();
                    times[slot][iteration] = execute(queries.get(slot));
                    return null;
                }));
            }
            var before = counters();
            var metrics = source.getHikariPoolMXBean();
            sampler.scheduleAtFixedRate(() -> {
                active.accumulateAndGet(metrics.getActiveConnections(), Math::max);
                waiting.accumulateAndGet(metrics.getThreadsAwaitingConnection(), Math::max);
            }, 0, 10, TimeUnit.MILLISECONDS);
            long start = System.nanoTime();
            gate.countDown();
            for (var task : pending) task.get(5, TimeUnit.MINUTES);
            double seconds = (System.nanoTime() - start) / 1e9;
            var after = counters();
            for (int i = 0; i < after.length; i++) after[i] -= before[i];
            assertTrue(after[0] > 0 && after[2] >= 3L * rounds * 10100, Arrays.toString(after));
            var ordered = Arrays.stream(times).flatMapToLong(Arrays::stream).sorted().toArray();
            System.out.printf(Locale.ROOT, "LOAD %s clients=%d n=%d qps=%.2f calls=%d dbMs=%d rows=%d work=%d active=%d waiting=%d p95=%.1f p99=%.1f%n",
                    VENDOR, clients, pending.size(), pending.size() / seconds, after[0], after[1], after[2], after[3], active.get(), waiting.get(),
                    ordered[(int) Math.ceil(.95 * ordered.length) - 1] / 1e6,
                    ordered[(int) Math.ceil(.99 * ordered.length) - 1] / 1e6);
            for (int i = 0; i < times.length; i++) {
                var t = times[i];
                Arrays.sort(t);
                System.out.printf(Locale.ROOT, "LOAD %s %d %s p50=%.1f p95=%.1f%n", VENDOR, clients,
                        queries.get(i).label, t[(rounds - 1) / 2] / 1e6, t[(int) Math.ceil(.95 * rounds) - 1] / 1e6);
            }
        } finally {
            sampler.shutdownNow();
            pool.shutdownNow();
            pool.awaitTermination(30, TimeUnit.SECONDS);
        }
    }
}
