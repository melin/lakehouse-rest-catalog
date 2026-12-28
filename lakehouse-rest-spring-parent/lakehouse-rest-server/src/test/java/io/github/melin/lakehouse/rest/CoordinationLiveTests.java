// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogExecutionClusterEntity;
import io.github.melin.lakehouse.rest.domain.repo.CatalogExecutionClusterRepository;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.OptimizationJobItemRepository;
import io.github.melin.lakehouse.rest.domain.repo.OptimizationJobRepository;
import io.github.melin.lakehouse.rest.domain.repo.PartitionRepository;
import io.github.melin.lakehouse.rest.domain.repo.SchedulerLeaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.SideEffectOutboxRepository;
import io.github.melin.lakehouse.rest.dto.CommonDtos;
import io.github.melin.lakehouse.rest.dto.OptimizationDtos;
import io.github.melin.lakehouse.rest.dto.TypeDtos;
import io.github.melin.lakehouse.rest.event.CatalogEvent;
import io.github.melin.lakehouse.rest.event.CatalogEventListener;
import io.github.melin.lakehouse.rest.event.CatalogEventPublisher;
import io.github.melin.lakehouse.rest.event.CatalogEventType;
import io.github.melin.lakehouse.rest.paimon.dto.DatabaseDtos;
import io.github.melin.lakehouse.rest.paimon.dto.TableDtos;
import io.github.melin.lakehouse.rest.paimon.service.DatabaseService;
import io.github.melin.lakehouse.rest.paimon.service.TableService;
import io.github.melin.lakehouse.rest.service.CatalogService;
import io.github.melin.lakehouse.rest.service.OptimizationDispatcher;
import io.github.melin.lakehouse.rest.service.SchedulerLease;
import io.github.melin.lakehouse.rest.service.SideEffectOutbox;
import io.github.melin.lakehouse.rest.service.SideEffectOutboxDispatcher;
import io.github.melin.lakehouse.rest.service.TableOptimizationService;
import io.github.melin.lakehouse.rest.service.submit.OptimizationJobSubmitter;
import io.github.melin.lakehouse.rest.support.DatabaseClock;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

/** 仅由 scripts/test-coordination.sh 用新建的本地临时库运行。 */
@EnabledIfSystemProperty(named = "frs.coordination", matches = "true")
class CoordinationLiveTests {
    record Store(String vendor, String base, String user, String password) {
        String url(String db) {
            if (base.startsWith("jdbc:h2:")) {
                return base + db + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
            }
            return base + db + (vendor.equals("mysql") ? "?allowPublicKeyRetrieval=true&sslMode=DISABLED" : "");
        }

        Flyway migration(String db, int target) {
            return Flyway.configure().dataSource(url(db), user, password)
                    .locations("classpath:db/migration/" + vendor).target(Integer.toString(target)).load();
        }

        Connection connect(String db) throws SQLException {
            return DriverManager.getConnection(url(db), user, password);
        }

        @Override
        public String toString() {
            return base;
        }
    }

    static Store store(String vendor) {
        boolean mysql = vendor.equals("mysql");
        int port = Integer.parseInt(System.getenv(mysql ? "FRS_MYSQL_PORT" : "FRS_POSTGRES_PORT"));
        return new Store(vendor, "jdbc:" + vendor + "://127.0.0.1:" + port + "/",
                mysql ? "root" : "postgres", System.getenv(mysql ? "MYSQL_ROOT_PASSWORD" : "POSTGRES_PASSWORD"));
    }

    @Test
    void h2() throws Exception {
        upgrade(new Store("mysql", "jdbc:h2:mem:", "sa", ""));
    }

    @Test
    void mysql() throws Exception {
        accept(store("mysql"));
    }

    @Test
    void postgres() throws Exception {
        accept(store("postgresql"));
    }

    @TempDir Path dir;

    private void accept(Store store) throws Exception {
        upgrade(store);
        blockedMigration(store, 14);
        replicas(store, dir);
    }

    private static final String LEGACY = "insert into lakehouse_catalog "
            + "(id,prefix_value,entity_version,storage_config_json) values ('legacy','legacy',7,'{\"storageType\":\"FILE\",\"allowedLocations\":[]}')";
    private static final String PART = "insert into lakehouse_partition "
            + "(id,table_id,done_flag,spec_hash,spec_key) values ('%s','table-a',false,'%s','p=1')";

