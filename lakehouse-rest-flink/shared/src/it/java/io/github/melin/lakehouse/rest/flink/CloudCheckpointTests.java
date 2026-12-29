package io.github.melin.lakehouse.rest.flink;

import io.github.melin.lakehouse.rest.engine.storage.CloudProbe;
import io.github.melin.lakehouse.rest.engine.storage.IcebergSessionIO;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.RichFlatMapFunction;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.api.common.state.ListState;
import org.apache.flink.api.common.state.ListStateDescriptor;
import org.apache.flink.configuration.CheckpointingOptions;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.configuration.ExternalizedCheckpointRetention;
import org.apache.flink.configuration.StateRecoveryOptions;
import org.apache.flink.connector.file.src.FileSource;
import org.apache.flink.connector.file.src.reader.TextLineInputFormat;
import org.apache.flink.runtime.state.FunctionInitializationContext;
import org.apache.flink.runtime.state.FunctionSnapshotContext;
import org.apache.flink.streaming.api.checkpoint.CheckpointedFunction;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.table.api.TableEnvironment;
import org.apache.flink.table.api.bridge.java.StreamTableEnvironment;
import org.apache.flink.util.Collector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "cloud.checkpoint.port", matches = "[0-9]+")
public class CloudCheckpointTests {
    private static final long BATCH = 10000;

    private static void register(TableEnvironment env, String base, String name) {
        boolean paimon = name.startsWith("pa");
        var options = new HashMap<>(paimon ? LakehouseRestFlinkCatalogs.paimonOptions(base, name, "root")
                : LakehouseRestFlinkCatalogs.icebergOptions(base, name, "root"));
        if (!paimon) {
            options.put("io-impl", IcebergSessionIO.class.getName());
            options.put("header.X-Iceberg-Access-Delegation", "vended-credentials");
        }
        FlinkE2eSupport.execute(env, LakehouseRestFlinkCatalogs.createCatalogIfNotExists(name, options));
    }

    // 文件源自身管理 split。另存下一行 ID，恢复后同时校验算子状态与源的实际重放位置。
    public static final class Progress extends RichFlatMapFunction<String, Long>
            implements CheckpointedFunction, CheckpointListener {
        private final String directory;
        private final boolean restart;
        private transient ListState<Long> state;
        private long next;
        private long pending = -1;

        Progress(String directory, boolean restart) {
            this.directory = directory;
            this.restart = restart;
        }

        @Override
        public void initializeState(FunctionInitializationContext context) throws Exception {
            state = context.getOperatorStateStore().getListState(new ListStateDescriptor<>("next-id", Long.class));
            assertEquals(restart, context.isRestored());
            if (restart) {
                next = state.get().iterator().next();
                assertEquals(BATCH, next);
                System.err.println("RESTORED next=" + next);
            }
        }

        @Override
        public void flatMap(String batch, Collector<Long> output) throws Exception {
            // 每批作为一条源记录交给算子，避免慢机器的定时屏障将同一批拆成多个快照。
            String[] lines = batch.split(",", -1);
            assertEquals(BATCH, lines.length);
            for (String line : lines) {
                long id = Long.parseLong(line);
                assertEquals(next++, id);
                if (!restart && id == BATCH + 499) {
                    // 已发出第二批的部分行，尚未完成 Checkpoint，等待父进程终止 MiniCluster。
                    Files.createFile(Path.of(directory, "in-flight"));
                    Thread.sleep(120000);
                    throw new IOException("Expected child process termination");
                }
                output.collect(id);
            }
        }

        @Override
        public void snapshotState(FunctionSnapshotContext context) throws Exception {
            state.update(List.of(next));
            if (next == (restart ? 2 : 1) * BATCH) pending = context.getCheckpointId();
        }

        @Override
        public void notifyCheckpointComplete(long id) throws Exception {
            if (id == pending) {
                Path marker = Path.of(directory, restart ? "second" : "first");
                if (!Files.exists(marker)) Files.writeString(marker, Long.toString(id));
            }
        }
    }

    // 两次独立 JVM 使用相同作业图，只有第二次指定已完成的外部化 Checkpoint。
    public static void main(String[] args) throws Exception {
        String base = args[0], name = args[1], directory = args[2];
        boolean restart = args.length == 4;
        Configuration conf = new Configuration();
        conf.setString("restart-strategy.type", "none");
        conf.set(CheckpointingOptions.CHECKPOINT_STORAGE, "filesystem");
        conf.set(CheckpointingOptions.CHECKPOINTS_DIRECTORY, Path.of(directory, "state").toUri().toString());
        conf.set(CheckpointingOptions.EXTERNALIZED_CHECKPOINT_RETENTION, ExternalizedCheckpointRetention.RETAIN_ON_CANCELLATION);
        if (restart) conf.set(StateRecoveryOptions.SAVEPOINT_PATH, args[3]);
        try (var transport = CloudProbe.localSql(base);
             var env = StreamExecutionEnvironment.createLocalEnvironment(1, conf)) {
            env.enableCheckpointing(4000);
            env.getCheckpointConfig().setMaxConcurrentCheckpoints(1);
            env.getCheckpointConfig().setMinPauseBetweenCheckpoints(10000);
            var sql = StreamTableEnvironment.create(env);
            register(sql, base, name);
            var source = FileSource.forRecordStreamFormat(new TextLineInputFormat(),
                    new org.apache.flink.core.fs.Path(Path.of(directory, "input").toUri()))
                    .monitorContinuously(Duration.ofMillis(200)).build();
            var ids = env.fromSource(source, WatermarkStrategy.noWatermarks(), "files").uid("files")
                    .flatMap(new Progress(directory, restart)).uid("progress");
            sql.createTemporaryView("incoming", sql.fromDataStream(ids).as("id"));
            var job = sql.executeSql(CloudProbe.insert(name + ".db.orders", "incoming")).getJobClient().orElseThrow();
            var result = job.getJobExecutionResult();
            while (!result.isDone()) {
                if (restart && Files.exists(Path.of(directory, "stop"))) {
                    job.cancel().get(30, TimeUnit.SECONDS);
                    return;
                }
                Thread.sleep(100);
            }
            result.get();
            fail("Unexpected end of unbounded input");
        }
    }

