package io.github.melin.lakehouse.rest.engine.storage;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.FileSystem;
import org.apache.paimon.catalog.CatalogContext;
import org.apache.paimon.catalog.Identifier;
import org.apache.paimon.fs.FileIOLoader;
import org.apache.paimon.fs.Path;
import org.apache.paimon.fs.hadoop.HadoopFileIO;
import org.apache.paimon.options.Options;
import org.apache.paimon.rest.RESTApi;

/** RESTTokenFileIO 负责取票，每个新会话通过 SPI 重新构建底层客户端。 */
public final class PaimonSessionIO extends HadoopFileIO {
    private final String scheme;
    private long expires;
    private Options catalog;
    private Map<String, String> binding;
    private final String bucket;
    private transient CloudSession session;

    public static final class Obs implements FileIOLoader {
        public String getScheme() { return "obs"; }
        public PaimonSessionIO load(Path path) { return new PaimonSessionIO(path); }
    }

    public static final class Cos implements FileIOLoader {
        public String getScheme() { return "cosn"; }
        public PaimonSessionIO load(Path path) { return new PaimonSessionIO(path); }
    }

    private PaimonSessionIO(Path path) {
        super(path);
        scheme = path.toUri().getScheme();
        bucket = path.toUri().getAuthority();
    }

    @Override
    public void configure(CatalogContext context) {
        var keys = context.options().toMap();
        expires = CloudSession.expiry(keys);
        var options = new java.util.HashMap<>(keys);
        options.keySet().removeIf(k -> k.startsWith("fs.") || k.startsWith("lakehouse.session."));
        catalog = new Options(options);
        binding = new java.util.HashMap<>();
        for (String field : new String[]{"prefix", "database", "table", "root", "id", "principal"}) {
            String key = "lakehouse.session." + field;
            binding.put(key, CloudSession.required(keys, key));
        }
        catalog.setString("prefix", binding.get("lakehouse.session.prefix"));
        var conf = CloudSession.configuration(scheme, keys);
        super.configure(CatalogContext.create(new Options(), conf));
    }

    @Override
    protected synchronized FileSystem createFileSystem(org.apache.hadoop.fs.Path path) throws IOException {
        if (!scheme.equals(path.toUri().getScheme()) || !bucket.equals(path.toUri().getAuthority())) {
            throw new IOException("Storage session is bound to another bucket");
        }
        if (session == null) {
            var id = Identifier.create(binding.get("lakehouse.session.database"), binding.get("lakehouse.session.table"));
            var api = new RESTApi(catalog, false);
            session = openSession(path.toUri(), hadoopConf(), expires, () -> {
                var fresh = api.loadTableToken(id).getToken();
                if (!fresh.entrySet().containsAll(binding.entrySet())) {
                    throw new IOException("Storage session identity or table changed");
                }
                return fresh;
            });
        }
        return session.client();
    }

    static CloudSession openSession(URI path, Configuration conf, long expires, RenewingKeys.Source source)
            throws IOException {
        try {
            return CloudSession.open(path, conf, expires, source);
        } catch (CloudSession.ExpiredDuringOpen expired) {
            // 冷启动可能耗尽短票剩余寿命。原客户端已经关闭，仅按原表绑定重取一次。
            var fresh = source.renew();
            String scheme = path.getScheme();
            var replacement = CloudSession.configuration(scheme, fresh);
            String key = RenewingKeys.regionKey(scheme);
            if (!conf.getRaw(key).equals(replacement.getRaw(key))) throw new IOException("Storage region changed");
            return CloudSession.open(path, replacement, CloudSession.expiry(fresh), source);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (session != null) session.close();
    }
}