    private void upgrade(Store store) throws Exception {
        var fresh = store.migration("frs_fresh", 14).migrate();
        assertEquals(14, fresh.migrationsExecuted);
        assertEquals(0, store.migration("frs_fresh", 14).migrate().migrationsExecuted);
        String db = "frs_upgrade";
        assertEquals(13, store.migration(db, 13).migrate().migrationsExecuted);
        String hash = io.github.melin.lakehouse.rest.support.Digests.sha256Hex("p=1");
        try (var conn = store.connect(db); var sql = conn.createStatement()) {
            sql.executeUpdate(LEGACY);
            sql.executeUpdate(PART.formatted("stable", hash));
        }
        long start = System.nanoTime();
        var upgraded = store.migration(db, 14).migrate();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertEquals(1, upgraded.migrationsExecuted);
        try (var conn = store.connect(db); var sql = conn.createStatement()) {
            System.out.printf("FRS2 %s %s fresh=%dms V14=%dms wall=%dms%n", store.base,
                    conn.getMetaData().getDatabaseProductVersion(), fresh.migrations.stream()
                    .mapToLong(m -> m.executionTime).sum(), upgraded.migrations.get(0).executionTime, elapsed);
            assertEquals(1, scalar(sql, "select count(*) from lakehouse_catalog where id='legacy' "
                    + "and prefix_value='legacy' and entity_version=7 and static_credentials_disabled=false"));
            sql.executeUpdate("update lakehouse_catalog set static_credentials_disabled=true where id='legacy'");
            conn.setAutoCommit(false);
            for (String conflict : new String[]{PART.formatted("stable", "b".repeat(64)), PART.formatted("other", hash)}) {
                sql.executeUpdate("update lakehouse_catalog set entity_version=8 where id='legacy'");
                SQLException failure = assertThrows(SQLException.class, () -> sql.executeUpdate(conflict));
                conn.rollback();
                assertTrue(failure.getSQLState().startsWith("23"), failure.getSQLState());
            }
        }
        var restart = store.migration(db, 14);
        restart.validate();
        assertEquals(0, restart.migrate().migrationsExecuted);
        try (var conn = store.connect(db); var sql = conn.createStatement()) {
            assertEquals(1, scalar(sql, "select count(*) from lakehouse_catalog where id='legacy' "
                    + "and entity_version=7 and static_credentials_disabled=true"));
            assertEquals(1, scalar(sql, "select count(*) from lakehouse_partition "
                    + "where id='stable' and spec_hash='" + hash + "' and spec_key='p=1'"));
            assertEquals(1, scalar(sql, "select count(*) from lakehouse_partition"));
        }
    }

    static long scalar(Statement sql, String query) throws SQLException {
        try (var rows = sql.executeQuery(query)) {
            assertTrue(rows.next());
            return rows.getLong(1);
        }
    }

    static void blockedMigration(Store store, int version) throws Exception {
        String db = "frs_lock";
        store.migration(db, version - 1).migrate();
        var pool = Executors.newSingleThreadExecutor();
        try (var blocker = store.connect(db); var reader = store.connect(db); var sql = reader.createStatement()) {
            sql.executeUpdate(LEGACY);
            blocker.setAutoCommit(false);
            try (var lock = blocker.createStatement()) {
                lock.executeQuery("select id from lakehouse_catalog for update").close();
            }
            var future = pool.submit(() -> store.migration(db, version).migrate());
            String waiting = store.vendor.equals("mysql")
                    ? "select count(*) from performance_schema.metadata_locks where object_schema='frs_lock' "
                    + "and object_name='lakehouse_catalog' and lock_status='PENDING'"
                    : "select count(*) from pg_locks where relation='lakehouse_catalog'::regclass and not granted";
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            try {
                while (scalar(sql, waiting) == 0) {
                    assertFalse(future.isDone() || System.nanoTime() > deadline, "未观察到迁移锁等待");
                    Thread.sleep(20);
                }
                Thread.sleep(500);
                assertFalse(future.isDone());
                assertTrue(scalar(sql, waiting) > 0);
            } finally {
                blocker.rollback();
            }
            var result = future.get(20, TimeUnit.SECONDS);
            assertEquals(1, result.migrationsExecuted);
            System.out.printf("FRS2 %s V%d blocked>=500ms migration=%dms%n", store.vendor, version,
                    result.migrations.get(0).executionTime);
        } finally {
            pool.shutdownNow();
        }
    }

