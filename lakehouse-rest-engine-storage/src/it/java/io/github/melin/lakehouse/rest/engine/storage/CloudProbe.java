package io.github.melin.lakehouse.rest.engine.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.hadoop.fs.FSDataInputStream;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.FilterFileSystem;
import org.apache.paimon.fs.Path;
import org.apache.paimon.table.FileStoreTable;
import org.junit.jupiter.api.Assertions;

/** 把同一份表级 FileIO 发到任务进程，同时验证新流与跨期在途流。 */
public final class CloudProbe implements Serializable {
    private final String location;
    private final org.apache.paimon.fs.FileIO paimon;
    private final org.apache.iceberg.io.FileIO iceberg;
    private transient org.apache.iceberg.io.InputFile input;

    public CloudProbe(FileStoreTable table) {
        location = table.location().toString();
        paimon = table.fileIO();
        iceberg = null;
    }

    public CloudProbe(org.apache.iceberg.Table table) {
        location = table.location();
        iceberg = table.io();
        paimon = null;
    }

    private static final int PART = 5 * 1024 * 1024;
    private static final byte[] DATA = new byte[2 * PART + 17];

    static {
        for (int i = 0; i < DATA.length; i++) DATA[i] = (byte) (i % 251);
    }

    private transient InputStream reader;
    private transient OutputStream writer;

    private void begin() throws Exception {
        String large = location + "/large";
        String multi = location + "/multi";
        reader = paimon != null ? paimon.newInputStream(new Path(large)) : iceberg.newInputFile(large).newStream();
        Assertions.assertArrayEquals(java.util.Arrays.copyOf(DATA, 65536), reader.readNBytes(65536));
        writer = paimon != null ? paimon.newOutputStream(new Path(multi), true)
                : iceberg.newOutputFile(multi).createOrOverwrite();
        writer.write(DATA, 0, PART + 1);
    }

    private void seek(long offset) throws Exception {
        if (reader instanceof org.apache.paimon.fs.SeekableInputStream in) in.seek(offset);
        else ((org.apache.iceberg.io.SeekableInputStream) reader).seek(offset);
    }

    private void finish() throws Exception {
        // 跨过预读窗口强制发起新的 Range 请求，再回到断点校验剩余的每个字节。
        seek(DATA.length - 1);
        Assertions.assertEquals(DATA[DATA.length - 1] & 255, reader.read());
        seek(65536);
        Assertions.assertArrayEquals(java.util.Arrays.copyOfRange(DATA, 65536, DATA.length), reader.readAllBytes());
        reader.close();
        reader = null;
        writer.write(DATA, PART + 1, DATA.length - PART - 1);
        writer.close();
        writer = null;
    }

