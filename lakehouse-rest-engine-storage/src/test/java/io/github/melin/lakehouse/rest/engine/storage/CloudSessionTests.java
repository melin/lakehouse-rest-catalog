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
import org.apache.iceberg.rest.credentials.ImmutableCredential;
import org.apache.iceberg.rest.responses.ImmutableLoadCredentialsResponse;
import org.apache.iceberg.rest.responses.LoadCredentialsResponseParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class CloudSessionTests {
    private static final URI BUCKET = URI.create("obs://warehouse");
    private static final String REGION = "obs.cn-north-4.myhuaweicloud.com";

    private static Map<String, String> options(String endpoint) {
        return Map.of("fs.obs.access.key", "id", "fs.obs.secret.key", "secret",
                "fs.obs.session.token", "new-token", "fs.obs.endpoint", endpoint,
                "lakehouse.session.expires-at-ms", Long.toString(System.currentTimeMillis() + 60_000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"obs", "cosn"})
    void refreshedInputCannotMoveToAnotherRegion(String scheme) throws Exception {
        boolean obs = scheme.equals("obs");
        String prefix = scheme + "://warehouse/orders";
        var original = obs ? options(REGION) : Map.of(
                "fs.cosn.userinfo.secretId", "id", "fs.cosn.userinfo.secretKey", "secret",
                "fs.cosn.userinfo.sessionToken", "token", "fs.cosn.bucket.region", "ap-guangzhou",
                "fs.cosn.upload.buffer", "non_direct_memory", "fs.cosn.upload.buffer.size", "33554432",
                "lakehouse.session.expires-at-ms", Long.toString(System.currentTimeMillis() + 60_000));
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new AtomicInteger();
        String route = "/v1/db/tables/orders/credentials";
        server.createContext(route, exchange -> {
            try (exchange) {
                var config = new java.util.HashMap<>(original);
                if (requests.incrementAndGet() == 1) {
                    if (obs) config.put("fs.obs.endpoint", "obs.cn-east-3.myhuaweicloud.com");
                    else config.put("fs.cosn.bucket.region", "ap-shanghai");
                }
                var entry = ImmutableCredential.builder().prefix(prefix).config(config).build();
                byte[] response = LoadCredentialsResponseParser.toJson(
                        ImmutableLoadCredentialsResponse.builder().addCredentials(entry).build())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        var opens = new AtomicInteger();
        CloudSession.FACTORY.set((uri, conf) -> {
            opens.incrementAndGet();
            throw new IOException("test client");
        });
        try (var io = new IcebergSessionIO()) {
            io.initialize(Map.of("uri", "http://127.0.0.1:" + server.getAddress().getPort(),
                    "client.refresh-credentials-endpoint", route));
            var expired = new java.util.HashMap<>(original);
            expired.put("lakehouse.session.expires-at-ms", "1");
            io.setCredentials(List.of(StorageCredential.create(prefix, expired)));
            var file = io.newInputFile(prefix + "/data");
            var denied = assertThrows(UncheckedIOException.class, file::newStream);
            assertEquals("Storage region changed", denied.getCause().getMessage());
            assertEquals(0, opens.get());
            var retry = assertThrows(UncheckedIOException.class, file::newStream);
            assertEquals("test client", retry.getCause().getMessage());
            assertEquals(1, opens.get());
            assertEquals(2, requests.get());
        } finally {
            CloudSession.FACTORY.remove();
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "denied", "moved", "expired"})
    void paimonColdStartRenewsOnlyOnce(String result) throws Exception {
        var opens = new AtomicInteger();
        var closes = new AtomicInteger();
        var renewals = new AtomicInteger();
        var initial = CloudSession.configuration("obs", options(REGION));
        long deadline = System.currentTimeMillis() + 500;
        CloudSession.FACTORY.set((uri, conf) -> {
            int attempt = opens.incrementAndGet();
            if (attempt == 1) {
                while (System.currentTimeMillis() <= deadline) java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
            }
            return new RawLocalFileSystem() {
                @Override public void close() { closes.incrementAndGet(); }
            };
        });
        try {
            RenewingKeys.Source source = () -> {
                assertEquals(1, renewals.incrementAndGet());
                assertEquals(1, closes.get());
                if (result.equals("denied")) throw new IOException("Denied");
                if (result.equals("expired")) return Map.of("lakehouse.session.expires-at-ms", "1");
                return options(result.equals("moved") ? "obs.cn-east-3.myhuaweicloud.com" : REGION);
            };
            if (result.equals("success")) {
                try (var session = PaimonSessionIO.openSession(BUCKET, initial, deadline, source)) {
                    assertNotNull(session.client());
                }
            } else {
                Class<? extends Exception> expected = result.equals("expired") ? IllegalStateException.class : IOException.class;
                assertThrows(expected, () -> PaimonSessionIO.openSession(BUCKET, initial, deadline, source));
            }
            assertEquals(1, renewals.get());
            assertEquals(result.equals("success") ? 2 : 1, opens.get());
            assertEquals(opens.get(), closes.get());
        } finally {
            CloudSession.FACTORY.remove();
        }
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
