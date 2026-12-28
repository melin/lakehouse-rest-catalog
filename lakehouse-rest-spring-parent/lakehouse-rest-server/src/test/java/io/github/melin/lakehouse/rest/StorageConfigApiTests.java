package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * {@code storageConfigInfo} 每种存储类型的 HTTP 层验收。
 *
 * <p>为什么单独一层：DTO 层的测试（{@code StorageConfigDtosTests}）只能证明
 * 「JSON 与 Java 模型对得上」，证明不了「服务端真的按类型校验、真的把配置存下来、
 * 真的用它推导仓库位置」。这里走完整链路，重点验三件事：
 *
 * <ol>
 *   <li>每种 {@code storageType} 各自能建、能读、能改，类型专属字段不丢也不串；
 *   <li>按类型校验生效——{@code AZURE} 缺 {@code tenantId} 应当被拒，而不是静默写成半份配置；
 *   <li>存储位置真的传导到数据面——改过 {@code allowedLocations} 之后，
 *       该 catalog 下新建的库位于新位置之下。
 * </ol>
 *
 * <p>第三点是这一层最不可替代的部分：管理面与 catalog 面共用同一个 catalog 对象，
 * 只有把两边串起来跑才能发现「配置存对了但仓库没跟着变」这类断链。
 *
 * <p>{@code test} profile 把数据源换成内存 H2，本类不依赖外部服务。
 *
 * <p><b>单独配一把加密密钥的理由。</b>共享的 {@code test} profile 刻意把
 * {@code lakehouse.rest.storage.credential-secret-key} 留空（{@code StaticCredentialDisabledApiTests}
 * 靠这个状态验证「没密钥就不许存静态凭据」）。而 v3 之后 {@code roleArn} 必须带着一对签名用的
 * AK/SK 才合法，存这一对钥匙需要密钥——所以本类显式给一把。
 */