    private static final String SCAN = SchedulerLease.CHANNEL_SCAN;

    private static ConfigurableApplicationContext boot(Store store, Path dir, boolean child) {
        var app = new SpringApplication(LakehouseRestServerApplication.class);
        app.addInitializers(context -> {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture", Map.of(
                    "spring.datasource.url", store.url("frs_upgrade"),
                    "spring.datasource.username", store.user,
                    "spring.datasource.password", store.password,
                    "spring.datasource.driver-class-name", store.vendor.equals("mysql")
                            ? "com.mysql.cj.jdbc.Driver" : "org.postgresql.Driver")));
            ((GenericApplicationContext) context).registerBean("submissionProbe", SubmissionProbe.class,
                    () -> new SubmissionProbe(dir), bean -> bean.setPrimary(true));
            context.getBeanFactory().registerSingleton("probeReceiver", new Receiver(dir, child));
        });
        var context = app.run("--spring.profiles.active=test", "--server.port=0", "--server.address=127.0.0.1",
                "--spring.jpa.hibernate.ddl-auto=validate", "--spring.flyway.enabled=true",
                "--spring.flyway.locations=classpath:db/migration/" + store.vendor,
                "--lakehouse.rest.event-listener.types=db,probe",
                "--lakehouse.rest.default-warehouse=" + dir.toUri(),
                "--lakehouse.rest.optimization.scheduler-enabled=true",
                "--lakehouse.rest.optimization.scan-interval=PT1H",
                "--lakehouse.rest.optimization.dispatch-interval=PT1H",
                "--lakehouse.rest.event.outbox-interval=PT1H",
                "--logging.level.root=WARN");
        // 定时任务一小时后才触发。手动推进 tick，仅缩短测试租约到生产最小值 30 秒。
        var config = context.getBean(RestServerProperties.class);
        config.getOptimization().setScanInterval(Duration.ofSeconds(10));
        config.getOptimization().setDispatchInterval(Duration.ofSeconds(10));
        config.getEvent().setOutboxEnabled(true);
        return context;
    }

    // 记录每次调用，不按任务去重，防止重复派发被测试替身掩盖。
    record SubmissionProbe(Path dir) implements OptimizationJobSubmitter {
        public String name() { return "probe"; }

        public Submitted submit(SubmissionRequest request) {
            try {
                Files.writeString(dir.resolve("submitted"), request.jobId() + "\n",
                        StandardOpenOption.APPEND, StandardOpenOption.CREATE);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
            return new Submitted("test", request.jobId());
        }

        public JobState state(String catalogId, String namespace, String resource) {
            return JobState.RUNNING;
        }

        public void cancel(String catalogId, String namespace, String resource) {
            fail("unexpected cancellation");
        }
    }

    private static void assertSubmissions(Path dir, OptimizationJobRepository jobs, int count) throws IOException {
        var ids = Files.readAllLines(dir.resolve("submitted"));
        assertEquals(count, ids.size());
        assertEquals(jobs.findAll().stream().map(job -> job.getId()).sorted().toList(), ids.stream().sorted().toList());
    }

    // 文件模拟独立、持久化的下游。收件按 eventId 去重，另记所有投递尝试。
    record Receiver(Path dir, boolean child) implements CatalogEventListener {
        public String name() { return "probe"; }

        public void onEvent(CatalogEvent event) {
            if (!"probe".equals(event.catalog())) {
                return;
            }
            try {
                Files.writeString(dir.resolve("attempts"), event.eventId() + "\n",
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                try {
                    Files.createFile(dir.resolve("effect-" + event.eventId()));
                } catch (FileAlreadyExistsException replay) {
                    return;
                }
                if (child) {
                    Files.createFile(dir.resolve("written"));
                    // 由测试父进程中断，模拟下游已落盘、分发器尚未确认。
                    await(() -> false, 90);
                }
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        }
    }

    private static void await(BooleanSupplier ready, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!ready.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "waiting for coordination checkpoint");
            Thread.sleep(50);
        }
    }

    private static void enqueue(ConfigurableApplicationContext app, String key) {
        var event = app.getBean(CatalogEventPublisher.class).newEvent(CatalogEventType.OPTIMIZATION_JOB_SUCCEEDED,
                "probe", CatalogEvent.TARGET_JOB, key, Map.of());
        app.getBean(SideEffectOutbox.class).enqueueEvent(event, key);
    }

    /** 子 JVM 与测试 JVM 各有独立的服务实例和连接池。 */
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[1]);
        try (var app = boot(store(args[0]), dir, true)) {
            Files.createFile(dir.resolve("ready"));
            await(() -> Files.exists(dir.resolve("schema")), 90);
            addColumn(app, "child_note");
            Files.createFile(dir.resolve("altered"));
            await(() -> Files.exists(dir.resolve("scan")), 90);
            app.getBean(OptimizationDispatcher.class).scan();
            Files.createFile(dir.resolve("scanned"));
            await(() -> Files.exists(dir.resolve("dispatch")), 30);
            app.getBean(OptimizationDispatcher.class).dispatch();
            Files.createFile(dir.resolve("dispatched"));
            await(() -> Files.exists(dir.resolve("hold")), 90);
            try (var lease = app.getBean(SchedulerLease.class).acquire(SCAN)) {
                assertTrue(lease.held());
                Files.writeString(dir.resolve("owner"), lease.owner());
                await(() -> Files.exists(dir.resolve("deliver")), 90);
                enqueue(app, "after-effect");
                app.getBean(SideEffectOutboxDispatcher.class).tick();
                fail("expected interruption before acknowledgement");
            }
        }
    }

    private static void seed(ConfigurableApplicationContext app, Path dir) {
        var partition = app.getBean(PartitionRepository.class).findById("stable").orElseThrow();
        assertEquals(io.github.melin.lakehouse.rest.support.Digests.sha256Hex(partition.getSpecKey()),
                partition.getSpecHash());
        var catalog = app.getBean(CatalogService.class).create("jobs", dir.toUri().toString(), "test");
        var cluster = new CatalogExecutionClusterEntity();
        cluster.setId(UUID.randomUUID().toString());
        cluster.setCatalogId(catalog.getId());
        cluster.markCreated("test", 1L);
        cluster.setContextName("test");
        cluster.setApiServer("https://cluster.invalid");
        cluster.setNamespace("test");
        cluster.setImage("example.invalid/test");
        cluster.setCallbackBaseUrl("http://callback.invalid");
        cluster.setConfigHash("test");
        app.getBean(CatalogExecutionClusterRepository.class).save(cluster);
        app.getBean(DatabaseService.class).create("jobs", new DatabaseDtos.CreateDatabaseRequest("db", Map.of()));
        due(app, "first");
    }

    private static void due(ConfigurableApplicationContext app, String name) {
        var schema = new TypeDtos.Schema();
        var field = new TypeDtos.DataField();
        field.setName("id");
        field.setType("BIGINT");
        schema.getFields().add(field);
        app.getBean(TableService.class).create("jobs", "db", new TableDtos.CreateTableRequest(
                new CommonDtos.Identifier("db", name), schema));
        app.getBean(TableOptimizationService.class).updatePolicy("jobs", "db", name,
                new OptimizationDtos.UpdateTablePolicyRequest(true, 3600, null), "test");
    }

    private static void addColumn(ConfigurableApplicationContext app, String name) {
        app.getBean(TableService.class).alter("jobs", "db", "first", new TableDtos.AlterTableRequest(
                List.of(Map.of("action", "addColumn", "fieldNames", List.of(name), "dataType", "BIGINT"))));
    }

    private static void replicas(Store store, Path dir) throws Exception {
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx600m", "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                CoordinationLiveTests.class.getName(), store.vendor, dir.toString()).inheritIO().start();
        try (var app = boot(store, dir, false)) {
            var clock = app.getBean(DatabaseClock.class);
            var leases = app.getBean(SchedulerLeaseRepository.class);
            var scheduler = app.getBean(SchedulerLease.class);
            var jobs = app.getBean(OptimizationJobRepository.class);
            var dispatcher = app.getBean(OptimizationDispatcher.class);
            var queue = app.getBean(SideEffectOutboxRepository.class);
            seed(app, dir);
            await(() -> !process.isAlive() || Files.exists(dir.resolve("ready")), 90);
            assertTrue(process.isAlive());
            Files.createFile(dir.resolve("schema"));
            addColumn(app, "parent_note");
            await(() -> Files.exists(dir.resolve("altered")), 30);
            var current = app.getBean(TableService.class).get("jobs", "db", "first");
            var fields = current.schema().getFields();
            assertEquals(3, fields.size());
            assertEquals(List.of("child_note", "id", "parent_note"),
                    fields.stream().map(TypeDtos.DataField::getName).sorted().toList());
            assertEquals(3L, fields.stream().map(TypeDtos.DataField::getId).distinct().count());
            System.out.println("SCHEMA_RACE_OK " + store.vendor);
            Files.createFile(dir.resolve("scan"));
            dispatcher.scan();
            await(() -> Files.exists(dir.resolve("scanned")), 15);
            assertEquals(1, jobs.count());
            Files.createFile(dir.resolve("dispatch"));
            dispatcher.dispatch();
            await(() -> Files.exists(dir.resolve("dispatched")), 20);
            assertSubmissions(dir, jobs, 1);
            Files.createFile(dir.resolve("hold"));
            await(() -> Files.exists(dir.resolve("owner")), 10);
            var held = leases.findById(SCAN).orElseThrow();
            assertEquals(Files.readString(dir.resolve("owner")), held.getLeaseOwner());
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                    () -> leases.insertChannel(SCAN, clock.nowMillis()));
            assertEquals(held.getFencingToken(), leases.findById(SCAN).orElseThrow().getFencingToken());
            assertFalse(scheduler.acquire(SCAN).held());
            due(app, "second");
            dispatcher.scan();
            assertEquals(1, jobs.count());
            await(() -> leases.findById(SCAN).orElseThrow().getExpiresAt() > held.getExpiresAt(), 20);
            Files.createFile(dir.resolve("deliver"));
            await(() -> !process.isAlive() || Files.exists(dir.resolve("written")), 20);
            assertTrue(process.isAlive());
            assertTrue(Files.exists(dir.resolve("written")));
            process.destroyForcibly();
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            var dead = leases.findById(SCAN).orElseThrow();
            assertTrue(dead.getExpiresAt() > clock.nowMillis());
            assertFalse(scheduler.acquire(SCAN).held());
            // 第二个故障点：事务已提交，但未启动外部投递就重新启动服务。
            enqueue(app, "before-effect");
            assertEquals(1, Files.readAllLines(dir.resolve("attempts")).size());
            await(() -> clock.nowMillis() >= dead.getExpiresAt(), 40);
            try (var next = scheduler.acquire(SCAN)) {
                assertTrue(next.held());
                var taken = leases.findById(SCAN).orElseThrow();
                assertTrue(taken.getFencingToken() > dead.getFencingToken());
                long now = clock.nowMillis();
                assertEquals(0, leases.renew(SCAN, dead.getLeaseOwner(), now, now + 30000));
                assertEquals(0, leases.release(SCAN, dead.getLeaseOwner(), now));
                System.out.printf("FRS2 %s lease TTL=%d renewal=%d takeoverLag=%d fence=%d->%d%n",
                        store.vendor, held.getExpiresAt() - held.getAcquiredAt(), dead.getExpiresAt() - held.getExpiresAt(),
                        taken.getAcquiredAt() - dead.getExpiresAt(), dead.getFencingToken(), taken.getFencingToken());
            }
            assertEquals(0L, leases.findById(SCAN).orElseThrow().getExpiresAt());
            dispatcher.scan();
            dispatcher.scan();
            assertEquals(2, jobs.count());
            assertEquals(2, app.getBean(OptimizationJobItemRepository.class).count());
            dispatcher.dispatch();
            dispatcher.dispatch();
            assertSubmissions(dir, jobs, 2);
            assertTrue(queue.existsByIdempotencyKey("before-effect"));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(15, TimeUnit.SECONDS);
            }
        }
        recover(store, dir);
        verifyClockDisconnect(store, dir);
    }

    private static void verifyClockDisconnect(Store store, Path dir) throws Exception {
        try (var app = boot(store, dir, false);
             var connection = store.connect("frs_upgrade")) {
            var leases = app.getBean(SchedulerLeaseRepository.class);
            var source = new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true);
            var isolated = new SchedulerLease(app.getBean(io.github.melin.lakehouse.rest.config.RealmTasks.class), leases, app.getBean(RestServerProperties.class),
                    new DatabaseClock(source), java.util.Optional.empty());
            var channel = SchedulerLease.CHANNEL_DISPATCH;
            try (var old = isolated.acquire(channel)) {
                assertTrue(old.held());
                connection.close();
                await(old::lost, 25);
                assertFalse(old.held());
                assertFalse(isolated.acquire(channel).held());
                // 宿主休眠时数据库时间可能已跨过 TTL，严格按库内时间判断能否接管。
                var previous = leases.findById(channel).orElseThrow();
                try (var next = app.getBean(SchedulerLease.class).acquire(channel)) {
                    if (next.held()) {
                        var taken = leases.findById(channel).orElseThrow();
                        assertTrue(taken.getAcquiredAt() >= previous.getExpiresAt());
                        assertTrue(taken.getFencingToken() > previous.getFencingToken());
                        assertFalse(old.held());
                    } else {
                        assertEquals(old.owner(), leases.findById(channel).orElseThrow().getLeaseOwner());
                    }
                }
            } finally {
                app.getBeanFactory().destroyBean(isolated);
            }
            try (var recovered = app.getBean(SchedulerLease.class).acquire(channel)) {
                assertTrue(recovered.held());
                System.out.println("CLOCK_RECOVERY_OK " + store.vendor);
            }
        }
    }

    private static void recover(Store store, Path dir) throws Exception {
        try (var app = boot(store, dir, false)) {
            assertTrue(app.getBean(CatalogRepository.class).findById("legacy").orElseThrow()
                    .isStaticCredentialsDisabled());
            assertEquals("p=1", app.getBean(PartitionRepository.class).findById("stable").orElseThrow().getSpecKey());
            var queue = app.getBean(SideEffectOutboxRepository.class);
            var dispatcher = app.getBean(SideEffectOutboxDispatcher.class);
            var clock = app.getBean(DatabaseClock.class);
            var leases = app.getBean(SchedulerLeaseRepository.class);
            await(() -> leases.findById(SchedulerLease.CHANNEL_OUTBOX).orElseThrow().getExpiresAt()
                    <= clock.nowMillis(), 40);
            var lost = queue.findAll().stream().filter(r -> r.getIdempotencyKey().equals("after-effect"))
                    .findFirst().orElseThrow();
            assertEquals("SENDING", lost.getStatus());
            // 仅回拨故障样本的行时间，避免测试空等 5 分钟。
            app.getBean(JdbcTemplate.class).update(
                    "update lakehouse_side_effect_outbox set updated_at=? where id=?",
                    clock.nowMillis() - 310000, lost.getId());
            enqueue(app, "before-effect");
            enqueue(app, "after-effect");
            dispatcher.tick();
            dispatcher.tick();
            dispatcher.tick();
            var probes = queue.findAll().stream().filter(r -> r.getIdempotencyKey().endsWith("-effect")).toList();
            assertEquals(2, probes.size());
            for (var row : probes) {
                assertEquals("CONFIRMED", row.getStatus());
                String id = app.getBean(SideEffectOutbox.class).toEvent(row).eventId();
                assertTrue(Files.exists(dir.resolve("effect-" + id)));
                assertEquals(1, app.getBean(JdbcTemplate.class).queryForObject(
                        "select count(*) from lakehouse_audit_event where event_id=?", Integer.class, id));
            }
            var attempts = Files.readAllLines(dir.resolve("attempts"));
            assertEquals(3, attempts.size());
            assertEquals(2, attempts.stream().distinct().count());
            assertEquals(2, app.getBean(OptimizationJobRepository.class).count());
            System.out.printf("FRS2 %s jobs=2 submissions=2 attempts=3 effects=2 audit=2 confirmed=2%n", store.vendor);
        }
    }
}
