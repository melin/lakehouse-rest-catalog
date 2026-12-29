package io.github.melin.lakehouse.rest.engine.storage;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.FSDataInputStream;
import org.apache.hadoop.fs.FSDataOutputStream;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.FilterFileSystem;
import org.apache.hadoop.fs.Path;
import org.apache.hadoop.fs.permission.FsPermission;
import org.apache.hadoop.util.Progressable;

/** 一张票只创建独立的文件系统。不要把目录选项或机器上的凭据链复制进来。 */
final class CloudSession implements AutoCloseable {
    private LeasedFileSystem client;
    private int streams;
    private boolean retired;

    // 票到期后不再接收新流，已打开的流继续使用原客户端、读偏移和 multipart 上传 ID。
    private final class LeasedFileSystem extends FilterFileSystem {
        LeasedFileSystem(FileSystem fs) {
            super(fs);
        }

        @Override
        public FSDataInputStream open(Path path, int size) throws IOException {
            acquire();
            try {
                return new FSDataInputStream(fs.open(path, size)) {
                    private boolean closed;

                    @Override
                    public synchronized void close() throws IOException {
                        if (closed) return;
                        closed = true;
                        try { super.close(); } finally { release(); }
                    }
                };
            } catch (IOException | RuntimeException failure) {
                release();
                throw failure;
            }
        }

        @Override
        public FSDataOutputStream create(Path path, FsPermission mode, boolean overwrite, int size,
                                         short replicas, long block, Progressable progress) throws IOException {
            acquire();
            try {
                return new FSDataOutputStream(fs.create(path, mode, overwrite, size, replicas, block, progress), null) {
                    // Paimon 的异步写池会跨 Flink 作业复用。线程可能仍绑定已关闭的上一个
                    // 作业加载器，COSN 初始化分片请求时会通过上下文加载器查找 SDK 资源。
                    private final ClassLoader loader = Thread.currentThread().getContextClassLoader();

                    @Override
                    public synchronized void write(byte[] buf, int off, int len) throws IOException {
                        Thread worker = Thread.currentThread();
                        ClassLoader previous = worker.getContextClassLoader();
                        try {
                            worker.setContextClassLoader(loader);
                            super.write(buf, off, len);
                        } finally {
                            worker.setContextClassLoader(previous);
                        }
                    }

                    private boolean closed;

                    @Override
                    public synchronized void close() throws IOException {
                        if (closed) return;
                        closed = true;
                        Thread worker = Thread.currentThread();
                        ClassLoader previous = worker.getContextClassLoader();
                        try {
                            worker.setContextClassLoader(loader);
                            super.close();
                        } finally {
                            worker.setContextClassLoader(previous);
                            release();
                        }
                    }
                };
            } catch (IOException | RuntimeException failure) {
                release();
                throw failure;
            }
        }

        @Override
        public void close() throws IOException {
            CloudSession.this.close();
        }
    }

    private synchronized void acquire() throws IOException {
        if (retired) throw new IOException("Storage session retired");
        streams++;
    }

    private synchronized void release() throws IOException {
        if (--streams == 0 && retired) close();
    }

    private CloudSession(FileSystem client) {
        this.client = new LeasedFileSystem(client);
    }

    synchronized FileSystem client() {
        if (retired) throw new IllegalStateException("Storage session closed");
        return client;
    }

    // COSN 每次 close 都会减少共享缓冲池引用计数，主动关闭和到期回收只能执行一次。
    @Override
    public synchronized void close() throws IOException {
        retired = true;
        if (streams > 0) return;
        LeasedFileSystem active = client;
        client = null;
        if (active != null) active.getRawFileSystem().close();
    }

    // 模拟端点只由测试任务在线程内绑定，令牌、目录属性不能选择传输实现。
    interface Factory {
        FileSystem create(URI uri, Configuration conf) throws IOException;
    }

    static final ThreadLocal<Factory> FACTORY = new ThreadLocal<>();
    // SQL 的规划、执行和提交使用不同的线程。仅由隔离测试进程安装回环传输。
    static volatile Factory sqlTestFactory;

    static String required(Map<String, String> keys, String key) {
        String value = keys.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + key);
        return value;
    }

    static long expiry(Map<String, String> keys) {
        return Long.parseLong(required(keys, "lakehouse.session.expires-at-ms"));
    }

    static Configuration configuration(String scheme, Map<String, String> options) {
        // Spark 和 Paimon 可能将选项转为小写。插件要求的键名必须逐一还原。
        Map<String, String> keys = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        keys.putAll(options);
        if (expiry(keys) <= System.currentTimeMillis()) throw new IllegalStateException("Expired storage session");
        Configuration conf = new Configuration(false);
        conf.set("hadoop.tmp.dir", System.getProperty("java.io.tmpdir"));
        conf.setBoolean("fs." + scheme + ".impl.disable.cache", true);
        if ("obs".equals(scheme)) {
            conf.set("fs.obs.impl", "org.apache.hadoop.fs.obs.OBSFileSystem");
            for (String name : new String[]{"access.key", "secret.key", "session.token", "endpoint"}) {
                conf.set("fs.obs." + name, required(keys, "fs.obs." + name));
            }
            if (!conf.get("fs.obs.endpoint").matches("obs[.][a-z0-9-]+[.]myhuaweicloud[.]com")) {
                throw new IllegalArgumentException("Unexpected OBS endpoint");
            }
            conf.setBoolean("fs.obs.connection.ssl.enabled", true);
            conf.setBoolean("fs.obs.validate.certificate", true);
            conf.setBoolean("fs.obs.strict.hostname.verification", true);
        } else if ("cosn".equals(scheme)) {
            conf.set("fs.cosn.impl", "org.apache.hadoop.fs.CosNFileSystem");
            for (String name : new String[]{"userinfo.secretId", "userinfo.secretKey", "userinfo.sessionToken",
                    "bucket.region", "upload.buffer", "upload.buffer.size"}) {
                conf.set("fs.cosn." + name, required(keys, "fs.cosn." + name));
            }
            if (!conf.get("fs.cosn.bucket.region").matches("[a-z]+-[a-z0-9-]+")
                    || !"non_direct_memory".equals(conf.get("fs.cosn.upload.buffer"))
                    || !"33554432".equals(conf.get("fs.cosn.upload.buffer.size"))) {
                throw new IllegalArgumentException("Unexpected COSN settings");
            }
            conf.setBoolean("fs.cosn.useHttps", true);
        } else {
            throw new IllegalArgumentException("Unsupported storage scheme");
        }
        return conf;
    }

    static final class ExpiredDuringOpen extends IOException {
        ExpiredDuringOpen() {
            super("Storage session expired during initialization");
        }
    }

    static CloudSession open(URI path, Configuration conf, long expires, RenewingKeys.Source source) throws IOException {
        if (expires <= System.currentTimeMillis()) throw new IOException("Expired storage session");
        Factory factory = FACTORY.get();
        if (factory == null) factory = sqlTestFactory;
        FileSystem fs = RenewingKeys.connect(path, new Configuration(conf), expires, source,
                factory == null ? FileSystem::newInstance : factory);
        long remaining = expires - System.currentTimeMillis();
        if (remaining <= 0) {
            fs.close();
            throw new ExpiredDuringOpen();
        }
        CloudSession session = new CloudSession(fs);
        CompletableFuture.delayedExecutor(remaining, TimeUnit.MILLISECONDS).execute(() -> {
            try {
                session.close();
            } catch (IOException failure) {
                System.getLogger(CloudSession.class.getName()).log(System.Logger.Level.WARNING,
                        "Failed to close expired storage session");
            }
        });
        return session;
    }
}
