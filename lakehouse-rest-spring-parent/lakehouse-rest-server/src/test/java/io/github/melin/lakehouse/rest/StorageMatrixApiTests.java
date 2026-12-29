package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.domain.entity.CatalogEntity;
import io.github.melin.lakehouse.rest.domain.entity.DatabaseEntity;
import io.github.melin.lakehouse.rest.domain.entity.TableEntity;
import io.github.melin.lakehouse.rest.domain.repo.DatabaseRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.iceberg.service.IcebergCredentialService;
import io.github.melin.lakehouse.rest.lance.service.LanceCatalogSupport;
import io.github.melin.lakehouse.rest.paimon.service.CredentialService;
import io.github.melin.lakehouse.rest.paimon.service.PaimonTicketAccess;
import io.github.melin.lakehouse.rest.paimon.service.TableLookup;
import io.github.melin.lakehouse.rest.service.AuthorizationService;
import io.github.melin.lakehouse.rest.service.CatalogCredentialSource;
import io.github.melin.lakehouse.rest.service.DataPolicyService;
import io.github.melin.lakehouse.rest.service.StorageCredentialCache;
import io.github.melin.lakehouse.rest.service.StorageFileIoFactory;
import io.github.melin.lakehouse.rest.service.StorageRuntimePolicy;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.LanceErrors;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.paimon.fs.Path;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** 真实目录、加密存储和下发器。用表定位桩代替远端建表，权限桩单独检查长期凭据授权。 */
@SpringBootTest(properties = {
        // 仅授权此测试使用的历史配置或隔离端点。
        "lakehouse.rest.storage.authentication.allow-legacy-identity-import=true",
        "lakehouse.rest.storage.authentication.allow-custom-endpoint=true",
        "lakehouse.rest.storage.authentication.allowed-endpoints=https://obs.example.invalid",
        "spring.datasource.url=jdbc:h2:mem:matrix;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.storage.credential-secret-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class StorageMatrixApiTests {
    @Autowired MockMvc mvc;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
    @Autowired StorageRuntimePolicy policy;
    @Autowired StorageFileIoFactory files;
    @Autowired RestServerProperties properties;
    @Autowired LanceCatalogSupport lance;
    private final List<String> namespace = List.of("db");

    private CatalogEntity create(String name, String format, String scheme, boolean keys) throws Exception {
        String storage = switch (scheme) {
            case "cosn" -> "\"storageType\":\"COS\",\"bucketRegion\":\"ap-guangzhou\"";
            case "obs" -> "\"storageType\":\"OBS\",\"endpoint\":\"obs.example.invalid\"";
            default -> "\"storageType\":\"FILE\"";
        };
        String pair = keys ? ",\"accessKeyId\":\"matrix-id\",\"secretAccessKey\":\"matrix-secret\"" : "";
        var response = mvc.perform(post("/api/management/v1/catalogs").contentType("application/json").content("""
                {"catalog":{"name":"%s","type":"INTERNAL","catalogFormat":"%s",
                 "storageConfigInfo":{%s,"allowedLocations":["%s://matrix-123456/warehouse"]%s}}}
                """.formatted(name, format, storage, scheme, pair))).andReturn().getResponse();
        assertEquals(201, response.getStatus(), response.getContentAsString());
        assertFalse(response.getContentAsString().contains("matrix-secret"));
        return catalogs.findByPrefix(name).orElseThrow();
    }

    /** 仅登记元数据，避免在本地测试时向真实存储写 schema 或 manifest。 */
    private void register(CatalogEntity catalog) {
        var database = new DatabaseEntity();
        database.setId("db-" + catalog.getId());
        database.setCatalogId(catalog.getId());
        database.setName("db");
        database.setLocation(catalog.getWarehouse());
        database.markCreated("test", System.currentTimeMillis());
        databases.saveAndFlush(database);
        var table = new TableEntity();
        table.setId("t-" + catalog.getId());
        table.setCatalogId(catalog.getId());
        table.setDatabaseId(database.getId());
        table.setTableType(catalog.getCatalogFormat());
        table.setName("t");
        table.setPath(catalog.getWarehouse() + "/t");
        table.markCreated("test", System.currentTimeMillis());
        tables.saveAndFlush(table);
    }

    private void checkHttp(CatalogEntity catalog, CatalogEntity ice, CatalogEntity lc, boolean hdfs)
            throws Exception {
        register(catalog);
        register(ice);
        register(lc);
        for (String endpoint : List.of("/v1/" + catalog.getPrefix() + "/databases/db/tables/t/token",
                "/v1/" + ice.getPrefix() + "/namespaces/db/tables/t/credentials")) {
            var response = mvc.perform(get(endpoint)).andReturn().getResponse();
            assertEquals(hdfs ? 501 : 200, response.getStatus(), response.getContentAsString());
            assertEquals(!hdfs, response.getContentAsString().contains("matrix-secret"));
            assertFalse(response.getContentAsString().contains("refresh-credentials-endpoint"));
        }
        String describe = "/lance/v1/table/" + lc.getPrefix() + "$db$t/describe";
        for (boolean vend : List.of(true, false)) {
            var response = mvc.perform(post(describe).param("vend_credentials", Boolean.toString(vend)))
                    .andReturn().getResponse();
            assertEquals(vend ? 406 : 200, response.getStatus(), response.getContentAsString());
            if (vend) {
                assertEquals(0, Json.readTree(response.getContentAsString()).get("code").asInt());
            }
            assertFalse(response.getContentAsString().contains("matrix-secret"));
        }
    }

    private static void unsupported(Executable action) {
        assertEquals(501, assertThrows(ApiException.class, action).getStatus());
    }

    @ParameterizedTest
    @ValueSource(strings = {"cosn", "obs", "hdfs"})
    void catalogAndProtocolMatrix(String scheme) throws Exception {
        boolean hdfs = scheme.equals("hdfs");
        var catalog = create("matrix-" + scheme, "PAIMON", scheme, !hdfs);
        var root = new Path(catalog.getWarehouse());
        var options = files.catalogOptionsFor(catalog, false);
        if (scheme.equals("obs")) {
            // 默认服务端未打包 OBS 原生 FileIO，不能把引擎侧的 Hadoop 插件当作服务端实现。
            assertTrue(assertThrows(IOException.class, () -> files.open(root, options))
                    .getMessage().contains("no FileIO implementation"));
        } else {
            try (var io = files.open(root, options)) {
                assertTrue(io.getClass().getName().contains(hdfs ? "HadoopFileIO" : "COSNPluginFileIO"));
            }
        }
        if (hdfs) {
            assertEquals(CatalogCredentialSource.Mode.LEGACY_ENV,
                    CatalogCredentialSource.ofStored(catalog.getStorageConfig(), properties).mode());
        }
        var ice = create("ice-" + scheme, "ICEBERG", scheme, !hdfs);
        var lc = create("lance-" + scheme, "LANCE", scheme, !hdfs);
        checkHttp(catalog, ice, lc, hdfs);
        String location = catalog.getWarehouse() + "/t";
        assertEquals(LanceErrors.Code.UNSUPPORTED, assertThrows(LanceErrors.LanceException.class,
                () -> lance.storageOptions(lc, "id", location, namespace, "t", true)).code());
        assertTrue(lance.storageOptions(lc, "id", location, namespace, "t", false).isEmpty());
        verifyProtocols(catalog, ice, location, !hdfs);
        if (!hdfs) {
            verifyProtocols(catalog, ice, "cos://matrix-123456/warehouse/t", false);
            verifyProtocols(create("env-" + scheme, "PAIMON", scheme, false),
                    create("env-ice-" + scheme, "ICEBERG", scheme, false), location, false);
        }
    }

    private void verifyProtocols(CatalogEntity catalog, CatalogEntity ice, String location, boolean relay) {
        var lookup = mock(TableLookup.class);
        TableEntity table = new TableEntity();
        table.setCatalogId(catalog.getId());
        table.setId("id");
        table.setName("t");
        table.setPath(location);
        // checkHttp 已验证真实库。路径矩阵使用本次传入的路径，不能回读同名测试表的正常路径。
        var targets = mock(CatalogRepository.class);
        when(targets.findPaimonCredentialTarget(catalog.getPrefix(), "db", "t"))
                .thenReturn(java.util.Optional.of(new CatalogRepository.CredentialTarget(catalog, table.getId(), location)));
        var auth = mock(AuthorizationService.class);
        var data = mock(DataPolicyService.class);
        var cache = new StorageCredentialCache(properties);
        var access = new PaimonTicketAccess(lookup, targets, auth, data);
        var paimon = new CredentialService(lookup, access, policy, cache, auth, data);
        var iceberg = new IcebergCredentialService(policy, cache, auth, data);
        if (!relay) {
            unsupported(() -> paimon.token(catalog.getPrefix(), "db", "t"));
            unsupported(() -> iceberg.credentials(ice, table, namespace));
            assertNull(iceberg.delegated(ice, table, namespace, "vended-credentials"));
            assertEquals(0, cache.size());
            return;
        }
        Map<String, String> expected = location.startsWith("cosn:")
                ? Map.of("fs.cosn.userinfo.secretId", "matrix-id", "fs.cosn.userinfo.secretKey", "matrix-secret",
                        "fs.cosn.useHttps", "true", "fs.cosn.bucket.region", "ap-guangzhou")
                : Map.of("fs.obs.access.key", "matrix-id", "fs.obs.secret.key", "matrix-secret",
                        "fs.obs.endpoint", "obs.example.invalid");
        assertEquals(expected, paimon.token(catalog.getPrefix(), "db", "t").token());
        assertEquals(expected, iceberg.credentials(ice, table, namespace).storageCredentials().get(0).config());
        assertNull(iceberg.delegated(ice, table, namespace, "vended-credentials"));
        when(auth.allows(any(), any(), any(), any(), any())).thenReturn(true);
        var delegated = iceberg.delegated(ice, table, namespace, "vended-credentials");
        assertFalse(delegated.refreshable());
        assertEquals(expected, delegated.credentials().get(0).config());
        // 缓存命中仍须核验 USE_SECRET。
        doThrow(ApiException.forbidden("USE_SECRET")).when(auth)
                .require(any(), any(), any(), any(), eq(Access.USE_SECRET), anyString());
        assertEquals(403, assertThrows(ApiException.class,
                () -> paimon.token(catalog.getPrefix(), "db", "t")).getStatus());
        assertEquals(403, assertThrows(ApiException.class,
                () -> iceberg.credentials(ice, table, namespace)).getStatus());
    }
}