    private void read() throws Exception {
        String path = location + "/probe";
        if (iceberg != null && input == null) input = iceberg.newInputFile(path);
        try (InputStream stream = paimon != null ? paimon.newInputStream(new Path(path)) : input.newStream()) {
            Assertions.assertEquals("cos-ok", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private void write() throws Exception {
        String path = location + "/upload";
        try (var out = paimon != null ? paimon.newOutputStream(new Path(path), true)
                : iceberg.newOutputFile(path).createOrOverwrite()) {
            out.write("cos-ok".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static long report(String base, String name) throws Exception {
        try (var in = URI.create(base + "/" + name).toURL().openStream()) {
            return Long.parseLong(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static CloudSession.Factory loopback(String base, List<RenewingKeys> providers) {
        var origin = URI.create(base);
        Assertions.assertEquals("127.0.0.1", origin.getHost());
        return (path, conf) -> {
            if (providers != null) providers.add(RenewingKeys.current());
            Assertions.assertNull(conf.get("fs.cosn.userinfo.secretKey"));
            Assertions.assertNull(conf.get("fs.obs.secret.key"));
            Assertions.assertTrue(conf.getBoolean("fs." + path.getScheme() + ".impl.disable.cache", false));
            if ("obs".equals(path.getScheme())) {
                Assertions.assertTrue(conf.getBoolean("fs.obs.connection.ssl.enabled", false));
                // 限制并行分片，便于模拟端在首片响应前让旧票过期。
                if (providers == null) conf.setInt("fs.obs.fast.upload.active.blocks", 1);
                conf.setInt("fs.obs.multipart.size", PART);
                conf.setInt("fs.obs.readahead.range", 1048576);
                conf.set("fs.obs.fast.upload.buffer", "array");
                conf.set("fs.obs.endpoint", base);
                conf.setBoolean("fs.obs.connection.ssl.enabled", false);
            } else {
                Assertions.assertTrue(conf.getBoolean("fs.cosn.useHttps", false));
                if (providers == null) conf.setInt("fs.cosn.io_thread_pool.maxSize", 1);
                conf.setInt("fs.cosn.upload.part.size", PART);
                conf.setInt("fs.cosn.read.ahead.queue.size", 1);
                conf.setInt("fs.cosn.read.ahead.block.size", 1048576);
                conf.set("fs.cosn.http.proxy.ip", origin.getHost());
                conf.setInt("fs.cosn.http.proxy.port", origin.getPort());
                conf.setBoolean("fs.cosn.useHttps", false);
                conf.setInt("fs.cosn.maxRetries", 0);
                conf.setInt("fs.cosn.client.maxRetries", 0);
            }
            FileSystem client = FileSystem.newInstance(path, conf);
            if (providers != null) return client;
            // 原生读取器可能为文件尾和行组分别开流。按每次打开划分 Range 请求，
            // 不把第二条流重新取票当成第一条流跨期续传。
            return new FilterFileSystem(client) {
                @Override
                public FSDataInputStream open(org.apache.hadoop.fs.Path file, int size) throws IOException {
                    if (file.getName().endsWith(".parquet")) {
                        try (var marker = URI.create(base + "/opened" + file.toUri().getRawPath())
                                .toURL().openStream()) {
                            marker.readAllBytes();
                        }
                    }
                    return super.open(file, size);
                }
            };
        };
    }

    public static AutoCloseable localSql(String base) {
        CloudSession.sqlTestFactory = loopback(base, null);
        return () -> CloudSession.sqlTestFactory = null;
    }

    public static String insert(String table, String source) {
        return "INSERT INTO " + table + " SELECT id, REPEAT(MD5(CAST(id AS STRING)), 40) FROM " + source;
    }

    public static String scan(String table) {
        return "SELECT COUNT(*), COUNT(DISTINCT id), MIN(id), MAX(id), "
                + "SUM(CASE WHEN payload = REPEAT(MD5(CAST(id AS STRING)), 40) THEN 0 ELSE 1 END) FROM " + table;
    }

    public static void verifySql(String base, String name, java.util.function.IntFunction<Object> field)
            throws Exception {
        long[] expected = {10000, 10000, 0, 9999, 0};
        for (int i = 0; i < expected.length; i++) {
            Assertions.assertEquals(expected[i], ((Number) field.apply(i)).longValue(), name + " column " + i);
        }
        Assertions.assertEquals(1L, report(base, "verified/" + name));
    }

    public static int run(String base, List<CloudProbe> probes) throws Exception {
        var providers = new java.util.ArrayList<RenewingKeys>();
        CloudSession.FACTORY.set(loopback(base, providers));
        try (AutoCloseable cleanup = () -> closeAll(probes)) {
            return verify(base, probes, providers);
        } finally {
            CloudSession.FACTORY.remove();
        }
    }

    private static void closeAll(List<CloudProbe> probes) throws Exception {
        Exception error = null;
        for (var probe : probes) {
            try (var io = probe.iceberg; var reader = probe.reader; var writer = probe.writer) {
                // 清理异常作为附加信息保留，不能掩盖最初失败的断言。
            } catch (Exception failure) {
                if (error == null) error = failure;
                else error.addSuppressed(failure);
            }
        }
        if (error != null) throw error;
    }

    private static int verify(String base, List<CloudProbe> probes, List<RenewingKeys> providers)
            throws Exception {
        for (var probe : probes) {
            if (probe.iceberg != null) {
                Assertions.assertThrows(IllegalArgumentException.class,
                        () -> probe.iceberg.newInputFile(probe.location + "-other/probe").newStream());
            }
            probe.read();
        }
        Assertions.assertEquals(4L, report(base, "initial"));
        long first = report(base, "first");
        for (var probe : probes) probe.begin();
        while (report(base, "streams") < 4 && System.currentTimeMillis() < first - 4000) Thread.sleep(50);
        Assertions.assertEquals(4L, report(base, "streams"));
        long deadline = report(base, "deadline");
        // 冷启动时最后一个签名器拿到的剩余寿命较短。按所有流就绪后的余额计算，
        // 保证最迟创建的客户端也进入了自身的三分之一刷新窗口。
        long remaining = deadline - System.currentTimeMillis();
        Assertions.assertTrue(remaining > 2000, "Insufficient time to exercise pre-expiry rejection");
        long margin = Math.min(2500, remaining / 4);
        Thread.sleep(Math.max(0, remaining - margin));
        // 服务端撤销取票权时，不允许绕过 403 继续使用尚未过期的旧票。
        // 直接检查已绑定到在途流的签名器，再独立检查打开新流的路径。
        report(base, "deny");
        Assertions.assertTrue(providers.size() >= 4);
        for (var provider : providers) Assertions.assertThrows(Exception.class, provider::get);
        Assertions.assertEquals(4L, report(base, "denied"));
        for (var probe : probes) Assertions.assertThrows(Exception.class, probe::read);
        Assertions.assertEquals(4L, report(base, "restore"));
        for (var probe : probes) probe.read();
        Assertions.assertEquals(4L, report(base, "renewed"));
        Thread.sleep(Math.max(0, deadline - System.currentTimeMillis() + 200));
        for (var probe : probes) {
            probe.read();
            probe.finish();
            probe.write();
        }
        Assertions.assertEquals(4L, report(base, "crossed"));
        // 模拟发票端错误返回空令牌，不能用环境身份代替。
        for (var probe : probes) {
            if (probe.iceberg != null) {
                var sessions = (IcebergSessionIO) probe.iceberg;
                var original = sessions.credentials().get(0);
                var keys = new java.util.HashMap<>(original.config());
                keys.remove("fs.cosn.userinfo.sessionToken");
                keys.remove("fs.obs.session.token");
                sessions.setCredentials(List.of(org.apache.iceberg.io.StorageCredential.create(probe.location, keys)));
                Assertions.assertThrows(IllegalArgumentException.class, probe::read);
            }
        }
        return probes.size();
    }
}
