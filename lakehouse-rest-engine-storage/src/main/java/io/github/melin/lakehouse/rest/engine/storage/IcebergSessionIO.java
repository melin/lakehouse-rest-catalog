package io.github.melin.lakehouse.rest.engine.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.Path;
import org.apache.iceberg.hadoop.HadoopInputFile;
import org.apache.iceberg.hadoop.HadoopOutputFile;
import org.apache.iceberg.io.FileIO;
import org.apache.iceberg.io.InputFile;
import org.apache.iceberg.io.OutputFile;
import org.apache.iceberg.io.PositionOutputStream;
import org.apache.iceberg.io.SeekableInputStream;
import org.apache.iceberg.io.StorageCredential;
import org.apache.iceberg.io.SupportsStorageCredentials;
import org.apache.iceberg.rest.ErrorHandlers;
import org.apache.iceberg.rest.HTTPClient;
import org.apache.iceberg.rest.RESTUtil;
import org.apache.iceberg.rest.auth.AuthManagers;
import org.apache.iceberg.rest.responses.LoadCredentialsResponse;

/** 按表复用短期客户端。首次使用委派凭据，后续只回到同一目录的表级接口续票。 */
public final class IcebergSessionIO implements FileIO, SupportsStorageCredentials {
    private Map<String, String> properties = Map.of();
    private List<StorageCredential> credentials = List.of();
    private long refreshAt;
    private transient CloudSession current;
    private transient boolean closed;

    @Override
    public void initialize(Map<String, String> props) {
        properties = Map.copyOf(props);
    }

    @Override
    public Map<String, String> properties() {
        return properties;
    }

    @Override
    public synchronized void setCredentials(List<StorageCredential> supplied) {
        if (supplied.size() > 1) throw new IllegalArgumentException("Expected one table prefix");
        credentials = List.copyOf(supplied);
        current = null;
        if (!credentials.isEmpty()) refreshAt = refreshTime(CloudSession.expiry(credentials.get(0).config()));
    }

    @Override
    public synchronized List<StorageCredential> credentials() {
        return credentials;
    }

    private static long refreshTime(long expiry) {
        // 短票不能使用固定五分钟窗口，否则每次访问都会换票。
        return expiry - Math.min(300_000L, Math.max(1, expiry - System.currentTimeMillis()) / 3);
    }

    private StorageCredential renew(String prefix) throws IOException {
        String route = CloudSession.required(properties, "client.refresh-credentials-endpoint");
        if (!route.startsWith("/v1/") || !route.endsWith("/credentials") || route.contains("..")
                || route.contains("?") || route.contains("#") || route.contains("\\")) {
            throw new IOException("Invalid table refresh route");
        }
        try (var auth = AuthManagers.loadAuthManager("storage", properties);
             var client = HTTPClient.builder(properties).uri(CloudSession.required(properties, "uri"))
                     .withHeaders(RESTUtil.configHeaders(properties)).build();
             var session = auth.catalogSession(client, properties)) {
            var entries = client.withAuthSession(session).get(route.substring(1), LoadCredentialsResponse.class,
                    Map.of(), ErrorHandlers.defaultErrorHandler()).credentials();
            if (entries.size() != 1 || !prefix.equals(entries.get(0).prefix())) {
                throw new IOException("Unexpected refreshed storage prefix");
            }
            return StorageCredential.create(prefix, entries.get(0).config());
        }
    }

    private synchronized FileSystem storage(String location) {
        if (closed || credentials.isEmpty()) throw new IllegalStateException("No active delegated storage session");
        var entry = credentials.get(0);
        String prefix = entry.prefix();
        URI uri = URI.create(location);
        if (!location.startsWith(prefix.endsWith("/") ? prefix : prefix + "/")
                || !uri.normalize().equals(uri) || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !uri.getRawPath().equals(uri.getPath())) {
            throw new IllegalArgumentException("Location outside delegated storage prefix");
        }
        try {
            boolean refresh = System.currentTimeMillis() >= refreshAt;
            if (refresh) {
                entry = renew(prefix);
            } else if (current != null) {
                return current.client();
            }
            var conf = CloudSession.configuration(uri.getScheme(), entry.config());
            long expiry = CloudSession.expiry(entry.config());
            CloudSession next = CloudSession.open(uri, conf, expiry, () -> renew(prefix).config());
            // 全部校验成功后才发布新会话。失败时不回退，也不覆盖原刷新时刻。
            if (refresh) {
                refreshAt = refreshTime(expiry);
                credentials = List.of(entry);
            }
            current = next;
            return next.client();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override
    public InputFile newInputFile(String path) {
        // InputFile 本身可能被算子长期持有，必须在每次打开流时选择会话。
        return new InputFile() {
            private InputFile delegate() { return HadoopInputFile.fromLocation(path, storage(path)); }
            public long getLength() { return delegate().getLength(); }
            public SeekableInputStream newStream() { return delegate().newStream(); }
            public String location() { return path; }
            public boolean exists() { return delegate().exists(); }
        };
    }

    @Override
    public OutputFile newOutputFile(String path) {
        return new OutputFile() {
            private OutputFile delegate() { return HadoopOutputFile.fromLocation(path, storage(path)); }
            public PositionOutputStream create() { return delegate().create(); }
            public PositionOutputStream createOrOverwrite() { return delegate().createOrOverwrite(); }
            public String location() { return path; }
            public InputFile toInputFile() { return newInputFile(path); }
        };
    }

    @Override
    public void deleteFile(String path) {
        try {
            storage(path).delete(new Path(path), false);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        credentials = List.of();
        if (current != null) {
            try {
                current.close();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            } finally {
                current = null;
            }
        }
    }
}