@SpringBootTest(properties = {
        // 仅授权此测试使用的历史配置或隔离端点。
        "lakehouse.rest.storage.authentication.allow-legacy-identity-import=true",
        "lakehouse.rest.storage.authentication.allow-http-endpoint=true",
        "lakehouse.rest.storage.authentication.allow-custom-endpoint=true",
        "lakehouse.rest.storage.authentication.allowed-sts-endpoints=https://sts.example.com:1234",
        "lakehouse.rest.storage.authentication.allowed-endpoints=https://s3.example.com:1234,https://sts.example.com:1234,https://s3.internal.example.com:1234"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestPropertySource(properties =
        "lakehouse.rest.storage.credential-secret-key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")
class StorageConfigApiTests {

    private static final String M = "/api/management/v1";

    @Autowired
    private MockMvc mockMvc;

    private final JsonMapper mapper = JsonMapper.builder().build();

    /** 本类建过的 catalog，用例结束后逐个删除，避免污染共享的 Spring 上下文。 */
    private final List<String> created = new ArrayList<>();

    @AfterEach
    void deleteCreatedCatalogs() throws Exception {
        for (String name : created) {
            call(204, delete(M + "/catalogs/" + name));
        }
        created.clear();
    }

    private JsonNode call(int expected, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        String body = result.getResponse().getContentAsString();
        assertEquals(expected, result.getResponse().getStatus(),
                () -> "unexpected status, body=" + body);
        return body == null || body.isBlank()
                ? JsonNodeFactory.instance.objectNode()
                : mapper.readTree(body);
    }

    private JsonNode json(int expected, String method, String path, String body) throws Exception {
        MockHttpServletRequestBuilder request = switch (method) {
            case "GET" -> get(path);
            case "DELETE" -> delete(path);
            case "POST" -> post(path);
            case "PUT" -> put(path);
            default -> throw new IllegalArgumentException(method);
        };
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return call(expected, request);
    }

    /** 建一个 catalog 并登记以便清理。 */
    private JsonNode createCatalog(String name, String storageConfigInfo) throws Exception {
        created.add(name);
        return json(201, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"%s","properties":{"owner":"qa"},
                 "storageConfigInfo":%s}}
                """.formatted(name, storageConfigInfo));
    }

    /** 列出字符串数组字段，省去每条断言都写一遍类型工厂。 */
    private List<String> strings(JsonNode node) {
        return mapper.convertValue(node,
                mapper.getTypeFactory().constructCollectionType(List.class, String.class));
    }

    // ------------------------------------------------------------------ 各类型各自往返

    @Test
    void explicitMethodRequiresCompleteMatchingCredentials() throws Exception {
        String draft = """
                {"catalog":{"type":"INTERNAL","name":"auth-invalid",
                "storageConfigInfo":{"storageType":"S3","storageVendor":"AWS","authMethod":"ACCESS_KEY",
                "region":"us-east-1","allowedLocations":["s3://warehouse/team/"]}}}
                """;
        json(400, "POST", M + "/catalogs", draft);
        json(400, "POST", M + "/catalogs", draft.replace("ACCESS_KEY", "ASSUME_ROLE"));
        json(400, "POST", M + "/catalogs", draft.replace("ACCESS_KEY", "UNKNOWN"));
    }

    @Test
    void revokedEndpointBlocksPropertyOnlyUpdates(
            @Autowired io.github.melin.lakehouse.rest.config.RestServerProperties properties) throws Exception {
        var created = createCatalog("change-guard", """
                {"storageType":"S3","allowedLocations":["s3://bucket/warehouse/"],
                 "region":"us-east-1","endpoint":"https://s3.example.com:1234"}
                """);
        var rules = properties.getStorage().getAuthentication();
        var allowed = rules.getAllowedEndpoints();
        try {
            rules.setAllowedEndpoints(List.of());
            json(400, "PUT", M + "/catalogs/change-guard", "{\"properties\":{\"owner\":\"new\"}}");
            var current = json(200, "GET", M + "/catalogs/change-guard", null);
            assertEquals(created.get("entityVersion"), current.get("entityVersion"));
            assertEquals("qa", current.get("properties").get("owner").asString());
        } finally {
            rules.setAllowedEndpoints(allowed);
        }
    }

    @Test
    void explicitAuthRoundTripAndSecretMasking() throws Exception {
        var result = createCatalog("auth-roundtrip", """
                {"storageType":"S3","storageVendor":"AWS","authMethod":"ACCESS_KEY",
                 "region":"us-east-1","allowedLocations":["s3://warehouse/team/"],
                 "accessKeyId":"test-id","secretAccessKey":"dummy-value"}
                """);
        var stored = json(200, "GET", M + "/catalogs/auth-roundtrip", null).get("storageConfigInfo");
        assertEquals("AWS", stored.get("storageVendor").asString());
        assertEquals("ACCESS_KEY", stored.get("authMethod").asString());
        assertEquals("******", stored.get("accessKeyId").asString());
        assertFalse(stored.has("secretAccessKey"));
        assertFalse(result.toString().contains("dummy-value"));
    }

    @Test
    void s3CatalogKeepsEveryS3SpecificField() throws Exception {
        JsonNode created = createCatalog("s3-catalog", """
                {"storageType":"S3",
                 "allowedLocations":["s3://analytics-bucket/warehouse/"],
                 "roleArn":"arn:aws:iam::123456789001:role/polaris-s3",
                 "accessKeyId":"AKIAEXAMPLE","secretAccessKey":"s3cr3t",
                 "externalId":"external-id-1234",
                 "userArn":"arn:aws:iam::123456789001:user/polaris",
                 "region":"ap-east-1",
                 "endpoint":"https://s3.example.com:1234",
                 "stsEndpoint":"https://sts.example.com:1234",
                 "endpointInternal":"https://s3.internal.example.com:1234",
                 "pathStyleAccess":true,
                 "stsUnavailable":false,
                 "kmsUnavailable":false,
                 "encryptionKeys":["arn:aws:kms:ap-east-1:123456789001:key/enc"],
                 "decryptionKeys":["arn:aws:kms:ap-east-1:123456789001:key/dec"]}
                """);

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("S3", storage.get("storageType").asString());
        assertEquals("arn:aws:iam::123456789001:role/polaris-s3", storage.get("roleArn").asString());
        // 签名用的那对钥匙不回显：id 打码成 ******、密钥整存整取不出现在响应里
        assertEquals("******", storage.get("accessKeyId").asString(), storage.toString());
        assertFalse(created.toString().contains("s3cr3t"), "响应里不该残留密钥: " + created);
        assertEquals("external-id-1234", storage.get("externalId").asString());
        assertEquals("arn:aws:iam::123456789001:user/polaris", storage.get("userArn").asString());
        assertEquals("ap-east-1", storage.get("region").asString());
        assertEquals("https://s3.example.com:1234", storage.get("endpoint").asString());
        assertEquals("https://sts.example.com:1234", storage.get("stsEndpoint").asString());
        assertEquals("https://s3.internal.example.com:1234", storage.get("endpointInternal").asString());
        assertTrue(storage.get("pathStyleAccess").asBoolean());
        assertFalse(storage.get("stsUnavailable").asBoolean());
        assertFalse(storage.get("kmsUnavailable").asBoolean());
        assertEquals(List.of("arn:aws:kms:ap-east-1:123456789001:key/enc"),
                strings(storage.get("encryptionKeys")));
        assertEquals(List.of("arn:aws:kms:ap-east-1:123456789001:key/dec"),
                strings(storage.get("decryptionKeys")));

        // 重新读取：字段必须真的落库了，而不只是回显请求
        JsonNode fetched = json(200, "GET", M + "/catalogs/s3-catalog", null);
        assertEquals("arn:aws:iam::123456789001:role/polaris-s3",
                fetched.get("storageConfigInfo").get("roleArn").asString());
        assertEquals("https://s3.internal.example.com:1234",
                fetched.get("storageConfigInfo").get("endpointInternal").asString());

        // 非 S3 字段不应出现
        assertFalse(fetched.get("storageConfigInfo").has("tenantId"));
        assertFalse(fetched.get("storageConfigInfo").has("gcsServiceAccount"));
    }

    @Test
    void azureCatalogKeepsItsOwnFields() throws Exception {
        JsonNode created = createCatalog("azure-catalog", """
                {"storageType":"AZURE",
                 "allowedLocations":["abfss://container@account.blob.core.windows.net/warehouse/"],
                 "tenantId":"72f988bf-86f1-41af-91ab-2d7cd011db47",
                 "multiTenantAppName":"polaris-multitenant",
                 "consentUrl":"https://login.microsoftonline.com/tenant/adminconsent",
                 "hierarchical":true}
                """);

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("AZURE", storage.get("storageType").asString());
        assertEquals("72f988bf-86f1-41af-91ab-2d7cd011db47", storage.get("tenantId").asString());
        assertEquals("polaris-multitenant", storage.get("multiTenantAppName").asString());
        assertEquals("https://login.microsoftonline.com/tenant/adminconsent",
                storage.get("consentUrl").asString());
        assertTrue(storage.get("hierarchical").asBoolean());
        assertFalse(storage.has("roleArn"), "Azure 配置不应带出 S3 字段");
    }

    @Test
    void gcsCatalogKeepsServiceAccount() throws Exception {
        String serviceAccount = "{\"type\":\"service_account\",\"project_id\":\"demo\"}";
        JsonNode created = createCatalog("gcs-catalog", """
                {"storageType":"GCS",
                 "allowedLocations":["gs://demo-lake/warehouse/"],
                 "gcsServiceAccount":%s}
                """.formatted(mapper.writeValueAsString(serviceAccount)));

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("GCS", storage.get("storageType").asString());
        assertEquals(serviceAccount, storage.get("gcsServiceAccount").asString());
        assertEquals(List.of("gs://demo-lake/warehouse/"), strings(storage.get("allowedLocations")));
        assertFalse(storage.has("tenantId"));
    }

    @Test
    void fileCatalogCarriesNoProviderFields() throws Exception {
        JsonNode created = createCatalog("file-catalog", """
                {"storageType":"FILE","allowedLocations":["file:///tmp/storage-config-wh"]}
                """);

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("FILE", storage.get("storageType").asString());
        assertEquals(List.of("file:///tmp/storage-config-wh"), strings(storage.get("allowedLocations")));
        assertFalse(storage.has("roleArn"), "FILE 配置不应带出 S3 字段: " + storage);
        assertFalse(storage.has("tenantId"), "FILE 配置不应带出 Azure 字段: " + storage);
        assertFalse(storage.has("gcsServiceAccount"), "FILE 配置不应带出 GCS 字段: " + storage);
    }

    /**
     * OBS / OSS 两个扩展类型的往返，并把「换存储类型」也放在这里验。
     *
     * <p>合并成一条是因为两者的字段高度相似（都只有 {@code endpoint} 一项定位），
     * 「换了类型但端点没跟着换」这类错误在单类型往返里看不出来。
     */
    @Test
    void obsAndOssCatalogsKeepTheirEndpointAcrossUpdates() throws Exception {
        JsonNode created = createCatalog("obs-catalog", """
                {"storageType":"OBS",
                 "allowedLocations":["obs://analytics-bucket/warehouse/"],
                 "endpoint":"obs.cn-north-4.myhuaweicloud.com"}
                """);
        int version = created.get("entityVersion").asInt();

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("OBS", storage.get("storageType").asString());
        assertEquals("obs.cn-north-4.myhuaweicloud.com", storage.get("endpoint").asString());
        assertEquals(List.of("obs://analytics-bucket/warehouse/"), strings(storage.get("allowedLocations")));
        assertFalse(storage.has("accessKeyId"), "OBS 配置不应带出 OSS 字段: " + storage);
        assertFalse(storage.has("roleArn"), "OBS 配置不应带出 S3 字段: " + storage);

        // 换成 OSS：类型、端点、位置三者一起换
        JsonNode updated = json(200, "PUT", M + "/catalogs/obs-catalog", """
                {"currentEntityVersion":%d,
                 "storageConfigInfo":{"storageType":"OSS",
                                      "allowedLocations":["oss://analytics-bucket/warehouse/"],
                                      "endpoint":"oss-cn-hangzhou.aliyuncs.com"}}
                """.formatted(version));

        JsonNode after = updated.get("storageConfigInfo");
        assertEquals("OSS", after.get("storageType").asString());
        assertEquals("oss-cn-hangzhou.aliyuncs.com", after.get("endpoint").asString());
        assertEquals("oss://analytics-bucket/warehouse/", strings(after.get("allowedLocations")).get(0));
        assertFalse(after.has("roleArn"), "换类型后不该混入 S3 字段: " + after);
    }

    /**
     * COS 的往返：三个定位字段（端点、地域、appId）与一个开关（`useHttps`）都要活下来。
     *
     * <p>单独一条而不是并进 OBS / OSS 那条，是因为它的字段集合不同：
     * OBS 与 OSS 只有 {@code endpoint} 一项定位，COS 有四项，且 {@code useHttps} 是唯一一个
     * **布尔**——布尔字段最容易在「省略即默认」这条路上丢（缺省序列化时被吞掉，
     * 读回来变成 {@code null}，再下发时就成了 COSN 自己的缺省值 false，即明文）。
     * 这里显式给 {@code false} 并断言读回也是 {@code false}，钉住的是「值能往返」，
     * 「服务端默认是 true」由 {@code StorageCredentialResolutionTests} 那条覆盖。
     */
    @Test
    void cosCatalogKeepsRegionAppIdAndHttpsFlag() throws Exception {
        JsonNode created = createCatalog("cos-catalog", """
                {"storageType":"COS",
                 "allowedLocations":["cosn://analytics-1250000000/warehouse/"],
                 "endpoint":"cos.ap-guangzhou.myqcloud.com",
                 "bucketRegion":"ap-guangzhou",
                 "appId":"1250000000",
                 "useHttps":false}
                """);

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("COS", storage.get("storageType").asString());
        assertEquals("cos.ap-guangzhou.myqcloud.com", storage.get("endpoint").asString());
        assertEquals("ap-guangzhou", storage.get("bucketRegion").asString());
        assertEquals("1250000000", storage.get("appId").asString());
        assertFalse(storage.get("useHttps").asBoolean(true), "useHttps=false 必须原样读回: " + storage);
        assertEquals(List.of("cosn://analytics-1250000000/warehouse/"),
                strings(storage.get("allowedLocations")));
        // 不带上别家的字段：COS 没有 roleArn，也没有任何临时凭据字段
        assertFalse(storage.has("roleArn"), "COS 配置不应带出 S3 字段: " + storage);
        assertFalse(storage.has("sessionToken"), "COS 没有临时凭据字段: " + storage);

        // 读一次（走 GET 而不是建时的回显），确认落库后仍然完整
        JsonNode fetched = json(200, "GET", M + "/catalogs/cos-catalog", null);
        JsonNode reread = fetched.get("storageConfigInfo");
        assertEquals("ap-guangzhou", reread.get("bucketRegion").asString());
        assertEquals("1250000000", reread.get("appId").asString());
    }

    /**
     * {@code appId} 与桶名后缀对不上时必须拒。
     *
     * <p>放行的代价很隐蔽：COS 的桶名就是 {@code <bucket>-<appid>}，appId 填错时
     * 访问的是一个不存在的桶，COS 回 404，引擎把它说成「文件不存在」，
     * 排查的人会先去怀疑路径或密钥，而不是这串数字。
     */
    @Test
    void cosAppIdMustMatchTheBucketNameSuffix() throws Exception {
        JsonNode error = json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"cos-bad","properties":{},
                 "storageConfigInfo":{"storageType":"COS",
                                      "allowedLocations":["cosn://analytics-1250000000/warehouse/"],
                                      "appId":"9999999999"}}}
                """);
        assertEquals(400, error.get("code").asInt());
        String message = error.get("message").asString();
        assertTrue(message.contains("9999999999"), "错误信息应点出 appId，实际: " + message);
        assertTrue(message.contains("analytics-1250000000"), "错误信息应点出桶名，实际: " + message);
    }

    // ------------------------------------------------------------------ 按类型校验

    /** {@code tenantId} 是规格里唯一一处 {@code required}，缺了必须拒。 */
    @Test
    void azureWithoutTenantIdIsRejected() throws Exception {
        JsonNode error = json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"azure-bad","properties":{},
                 "storageConfigInfo":{"storageType":"AZURE","allowedLocations":["abfss://c@a/"]}}}
                """);
        assertEquals(400, error.get("code").asInt());
        assertTrue(error.get("message").asString().contains("tenantId"),
                "错误信息应指出缺的是 tenantId，实际: " + error);
    }

    @Test
    void blankAllowedLocationIsRejected() throws Exception {
        JsonNode error = json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"blank-loc","properties":{},
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/ok","   "]}}}
                """);
        assertEquals(400, error.get("code").asInt());
        assertTrue(error.get("message").asString().contains("allowedLocations"),
                "错误信息应指出是 allowedLocations，实际: " + error);
    }

    /**
     * 规格里 {@code storageType} 是必填。缺了就不能猜——猜错会让配置落到完全不同的存储上。
     */
    @Test
    void missingStorageTypeIsRejected() throws Exception {
        json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"no-type","properties":{},
                 "storageConfigInfo":{"allowedLocations":["file:///tmp/wh"]}}}
                """);
    }

    @Test
    void unknownStorageTypeIsRejected() throws Exception {
        json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"hdfs-catalog","properties":{},
                 "storageConfigInfo":{"storageType":"HDFS","allowedLocations":["hdfs://nn/wh"]}}}
                """);
    }

    /**
     * 跨类型字段被忽略而不是报错。
     *
     * <p>这是有意的宽松：Spring Boot 默认关闭 {@code FAIL_ON_UNKNOWN_PROPERTIES}，
     * 全站都依赖这一点（请求体里带多余字段不会被拒）。为存储配置单独打开会变成
     * 「只有这个接口严格」的不一致行为。代价是拼错的字段名会被静默忽略，
     * 因此这里把它作为契约固定下来，避免以后被无意改成 400。
     */
    @Test
    void fieldsBelongingToAnotherStorageTypeAreIgnored() throws Exception {
        JsonNode created = createCatalog("mixed-catalog", """
                {"storageType":"FILE",
                 "allowedLocations":["file:///tmp/mixed-wh"],
                 "tenantId":"should-be-ignored",
                 "roleArn":"arn:aws:iam::1:role/ignored"}
                """);

        JsonNode storage = created.get("storageConfigInfo");
        assertEquals("FILE", storage.get("storageType").asString());
        assertFalse(storage.has("tenantId"), "FILE 不该接收 Azure 字段: " + storage);
        assertFalse(storage.has("roleArn"), "FILE 不该接收 S3 字段: " + storage);
    }

    // ------------------------------------------------------------------ 更新与数据面传导

    /**
     * 存储位置必须真的传导到数据面。
     *
     * <p>只断言「PUT 回显了新位置」是弱验证：投影列改了、仓库没改也能通过。
     * 因此这里在建库之后读它的 {@code location}——数据库位置由 catalog 的仓库推导，
     * 只有真的换了仓库才会落到新路径下。
     */
    @Test
    void switchingStorageMovesNewNamespacesToTheNewLocation() throws Exception {
        JsonNode created = createCatalog("move-catalog", """
                {"storageType":"FILE","allowedLocations":["file:///tmp/move-wh-a"]}
                """);
        int version = created.get("entityVersion").asInt();

        JsonNode before = json(200, "GET", "/v1/config?warehouse=move-catalog", null);
        assertEquals("file:///tmp/move-wh-a", before.get("defaults").get("warehouse").asString());

        json(200, "POST", "/v1/move-catalog/databases", "{\"name\":\"before_switch\",\"options\":{}}");
        JsonNode beforeDb = json(200, "GET", "/v1/move-catalog/databases/before_switch", null);
        assertEquals("file:///tmp/move-wh-a/before_switch.db", beforeDb.get("location").asString());

        // 换成 S3 存储：位置与类型应当一起变
        JsonNode updated = json(200, "PUT", M + "/catalogs/move-catalog", """
                {"currentEntityVersion":%d,
                 "storageConfigInfo":{"storageType":"S3",
                                      "allowedLocations":["s3://moved-bucket/warehouse/"],
                                      "region":"us-west-2"}}
                """.formatted(version));

        JsonNode storage = updated.get("storageConfigInfo");
        assertEquals("S3", storage.get("storageType").asString());
        assertEquals("us-west-2", storage.get("region").asString());
        assertEquals(version + 1, updated.get("entityVersion").asInt());

        JsonNode after = json(200, "GET", "/v1/config?warehouse=move-catalog", null);
        assertEquals("s3://moved-bucket/warehouse/", after.get("defaults").get("warehouse").asString());

        json(200, "POST", "/v1/move-catalog/databases", "{\"name\":\"after_switch\",\"options\":{}}");
        JsonNode afterDb = json(200, "GET", "/v1/move-catalog/databases/after_switch", null);
        assertEquals("s3://moved-bucket/warehouse/after_switch.db", afterDb.get("location").asString());
    }

    /**
     * 同一类型内只改位置时，类型专属字段必须原样保留。
     *
     * <p>管理规格的 {@code PUT} 是**整体替换**：请求里没写 {@code roleArn}，
     * 语义上就是「置空」而不是「保持不变」。这里把这条语义固定下来，
     * 免得以后误以为它是 PATCH 而改错。
     */
    @Test
    void updatingStorageReplacesTheWholeConfiguration() throws Exception {
        JsonNode created = createCatalog("replace-catalog", """
                {"storageType":"S3",
                 "allowedLocations":["s3://bucket-a/warehouse/"],
                 "roleArn":"arn:aws:iam::1:role/r",
                  "accessKeyId":"AKIAEXAMPLE","secretAccessKey":"s3cr3t",
                  "region":"us-east-1"}
                """);
        int version = created.get("entityVersion").asInt();

        JsonNode updated = json(200, "PUT", M + "/catalogs/replace-catalog", """
                {"currentEntityVersion":%d,
                 "storageConfigInfo":{"storageType":"S3","allowedLocations":["s3://bucket-b/warehouse/"]}}
                """.formatted(version));

        JsonNode storage = updated.get("storageConfigInfo");
        assertEquals("s3://bucket-b/warehouse/", strings(storage.get("allowedLocations")).get(0));
        assertFalse(storage.has("roleArn"), "PUT 是整体替换，未给出的字段应被清空: " + storage);
        assertFalse(storage.has("region"), "PUT 是整体替换，未给出的字段应被清空: " + storage);
    }

    /**
     * v3：填了 {@code roleArn} 就必须同时给出能签名的一对 AK/SK。
     *
     * <p>那对钥匙的用途是 {@code sts:AssumeRole}——它是**服务端去扮演角色时出示的调用方身份**，
     * 不是转发给引擎的数据面凭据。少了它，签发那一步没有任何身份可用；而旧版本在这里是
     * 静默降级：catalog 建得出来，直到第一次取票才失败，现象落在存储的认证错误上。
     *
     * <p><b>反向必须放行。</b>只有钥匙没有角色是合法配置（转发档），别顺手把「两个都没有」
     * 也当成错误——本地文件系统、以及「先用进程身份跑起来」的部署都长这样。
     */
    @Test
    void roleArnWithoutSigningKeysIsRejectedAndNamesTheMissingField() throws Exception {
        JsonNode rejected = json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"role-without-keys","properties":{},
                 "storageConfigInfo":{"storageType":"S3",
                                      "allowedLocations":["s3://bucket-a/warehouse/"],
                                      "roleArn":"arn:aws:iam::1:role/r"}}}
                """);
        String message = rejected.get("message").asString();
        assertTrue(message.contains("accessKeyId"), message);
        assertTrue(message.contains("secretAccessKey"), message);

        JsonNode forwarded = createCatalog("keys-without-role", """
                {"storageType":"S3",
                 "allowedLocations":["s3://bucket-b/warehouse/"],
                 "accessKeyId":"AKIAEXAMPLE","secretAccessKey":"s3cr3t"}
                """);
        assertFalse(forwarded.get("storageConfigInfo").has("roleArn"));

        JsonNode nothing = createCatalog("nothing-configured", """
                {"storageType":"S3",
                 "allowedLocations":["s3://bucket-c/warehouse/"]}
                """);
        assertFalse(nothing.get("storageConfigInfo").has("accessKeyId"));
    }

    /** 只改 properties 时不能把存储配置冲掉。 */
    @Test
    void updatingPropertiesLeavesStorageUntouched() throws Exception {
        JsonNode created = createCatalog("keep-storage-catalog", """
                {"storageType":"GCS","allowedLocations":["gs://keep-bucket/warehouse/"],
                 "gcsServiceAccount":"{\\"project_id\\":\\"demo\\"}"}
                """);
        int version = created.get("entityVersion").asInt();

        JsonNode updated = json(200, "PUT", M + "/catalogs/keep-storage-catalog",
                "{\"currentEntityVersion\":" + version + ",\"properties\":{\"tier\":\"gold\"}}");

        JsonNode storage = updated.get("storageConfigInfo");
        assertNotNull(storage);
        assertEquals("GCS", storage.get("storageType").asString());
        assertEquals("{\"project_id\":\"demo\"}", storage.get("gcsServiceAccount").asString());
        assertEquals("gs://keep-bucket/warehouse/", strings(storage.get("allowedLocations")).get(0));
        assertEquals("gold", updated.get("properties").get("tier").asString());
    }

    /**
     * 没给 {@code storageConfigInfo} 时退回 FILE + 默认仓库。
     *
     * <p>规格把 {@code storageConfigInfo} 声明为必填，但服务端刻意保持宽松：
     * 既有调用方（以及 catalog 面的自动登记）都不带这个字段。
     * 这里固定住该兼容行为，同时要求位置有个确定值——否则表路径会拼出空串。
     */
    @Test
    void omittedStorageConfigDefaultsToFileWithConfiguredWarehouse() throws Exception {
        created.add("no-storage-catalog");
        JsonNode createdCatalog = json(201, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"no-storage-catalog","properties":{}}}
                """);

        JsonNode storage = createdCatalog.get("storageConfigInfo");
        assertEquals("FILE", storage.get("storageType").asString());
        assertFalse(strings(storage.get("allowedLocations")).isEmpty(),
                "应补上默认仓库位置: " + storage);

        JsonNode config = json(200, "GET", "/v1/config?warehouse=no-storage-catalog", null);
        assertEquals(strings(storage.get("allowedLocations")).get(0),
                config.get("defaults").get("warehouse").asString());
    }

    /** 空 {@code allowedLocations} 同样要补默认仓库，不能留下建不了表的 catalog。 */
    @Test
    void emptyAllowedLocationsFallBackToConfiguredWarehouse() throws Exception {
        JsonNode created = createCatalog("empty-locations", """
                {"storageType":"FILE","allowedLocations":[]}
                """);

        List<String> locations = strings(created.get("storageConfigInfo").get("allowedLocations"));
        assertEquals(1, locations.size(), "应补一条默认位置: " + created);
        assertFalse(locations.get(0).isBlank());
    }
}
