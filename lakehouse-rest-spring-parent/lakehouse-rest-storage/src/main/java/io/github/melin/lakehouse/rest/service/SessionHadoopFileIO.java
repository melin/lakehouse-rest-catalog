package io.github.melin.lakehouse.rest.service;

import java.io.IOException;
import java.util.Map;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.FileSystem;
import org.apache.paimon.catalog.CatalogContext;
import org.apache.paimon.fs.Path;
import org.apache.paimon.fs.hadoop.HadoopFileIO;
import org.apache.paimon.options.Options;

/** 每张临时票独占 Hadoop 客户端，防止同桶的其他目录命中旧身份。 */
final class SessionHadoopFileIO extends HadoopFileIO {
    private SessionHadoopFileIO(Path path) {
        super(path);
    }

    static SessionHadoopFileIO open(Path path, Map<String, String> keys, String prefix) throws IOException {
        // 不继承机器上的云密钥或自定义凭据提供者。OBSA 的磁盘上传缓冲仍需临时目录。
        var conf = new Configuration(false);
        conf.set("hadoop.tmp.dir", System.getProperty("java.io.tmpdir"));
        keys.forEach((key, value) -> {
            if (key.startsWith(prefix)) conf.set(key, value);
        });
        conf.setBoolean(prefix + "impl.disable.cache", true);
        var io = new SessionHadoopFileIO(path);
        io.configure(CatalogContext.create(new Options(), conf));
        return io;
    }

    @Override
    public void close() throws IOException {
        if (fsMap == null) return;
        IOException failure = null;
        for (FileSystem fs : fsMap.values()) {
            try {
                fs.close();
            } catch (IOException e) {
                failure = e;
            }
        }
        fsMap.clear();
        if (failure != null) throw failure;
    }
}
