package io.github.melin.lakehouse.rest.engine.storage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.hadoop.fs.Path;
import org.apache.hadoop.fs.RawLocalFileSystem;
import org.apache.iceberg.io.StorageCredential;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class CloudSessionTests {
    private static final URI BUCKET = URI.create("obs://warehouse");
    private static final String REGION = "obs.cn-north-4.myhuaweicloud.com";

    private static Map<String, String> options(String endpoint) {
        return Map.of("fs.obs.access.key", "id", "fs.obs.secret.key", "secret",
                "fs.obs.session.token", "new-token", "fs.obs.endpoint", endpoint,
                "lakehouse.session.expires-at-ms", Long.toString(System.currentTimeMillis() + 60_000));
    }

    @Test
    void retireAfterLastStream(@TempDir java.nio.file.Path dir) throws Exception {
        var closes = new AtomicInteger();
        var local = new RawLocalFileSystem() {
            @Override
            public void close() throws IOException {
                closes.incrementAndGet();
                super.close();
            }
        };
        CloudSession.FACTORY.set((uri, conf) -> {
            local.initialize(dir.toUri(), conf);
            return local;
        });
        var keys = options(REGION);
        try (var session = CloudSession.open(BUCKET, CloudSession.configuration("obs", keys),
                CloudSession.expiry(keys), () -> keys)) {
            var fs = session.client();
            Path source = new Path(Files.write(dir.resolve("input"), new byte[]{42}).toUri());
            Path target = new Path(dir.resolve("output").toUri());
            assertThrows(IOException.class, () -> fs.open(target));
            try (var input = fs.open(source); var output = fs.create(target, false)) {
                session.close();
                assertThrows(IOException.class, () -> fs.open(source));
                output.write(input.read());
                input.close();
                input.close();
                assertEquals(0, closes.get());
            }
            assertArrayEquals(new byte[]{42}, Files.readAllBytes(dir.resolve("output")));
            assertEquals(1, closes.get());
        } finally {
            CloudSession.FACTORY.remove();
        }
        assertEquals(1, closes.get());
    }

    @Test
    void serializedClosedPlannerKeepsScopeButDropsTicket() throws Exception {
        var io = new IcebergSessionIO();
        io.initialize(Map.of("client.refresh-credentials-endpoint", "/wrong"));
        io.setCredentials(List.of(StorageCredential.create("obs://warehouse/orders", options(REGION))));
        io.close();
        String path = "obs://warehouse/orders/file.parquet";
        assertThrows(IllegalStateException.class, () -> io.newInputFile(path).newStream());
        var buffer = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(buffer)) {
            out.writeObject(io);
        }
        try (var in = new ObjectInputStream(new ByteArrayInputStream(buffer.toByteArray()));
             var task = (IcebergSessionIO) in.readObject()) {
            assertTrue(task.credentials().isEmpty());
            assertThrows(IllegalArgumentException.class,
                    () -> task.newInputFile("obs://warehouse/orders-other/file.parquet").newStream());
            var failure = assertThrows(UncheckedIOException.class, () -> task.newInputFile(path).newStream());
            assertEquals("Invalid table refresh route", failure.getCause().getMessage());
        }
    }

    @Test
    void failedRefreshCannotPublishOrFallBack() throws Exception {
        var calls = new AtomicInteger();
        var initial = CloudSession.configuration("obs", options(REGION));
        initial.set("fs.obs.session.token", "old-token");
        RenewingKeys.connect(BUCKET, initial, 0, () -> switch (calls.incrementAndGet()) {
            case 1 -> throw new IOException("Denied");
            case 2 -> options("obs.cn-east-3.myhuaweicloud.com");
            case 3 -> Map.of("lakehouse.session.expires-at-ms", "1");
            default -> options(REGION);
        }, (uri, conf) -> {
            var keys = RenewingKeys.current();
            assertThrows(UncheckedIOException.class, keys::get);
            assertThrows(UncheckedIOException.class, keys::get);
            assertThrows(IllegalStateException.class, keys::get);
            assertEquals("new-token", keys.get().token());
            assertSame(keys.get(), keys.get());
            assertEquals(4, calls.get());
            return null;
        });
    }
}
