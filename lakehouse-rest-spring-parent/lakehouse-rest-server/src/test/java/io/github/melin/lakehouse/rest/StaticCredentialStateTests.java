// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.AuditEventRepository;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.iceberg.service.IcebergCredentialService;
import io.github.melin.lakehouse.rest.lance.service.LanceCatalogSupport;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StorageFileIoFactory;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.dto.ManagementEnums.StorageType;
import io.github.melin.lakehouse.rest.dto.ConsoleDtos;
import io.github.melin.lakehouse.rest.service.ConsoleStorageProbeService;
import io.github.melin.lakehouse.rest.service.StorageCredentialManager;
import io.github.melin.lakehouse.rest.service.StorageRuntimePolicy;
import io.github.melin.lakehouse.rest.support.CredentialManagerType;
import io.github.melin.lakehouse.rest.support.StorageConfigs;
import io.github.melin.lakehouse.rest.support.VendedStorageCredential;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.mockito.Mockito;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:credential_state;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.auth.enabled=true",
        "lakehouse.rest.auth.tokens[0]=root",
        "lakehouse.rest.auth.tokens[1]=reader",
        "lakehouse.rest.authorization.service-admins[0]=root",
        "lakehouse.rest.event-listener.types[0]=db",
        "lakehouse.rest.storage.credential-secret-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class StaticCredentialStateTests {
    private static final String BASE = "/api/management/v1/catalogs";
    private static final String CATALOG = BASE + "/pause";
    private static final String STATE = CATALOG + "/credentials/state";
    private static final String TOKEN = "/v1/pause/databases/cred_db/tables/orders/token";
    private static final String STORAGE = """
            {"storageConfigInfo":{"storageType":"S3","allowedLocations":["s3://test-bucket/data/"],
            "region":"us-east-1","stsUnavailable":true,"accessKeyId":"test-key","secretAccessKey":"test-secret"}}
            """;

    @Autowired RestServerProperties properties;
    @Autowired ConsoleStorageProbeService probes;
    @Autowired MockMvc mvc;
    @Autowired CatalogRepository catalogs;
    @Autowired StorageCredentialCache cache;
    @Autowired StorageFileIoFactory files;
    @Autowired AuditEventRepository events;
    @Autowired IcebergCredentialService iceberg;
    @Autowired LanceCatalogSupport lance;

    @Test
    void pauseAndRestoreWithoutReplacingSecrets(@TempDir Path warehouse) throws Exception {
        // 先在本地落表，再替换为合成凭据，仅调用取票接口，避免任何云端读写。
        call(201, post(BASE).content("""
                {"catalog":{"type":"INTERNAL","name":"pause","storageConfigInfo":{
                "storageType":"FILE","allowedLocations":["%s"]}}}
                """.formatted(warehouse.toUri())));
        call(400, change(0, false));
        call(200, post("/v1/pause/databases").content("""
                {"name":"cred_db","options":{}}
                """));
        call(200, post("/v1/pause/databases/cred_db/tables").content("""
                {"identifier":{"database":"cred_db","object":"orders"},
                 "schema":{"fields":[{"id":0,"name":"id","type":"BIGINT NOT NULL"}],
                           "primaryKeys":["id"],"options":{"bucket":"1"}}}
                """));
        call(200, put(CATALOG).content(STORAGE));
        CatalogEntity old = stored();
        assertFalse(old.getStorageConfig().toString().contains("test-secret"));
        assertTrue(call(200, get(TOKEN)).contains("test-secret"));
        assertTrue(files.catalogOptionsFor(old, false).containsValue("test-secret"));
        String serverKey = StorageCredentialCache.catalogKey(StorageCredentialCache.scope(old),
                old.getStorageConfig(), false);
        cache.put(serverKey, ticket("old"), System.currentTimeMillis());
        assertTrue(cache.size() >= 2);
        call(403, change(1, false), "reader");
        call(400, put(STATE).content("{\"enabled\":false}"));
        call(409, change(0, false));
        assertTrue(call(200, change(1, false)).contains("\"staticCredentialsEnabled\":false"));
        assertEquals(0, cache.size());
        call(200, change(2, false));
        call(400, put(CATALOG).content(STORAGE));
        assertTrue(call(200, get("/api/console/v1/catalog-credential-sources")).contains("SUSPENDED"));
        call(403, get(TOKEN));
        CatalogEntity paused = stored();
        assertTrue(paused.isStaticCredentialsDisabled());
        assertThrows(ApiException.class, () -> probes.probe(new ConsoleDtos.StorageProbeRequest(
                StorageConfigs.withoutSecrets(paused.getStorageConfig()), "pause", null, false)));
        assertEquals(old.getStorageConfig(), paused.getStorageConfig());
        assertThrows(ApiException.class, () -> files.catalogOptionsFor(old, false));
        assertThrows(ApiException.class, () -> files.optionsFor(paused, "id", "s3://test-bucket/data/t"));
        TableEntity table = new TableEntity();
        table.setName("orders");
        assertThrows(ApiException.class, () -> iceberg.credentials(paused, table, List.of("cred_db")));
        assertNull(iceberg.delegated(paused, table, List.of("cred_db"), "vended-credentials"));
        assertThrows(ApiException.class, () -> lance.storageOptions(paused, "id", "s3://test-bucket/data/t",
                List.of("cred_db"), "orders", true));
        call(403, change(2, true), "reader");
        call(409, change(1, true));
        call(200, change(2, true));
        assertThrows(ApiException.class, () -> files.catalogOptionsFor(old, false));
        assertEquals(old.getStorageConfig(), stored().getStorageConfig());
        assertTrue(call(200, get(TOKEN)).contains("test-secret"));
        assertTrue(files.catalogOptionsFor(stored(), false).containsValue("test-secret"));

        var changes = events.findAll().stream().filter(e -> "pause".equals(e.getCatalog())
                && e.getType().startsWith("catalog.credentials.")).toList();
        assertEquals(2, changes.size());
        for (var event : changes) {
            boolean enabled = event.getType().equals("catalog.credentials.restored");
            assertEquals("pause", event.getCatalog());
            assertEquals("root", event.getPrincipal());
            assertEquals("state-" + enabled, event.getRequestId());
            assertEquals(Map.of("enabled", enabled, "previousEnabled", !enabled,
                    "entityVersion", enabled ? 3 : 2), event.getAttributes());
        }
        call(200, put(CATALOG).content(STORAGE.replace("test-secret", "rotated")));
        assertTrue(call(200, get(TOKEN)).contains("rotated"));
        call(200, put(CATALOG).content(STORAGE.replace(
                ",\"accessKeyId\":\"test-key\",\"secretAccessKey\":\"test-secret\"", "")));
        assertTrue(call(200, get(TOKEN)).contains("rotated"));
        call(200, put(CATALOG).content(STORAGE.replace("test-secret", "").replace("test-key", "")));
        call(400, change(6, false));
    }

    private static VendedStorageCredential ticket(String value) {
        return new VendedStorageCredential(Map.of("k", value), 3600L, StorageType.S3,
                VendedStorageCredential.SOURCE_STS_SESSION, "s3-token", System.currentTimeMillis() + 3600000L);
    }

    @Test
    void independentCacheRejectsOldAndInflightTickets() throws Exception {
        call(201, post(BASE).content(STORAGE.replace("{\"storageConfigInfo\":",
                "{\"catalog\":{\"name\":\"peer\",\"storageConfigInfo\":") + "}"));
        String state = BASE + "/peer/credentials/state";
        CatalogEntity old = catalogs.findByPrefix("peer").orElseThrow();
        StorageCredentialManager manager = Mockito.mock(StorageCredentialManager.class);
        Mockito.when(manager.type()).thenReturn(CredentialManagerType.DEFAULT);
        var peer = new StorageFileIoFactory(new StorageRuntimePolicy(properties, List.of(manager), catalogs),
                new StorageCredentialCache(properties));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Mockito.when(manager.vendForCatalog(Mockito.any(), Mockito.anyString(), Mockito.anyList(), Mockito.anyBoolean()))
                .thenReturn(ticket("before")).thenAnswer(invocation -> {
                    started.countDown();
                    assertTrue(release.await(15, TimeUnit.SECONDS));
                    return ticket("in-flight");
                }).thenReturn(ticket("after"));
        assertEquals("before", peer.catalogOptionsFor(old, false).get("k"));
        var loading = CompletableFuture.runAsync(() -> assertThrows(ApiException.class,
                () -> peer.catalogOptionsFor(old, true)));
        try {
            assertTrue(started.await(15, TimeUnit.SECONDS));
            call(200, put(state).content("{\"enabled\":false,\"currentEntityVersion\":0}"));
            assertThrows(ApiException.class, () -> peer.catalogOptionsFor(old, false));
            call(200, put(state).content("{\"enabled\":true,\"currentEntityVersion\":1}"));
        } finally {
            release.countDown();
        }
        loading.get(15, TimeUnit.SECONDS);
        var current = catalogs.findByPrefix("peer").orElseThrow();
        assertEquals("after", peer.catalogOptionsFor(current, false).get("k"));
        assertEquals("after", peer.catalogOptionsFor(current, true).get("k"));
        assertTrue(new StorageFileIoFactory(new StorageRuntimePolicy(properties, List.of(manager), catalogs),
                new StorageCredentialCache(properties)).catalogOptionsFor(current, false).containsValue("after"));
    }

    private CatalogEntity stored() {
        return catalogs.findByPrefix("pause").orElseThrow();
    }

    private MockHttpServletRequestBuilder change(int version, boolean enabled) {
        return put(STATE).header("X-Request-Id", "state-" + enabled).content("""
                {"enabled":%s,"currentEntityVersion":%d}
                """.formatted(enabled, version));
    }

    private String call(int status, MockHttpServletRequestBuilder request) throws Exception {
        return call(status, request, "root");
    }

    private String call(int status, MockHttpServletRequestBuilder request, String user) throws Exception {
        var result = mvc.perform(request.header("Authorization", "Bearer " + user)
                .contentType("application/json")).andReturn();
        var response = result.getResponse();
        String body = response.getContentAsString();
        assertEquals(status, response.getStatus(), body);
        if (result.getRequest().getRequestURI().startsWith(BASE)) {
            assertFalse(body.contains("test-key") || body.contains("test-secret") || body.contains("rotated"));
        }
        return body;
    }
}