    private static Process start(String base, String name, Path dir, String... checkpoint) throws IOException {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(s -> s.startsWith("--add-opens=") || s.startsWith("--add-exports=")).forEach(command::add);
        command.addAll(List.of("-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                CloudCheckpointTests.class.getName(), base, name, dir.toString()));
        command.addAll(List.of(checkpoint));
        return new ProcessBuilder(command).inheritIO().start();
    }

    private static void feed(Path dir, long first) throws IOException {
        var input = Files.writeString(dir.resolve("incoming"), LongStream.range(first, first + BATCH)
                .mapToObj(Long::toString).collect(Collectors.joining(",")));
        Files.move(input, dir.resolve("input/" + first + ".txt"));
    }

    private static long request(String base, String path) throws IOException {
        try (var in = URI.create(base + "/" + path).toURL().openStream()) {
            return Long.parseLong(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static void await(Process child, Path marker, String base, String name, int commits) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        while (System.nanoTime() < deadline) {
            if (!child.isAlive()) fail("Worker exited " + child.exitValue() + " waiting for " + marker);
            if (Files.exists(marker) && (commits == 0 || request(base, "commits/" + name) == commits)) return;
            Thread.sleep(100);
        }
        fail("Timed out waiting for " + marker);
    }

    private static void terminate(Process child) throws Exception {
        if (child.isAlive()) child.destroyForcibly();
        assertTrue(child.waitFor(15, TimeUnit.SECONDS));
    }

    @Test
    void restore(@TempDir Path root) throws Exception {
        String base = "http://127.0.0.1:" + System.getProperty("cloud.checkpoint.port");
        for (String name : System.getProperty("cloud.tables", "paobs,pacos,icobs,iccos").split(",")) {
            Path dir = root.resolve(name);
            Files.createDirectories(dir.resolve("input"));
            feed(dir, 0);
            Process first = start(base, name, dir);
            try {
                await(first, dir.resolve("first"), base, name, 1);
                feed(dir, BATCH);
                await(first, dir.resolve("in-flight"), base, name, 0);
            } finally {
                terminate(first);
            }
            String checkpoint = "chk-" + Files.readString(dir.resolve("first"));
            Path state;
            try (var paths = Files.walk(dir.resolve("state"))) {
                state = paths.filter(p -> p.endsWith(checkpoint) && Files.isRegularFile(p.resolve("_metadata")))
                        .findFirst().orElseThrow();
            }
            long expiry = request(base, "restart/" + name);
            Thread.sleep(Math.max(0, expiry - System.currentTimeMillis() + 150));
            Process second = start(base, name, dir, state.toUri().toString());
            try {
                assertNotEquals(first.pid(), second.pid());
                await(second, dir.resolve("second"), base, name, 2);
                Files.createFile(dir.resolve("stop"));
                assertTrue(second.waitFor(45, TimeUnit.SECONDS));
                assertEquals(0, second.exitValue());
            } finally {
                terminate(second);
            }
            assertTrue(Long.parseLong(Files.readString(dir.resolve("second"))) >
                    Long.parseLong(Files.readString(dir.resolve("first"))));
            System.out.println("RECOVERED " + name + " " + checkpoint + " -> chk-" +
                    Files.readString(dir.resolve("second")) + " pid=" + first.pid() + " -> " + second.pid());
            try (var transport = CloudProbe.localSql(base)) {
                var env = FlinkE2eSupport.batchEnvironment();
                env.getConfig().getConfiguration().setString("parallelism.default", "1");
                register(env, base, name);
                try {
                    var rows = FlinkE2eSupport.query(env, CloudProbe.scan(name + ".db.orders"));
                    assertEquals(1, rows.size());
                    long[] expected = {20000, 20000, 0, 19999, 0};
                    for (int i = 0; i < expected.length; i++) {
                        assertEquals(expected[i], ((Number) rows.get(0).getField(i)).longValue());
                    }
                    assertEquals(1, request(base, "verified/" + name));
                } finally {
                    env.getCatalog(name).orElseThrow().close();
                }
            }
        }
    }
}
