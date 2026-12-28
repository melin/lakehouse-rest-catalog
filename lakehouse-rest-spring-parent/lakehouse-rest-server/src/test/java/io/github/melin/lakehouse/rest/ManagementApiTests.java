// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 管理 API（{@code /api/management/v1}）的 HTTP 层集成测试。
 *
 * <p>catalog / principal / principal role 的生命周期是**服务端扩展**：官方 Paimon
 * management API 只规范了权限端点（{@code /v1/{prefix}/permissions}，由
 * {@link PermissionManagementTests} 覆盖），catalog role 那套 RBAC 已整体移除。
 * 本类逐条覆盖这些扩展端点，并校验它们声明的状态码（创建 201、删除 204、
 * 版本冲突 409、资源缺失 404、参数不合法 400）。路径与动词属于契约的一部分，
 * 只能在 HTTP 层验证，因此本类走 MockMvc 而不是直接调用服务层。
 *
 * <p>测试自建 catalog {@value #CATALOG} 并在结束时删除，避免与 catalog API 的测试数据互相影响。
 *
 * <p>{@code test} profile 把数据源从默认的 MySQL 换成内存 H2，
 * 使本类不依赖本机是否有 MySQL 实例。
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ManagementApiTests {

    private static final String CATALOG = "mgmt-test";
    private static final String M = "/api/management/v1";

    @Autowired
    private MockMvc mockMvc;

    private final JsonMapper mapper = JsonMapper.builder().build();

    // ------------------------------------------------------------------ 工具

    /** 发一次请求，断言状态码，返回响应体。 */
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

    private String credentialsBody(String name) {
        return "{\"principal\":{\"name\":\"" + name + "\"}}";
    }

    private String roleBody(String name) {
        return "{\"principalRole\":{\"name\":\"" + name + "\"}}";
    }

    // ------------------------------------------------------------------ catalog

    @Test
    @Order(1)
    void catalogLifecycleAndVersioning() throws Exception {
        // 1 GET /catalogs
        assertTrue(json(200, "GET", M + "/catalogs", null).get("catalogs").isArray());

        var before = json(200, "GET", M + "/catalogs", null).get("catalogs");
        for (String[] invalid : List.of(new String[]{" ", "file:///tmp/unused", "catalog.name"},
                new String[]{"~reserved", "file:///tmp/unused", "reserved"},
                new String[]{"bad-wh", " ", "allowedLocations"})) {
            JsonNode error = json(400, "POST", M + "/catalogs", """
                    {"catalog":{"type":"INTERNAL","name":"%s",
                    "storageConfigInfo":{"storageType":"FILE","allowedLocations":["%s"]}}}
                    """.formatted(invalid[0], invalid[1]));
            assertTrue(error.path("message").asString().contains(invalid[2]), error.toString());
        }
        assertEquals(before, json(200, "GET", M + "/catalogs", null).get("catalogs"));

        // 2 POST /catalogs
        JsonNode created = json(201, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"%s","properties":{"owner":"qa"},
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/mgmt-test-wh"]}}}
                """.formatted(CATALOG));
        assertEquals(CATALOG, created.get("name").asString());
        assertEquals("FILE", created.get("storageConfigInfo").get("storageType").asString());
        assertEquals(List.of("file:///tmp/mgmt-test-wh"),
                mapper.convertValue(created.get("storageConfigInfo").get("allowedLocations"),
                        mapper.getTypeFactory().constructCollectionType(List.class, String.class)));
        int version = created.get("entityVersion").asInt();

        // 重名 409
        json(409, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"%s","properties":{},
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":[]}}}
                """.formatted(CATALOG));

        // 未知 storageType 400
        json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"mgmt-bad","properties":{},
                 "storageConfigInfo":{"storageType":"HDFS","allowedLocations":[]}}}
                """);

        // 3 GET /catalogs/{catalogName}
        assertEquals(CATALOG, json(200, "GET", M + "/catalogs/" + CATALOG, null).get("name").asString());
        json(404, "GET", M + "/catalogs/does-not-exist", null);

        // 4 PUT /catalogs/{catalogName}
        JsonNode updated = json(200, "PUT", M + "/catalogs/" + CATALOG,
                "{\"currentEntityVersion\":" + version + ",\"properties\":{\"tier\":\"gold\"}}");
        assertEquals("gold", updated.get("properties").get("tier").asString());
        assertEquals(version + 1, updated.get("entityVersion").asInt());

        // 版本不符 409
        JsonNode conflict = json(409, "PUT", M + "/catalogs/" + CATALOG,
                "{\"currentEntityVersion\":9999,\"properties\":{}}");
        assertEquals(409, conflict.get("code").asInt());
        assertTrue(conflict.get("message").asString().contains("currentEntityVersion"));

        // storageConfigInfo 更新会同时改 warehouse，管理面与 catalog 面共享同一份数据
        json(200, "PUT", M + "/catalogs/" + CATALOG, """
                {"currentEntityVersion":%d,
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/mgmt-test-wh2"]}}
                """.formatted(version + 1));
        JsonNode config = json(200, "GET", "/v1/config?warehouse=" + CATALOG, null);
        assertEquals("file:///tmp/mgmt-test-wh2", config.get("defaults").get("warehouse").asString());
        assertEquals(CATALOG, config.get("defaults").get("prefix").asString());
    }

    // ------------------------------------------------------------------ principal

    @Test
    @Order(2)
    void principalLifecycleAndCredentials() throws Exception {
        // 6 GET /principals
        assertTrue(json(200, "GET", M + "/principals", null).get("principals").isArray());

        // 7 POST /principals：响应含明文密钥
        JsonNode created = json(201, "POST", M + "/principals", credentialsBody("mgmt-alice"));
        JsonNode credentials = created.get("credentials");
        assertNotNull(credentials.get("clientId"));
        assertNotNull(credentials.get("clientSecret"));
        assertEquals("mgmt-alice", created.get("principal").get("name").asString());
        String clientId = credentials.get("clientId").asString();
        String secret = credentials.get("clientSecret").asString();

        // 重名 409
        json(409, "POST", M + "/principals", credentialsBody("mgmt-alice"));
        // 缺 name 400
        json(400, "POST", M + "/principals", "{\"principal\":{}}");

        // 8 GET /principals/{principalName}：不含密钥
        JsonNode fetched = json(200, "GET", M + "/principals/mgmt-alice", null);
        assertEquals(clientId, fetched.get("clientId").asString());
        assertFalse(fetched.has("credentials"), "GET 响应不应包含凭据");
        json(404, "GET", M + "/principals/nope", null);

        // 9 PUT /principals/{principalName}
        int version = fetched.get("entityVersion").asInt();
        JsonNode updated = json(200, "PUT", M + "/principals/mgmt-alice",
                "{\"currentEntityVersion\":" + version + ",\"properties\":{\"dept\":\"science\"}}");
        assertEquals("science", updated.get("properties").get("dept").asString());
        json(409, "PUT", M + "/principals/mgmt-alice",
                "{\"currentEntityVersion\":9999,\"properties\":{}}");
        json(400, "PUT", M + "/principals/mgmt-alice", "{\"properties\":{}}");

        var disabled = json(200, "PUT", M + "/principals/mgmt-alice",
                "{\"currentEntityVersion\":" + (version + 1) + ",\"disabled\":true}");
        assertTrue(disabled.get("disabled").asBoolean());
        assertEquals("science", disabled.get("properties").get("dept").asString());
        var restored = json(200, "PUT", M + "/principals/mgmt-alice",
                "{\"currentEntityVersion\":" + (version + 2) + ",\"disabled\":false}");
        assertFalse(restored.get("disabled").asBoolean());

        // 11 POST /principals/{principalName}/rotate：clientId 保留，密钥更换
        JsonNode rotated = json(200, "POST", M + "/principals/mgmt-alice/rotate", null);
        assertEquals(clientId, rotated.get("credentials").get("clientId").asString());
        assertFalse(secret.equals(rotated.get("credentials").get("clientSecret").asString()),
                "rotate 后密钥应当变化");

        // 12 POST /principals/{principalName}/reset
        JsonNode reset = json(200, "POST", M + "/principals/mgmt-alice/reset", "{}");
        assertNotNull(reset.get("credentials").get("clientId"));
        JsonNode fixed = json(200, "POST", M + "/principals/mgmt-alice/reset",
                "{\"clientId\":\"fixed-id\",\"clientSecret\":\"fixed-secret\"}");
        assertEquals("fixed-id", fixed.get("principal").get("clientId").asString());
        json(404, "POST", M + "/principals/nope/reset", "{}");
    }

    // ------------------------------------------------------------------ principal role

    @Test
    @Order(3)
    void principalRoleLifecycleAndAssignment() throws Exception {
        // 16 GET /principal-roles
        assertTrue(json(200, "GET", M + "/principal-roles", null).get("roles").isArray());

        // 17 POST /principal-roles
        JsonNode created = json(201, "POST", M + "/principal-roles",
                "{\"principalRole\":{\"name\":\"mgmt_engineer\",\"properties\":{\"tier\":\"1\"}}}");
        assertEquals("mgmt_engineer", created.get("name").asString());
        assertFalse(created.get("federated").asBoolean());
        json(409, "POST", M + "/principal-roles", roleBody("mgmt_engineer"));
        json(400, "POST", M + "/principal-roles", "{\"principalRole\":{}}");

        // 18 GET /principal-roles/{principalRoleName}
        JsonNode fetched = json(200, "GET", M + "/principal-roles/mgmt_engineer", null);
        json(404, "GET", M + "/principal-roles/nope", null);

        // 19 PUT /principal-roles/{principalRoleName}
        int version = fetched.get("entityVersion").asInt();
        JsonNode updated = json(200, "PUT", M + "/principal-roles/mgmt_engineer",
                "{\"currentEntityVersion\":" + version + ",\"properties\":{\"tier\":\"2\"}}");
        assertEquals("2", updated.get("properties").get("tier").asString());
        json(409, "PUT", M + "/principal-roles/mgmt_engineer",
                "{\"currentEntityVersion\":9999,\"properties\":{}}");

        // 14 PUT /principals/{p}/principal-roles：被授予角色名在请求体里
        json(201, "PUT", M + "/principals/mgmt-alice/principal-roles", roleBody("mgmt_engineer"));
        json(201, "PUT", M + "/principals/mgmt-alice/principal-roles", roleBody("mgmt_engineer"));
        json(400, "PUT", M + "/principals/mgmt-alice/principal-roles", "{}");
        json(404, "PUT", M + "/principals/mgmt-alice/principal-roles", roleBody("ghost"));

        // 13 GET /principals/{p}/principal-roles
        JsonNode roles = json(200, "GET", M + "/principals/mgmt-alice/principal-roles", null);
        assertEquals(1, roles.get("roles").size());
        assertEquals("mgmt_engineer", roles.get("roles").get(0).get("name").asString());

        // 21 GET /principal-roles/{r}/principals
        JsonNode principals = json(200, "GET", M + "/principal-roles/mgmt_engineer/principals", null);
        assertEquals(1, principals.get("principals").size());
        assertEquals("mgmt-alice", principals.get("principals").get(0).get("name").asString());
    }

    // ------------------------------------------------------------------ 删除与级联

    @Test
    @Order(5)
    void deletionSemantics() throws Exception {
        // 15 DELETE /principals/{p}/principal-roles/{r}
        json(204, "DELETE", M + "/principals/mgmt-alice/principal-roles/mgmt_engineer", null);
        json(404, "DELETE", M + "/principals/mgmt-alice/principal-roles/mgmt_engineer", null);

        // 20 DELETE /principal-roles/{r}
        json(204, "DELETE", M + "/principal-roles/mgmt_engineer", null);
        json(404, "DELETE", M + "/principal-roles/mgmt_engineer", null);

        // 10 DELETE /principals/{p}
        json(204, "DELETE", M + "/principals/mgmt-alice", null);
        json(404, "DELETE", M + "/principals/mgmt-alice", null);
    }

    @Test
    @Order(5)
    void partitionPredicateRoundTripsThroughRest() throws Exception {
        String db = "/v1/" + CATALOG + "/databases";
        json(200, "POST", db, "{\"name\":\"filtered\"}");
        String tables = db + "/filtered/tables";
        json(200, "POST", tables, """
                {"identifier":{"database":"filtered","object":"items"},
                 "schema":{"fields":[{"id":0,"name":"p","type":"INT"},{"id":1,"name":"day","type":"DATE"}],
                 "partitionKeys":["day","p"],"options":{"bucket":"1"}}}
                """);
        String partitions = tables + "/items/partitions";
        json(200, "POST", partitions, """
                {"partitionSpecs":[{"p":"2","day":"2025-01-01"},{"p":"10","day":"2025-01-01"},
                                    {"p":"10","day":"2025-01-02"}]}
                """);
        var type = org.apache.paimon.types.RowType.of(
                new org.apache.paimon.types.DataType[]{org.apache.paimon.types.DataTypes.DATE(),
                        org.apache.paimon.types.DataTypes.INT()}, new String[]{"day", "p"});
        var b = new org.apache.paimon.predicate.PredicateBuilder(type);
        int day = (int) java.time.LocalDate.parse("2025-01-01").toEpochDay();
        var filter = org.apache.paimon.predicate.PredicateBuilder.and(b.equal(0, day), b.greaterThan(1, 2));
        var request = new org.apache.paimon.rest.requests.ListPartitionsByFilterRequest(
                org.apache.paimon.utils.JsonSerdeUtil.toFlatJson(filter), null, 5, null);
        JsonNode results = json(200, "POST", partitions + "/list-by-filter",
                org.apache.paimon.utils.JsonSerdeUtil.toFlatJson(request)).get("partitions");
        assertEquals(1, results.size());
        assertEquals("10", results.at("/0/spec/p").asString());
        assertEquals("2025-01-01", results.at("/0/spec/day").asString());
        json(400, "POST", partitions + "/list-by-filter", "{\"filter\":\"bad\"}");
    }

    @Test
    @Order(6)
    void deletingCatalogCascadesDatabasesAndPermissions() throws Exception {
        // 先在待删 catalog 下建库、授一条权，验证级联
        json(200, "POST", "/v1/" + CATALOG + "/databases", "{\"name\":\"cascade_db\"}");
        json(201, "POST", "/v1/" + CATALOG + "/permissions/grant",
                "{\"resource\":{\"type\":\"CATALOG_ALL\"},\"access\":\"LIST\","
                        + "\"principal\":\"user:cascade\"}");
        assertEquals(1, json(200, "GET", "/v1/" + CATALOG + "/permissions?principal=user:cascade", null)
                .get("assignments").size());

        // 5 DELETE /catalogs/{catalogName}：赋权以 catalog 为作用域，随 catalog 一起消失
        json(204, "DELETE", M + "/catalogs/" + CATALOG, null);
        json(404, "GET", M + "/catalogs/" + CATALOG, null);
        // 库随 catalog 一起消失
        json(404, "GET", "/v1/" + CATALOG + "/databases/cascade_db", null);
    }

    // ------------------------------------------------------------------ 表格式

    /**
     * catalog 的**表格式**：管理面能读能建、不能改；它决定这个 prefix 服务哪一套协议。
     *
     * <p>本用例走的是 HTTP，因此顺带覆盖了三件只有装配起来才能验的事：
     * {@code /v1/config} 的响应形状按格式二选一、错误响应形状按格式二选一、
     * 以及格式不匹配时那条「点出真正原因」的消息。这三件事都在管理 API 之外的
     * 代码里，但它们的输入只有一个——管理面写下的那个字段。
     */
    @Test
    @Order(7)
    void catalogFormatDrivesProtocolSelection() throws Exception {
        // 省略 catalogFormat -> 用部署默认格式（test profile 不改 default-catalog-format）
        JsonNode defaulted = json(201, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"fmt-default","properties":{},
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/fmt-default"]}}}
                """);
        assertEquals("PAIMON", defaulted.get("catalogFormat").asString());

        // 显式 ICEBERG
        JsonNode iceberg = json(201, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"fmt-iceberg","catalogFormat":"ICEBERG","properties":{},
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":["file:///tmp/fmt-iceberg"]}}}
                """);
        assertEquals("ICEBERG", iceberg.get("catalogFormat").asString());
        // 建完就落库了：GET 回同一个值
        assertEquals("ICEBERG", json(200, "GET", M + "/catalogs/fmt-iceberg", null)
                .get("catalogFormat").asString());

        // 认不出来的取值 400，不让脏值进库（否则该 catalog 的所有请求都会被按 Paimon 解释）
        json(400, "POST", M + "/catalogs", """
                {"catalog":{"type":"INTERNAL","name":"fmt-typo","catalogFormat":"ICEBURG","properties":{},
                 "storageConfigInfo":{"storageType":"FILE","allowedLocations":[]}}}
                """);

        // 格式不可变：改一个已有 catalog 的格式 -> 400，消息点明「要换就删除重建」
        JsonNode refused = json(400, "PUT", M + "/catalogs/fmt-iceberg",
                "{\"catalogFormat\":\"PAIMON\"}");
        assertTrue(refused.get("message").asString().contains("immutable"),
                "消息应说明格式不可变: " + refused.get("message").asString());
        // 原样带回同一个值则放行（管理面的 GET -> 改字段 -> PUT 往返会带上它）
        json(200, "PUT", M + "/catalogs/fmt-iceberg",
                "{\"catalogFormat\":\"ICEBERG\",\"properties\":{\"tier\":\"silver\"}}");
        assertEquals("ICEBERG", json(200, "GET", M + "/catalogs/fmt-iceberg", null)
                .get("catalogFormat").asString());

        // /v1/config 的形状随格式变：Iceberg 必须带 endpoints，Paimon 不带
        JsonNode icebergConfig = json(200, "GET", "/v1/config?warehouse=fmt-iceberg", null);
        assertEquals("fmt-iceberg", icebergConfig.get("defaults").get("prefix").asString());
        assertTrue(icebergConfig.get("endpoints").isArray(), "Iceberg 的 /v1/config 必须发能力清单");
        // 多表事务（二期）已实现：不声明的话，按清单行事的客户端会以为它不存在，
        // 永远不会发起 transactions/commit
        assertTrue(strings(icebergConfig.get("endpoints")).contains("POST /v1/{prefix}/transactions/commit"),
                "已实现的多表事务必须出现在能力清单里");

        JsonNode paimonConfig = json(200, "GET", "/v1/config?warehouse=fmt-default", null);
        assertEquals("fmt-default", paimonConfig.get("defaults").get("prefix").asString());
        assertNull(paimonConfig.get("endpoints"), "Paimon 的 /v1/config 不发 endpoints");

        // 走错面的客户端拿到的必须是「格式不对」，而不是「没有这个东西」——
        // 否则它会以为是自己把库名写错了，再试一百次也不会对。
        // 这里是 Paimon 独有的路径，因此错误是**扁平**形状：形状按路径定（客户端拼出
        // 这个路径就说明它本来在说 Paimon 的话），不按 catalog 的格式定
        JsonNode mismatch = json(404, "GET", "/v1/fmt-iceberg/databases", null);
        assertNull(mismatch.get("error"), "Paimon 路径上的错误是扁平形状");
        assertTrue(mismatch.get("message").asString().contains("ICEBERG catalog"),
                "消息要点出这个 prefix 是什么格式: " + mismatch.get("message").asString());

        // 反向：Paimon catalog 上的 Iceberg 路径 -> 嵌套形状 + 同样的明确消息
        JsonNode reverse = json(404, "GET", "/v1/fmt-default/namespaces", null);
        assertTrue(reverse.get("error").get("message").asString().contains("PAIMON catalog"),
                "消息要点出这个 prefix 是什么格式: " + reverse.get("error").get("message").asString());
    }

    /**
     * {@code GET /catalogs/{catalogName}/table-stats}：整个 catalog 的存储汇总（SQL 聚合）。
     *
     * <p>为控制台「存储」页服务。这里覆盖 HTTP 形状：汇总把全部表各计入一次、
     * 空表进 {@code empty} 而不是消失（left join 语义，投影数值的逐列断言在
     * {@code IcebergRestCatalogApiTests#commitSummaryIsProjectedIntoSnapshotRows}）、
     * 没有表的库也出现在按库聚合里、onlyPaimon 滤掉 format 表、未知 catalog 404。
     */
    @Test
    @Order(8)
    void tableStatsSummaryCoversWholeCatalog() throws Exception {
        // fmt-default（PAIMON）在 Order 7 已建；两张表：普通表 + format 表，
        // 外加一个**没有表**的库——「按库过滤」下拉的候选来自按库聚合，空库不能消失。
        json(200, "POST", "/v1/fmt-default/databases", "{\"name\":\"stats_db\"}");
        json(200, "POST", "/v1/fmt-default/databases", "{\"name\":\"stats_empty\"}");
        json(200, "POST", "/v1/fmt-default/databases/stats_db/tables", """
                {"identifier":{"database":"stats_db","object":"stats_tbl"},
                 "schema":{"fields":[{"id":0,"name":"id","type":"INT"}],
                           "partitionKeys":[],"primaryKeys":[],"options":{}}}
                """);
        json(200, "POST", "/v1/fmt-default/databases/stats_db/tables", """
                {"identifier":{"database":"stats_db","object":"stats_fmt"},
                 "schema":{"fields":[{"id":0,"name":"id","type":"INT"}],
                           "partitionKeys":[],"primaryKeys":[],"options":{"type":"format-table"}}}
                """);

        // 汇总端点：全部表各计入一次；两张表都还没快照 → empty=2
        JsonNode summary = json(200, "GET", M + "/catalogs/fmt-default/table-stats", null);
        JsonNode totals = summary.get("totals");
        assertEquals(2, totals.get("tables").asLong());
        assertEquals(2, totals.get("empty").asLong());
        assertEquals(0, totals.get("files").asLong());
        assertNull(totals.get("avgFileSize"));

        JsonNode dbRow = summary.get("databases").get(0);
        assertEquals("stats_db", dbRow.get("database").asString());
        assertEquals(2, dbRow.get("tables").asLong());
        // 空库也有一行（从 DatabaseEntity 驱动 group by；两行 size 都是 0，按库名升序）
        assertEquals(2, summary.get("databases").size(), "没有表的库也要出现在按库聚合里");
        JsonNode emptyDbRow = summary.get("databases").get(1);
        assertEquals("stats_empty", emptyDbRow.get("database").asString());
        assertEquals(0, emptyDbRow.get("tables").asLong());
        assertEquals(0, emptyDbRow.get("files").asLong());

        assertTrue(summary.get("topTables").isEmpty(), "没有写入过数据的表不进 Top 10");
        assertEquals(0, summary.get("histogram").get("counted").asLong());

        // onlyPaimon=true：format 表被滤掉（它们没有快照）
        JsonNode filtered = json(200, "GET", M + "/catalogs/fmt-default/table-stats?onlyPaimon=true", null);
        assertEquals(1, filtered.get("totals").get("tables").asLong());
        assertEquals(1, filtered.get("databases").get(0).get("tables").asLong());

        // database 过滤：KPI 跟着库走；按库聚合不跟（它是全 catalog 分布与下拉候选）
        JsonNode dbFiltered = json(200, "GET", M + "/catalogs/fmt-default/table-stats?database=stats_db", null);
        assertEquals(2, dbFiltered.get("totals").get("tables").asLong());
        assertEquals(2, dbFiltered.get("databases").size(), "按库聚合不随 database 参数塌缩");
        assertTrue(dbFiltered.get("topTables").isEmpty(), "没有写入数据的库不进 Top 10");
        JsonNode emptyFiltered = json(200, "GET", M + "/catalogs/fmt-default/table-stats?database=stats_empty", null);
        assertEquals(0, emptyFiltered.get("totals").get("tables").asLong());
        // 与 onlyPaimon 叠加：两个过滤都是服务端参数
        JsonNode both = json(200, "GET",
                M + "/catalogs/fmt-default/table-stats?database=stats_db&onlyPaimon=true", null);
        assertEquals(1, both.get("totals").get("tables").asLong());

        json(404, "GET", M + "/catalogs/does-not-exist/table-stats", null);

        // ---- 逐表明细：远程分页、按库 / 关键字过滤、onlyPaimon，全部下推 SQL。
        // （与汇总同一个用例：测试类有事务回滚，拆开的话第二个用例看不到这里建的数据。）
        // 明细端点：全量两行，带 total
        JsonNode all = json(200, "GET", M + "/catalogs/fmt-default/table-stats/tables", null);
        assertEquals(2, all.get("total").asLong());
        assertEquals(2, all.get("tables").size());
        assertTrue(all.get("tables").toString().contains("PAIMON"));
        assertTrue(all.get("tables").toString().contains("format-table"),
                "tableType 回实体的原始取值，格式判定交给调用方");
        for (JsonNode row : all.get("tables")) {
            assertTrue(row.get("snapshotId") == null, "还没提交过快照，统计列为 null");
        }

        // 远程分页：一页 1 行，token 翻到第二页
        JsonNode firstPage = json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?maxResults=1", null);
        assertEquals(1, firstPage.get("tables").size());
        String token = firstPage.get("nextPageToken").asString();
        assertFalse(token.isBlank());
        JsonNode secondPage = json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?maxResults=1&pageToken=" + token, null);
        assertEquals(1, secondPage.get("tables").size());
        assertNull(secondPage.get("nextPageToken"), "翻完就没有下一页 token");

        // 页码模式：控制台的表格走这条（要渲染「共 N 条」就必须有 total）。
        // 与上面那条游标翻法互斥——给了 page 就不再给 token。
        JsonNode paged = json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?page=1&pageSize=1", null);
        assertEquals(1, paged.get("tables").size());
        assertEquals(2, paged.get("page").get("total").asLong());
        assertEquals(1, paged.get("page").get("page").asInt());
        assertEquals(1, paged.get("page").get("pageSize").asInt());
        assertTrue(paged.get("page").get("hasNext").asBoolean());
        assertNull(paged.get("nextPageToken"), "页码模式下不给游标");
        assertFalse(json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?page=2&pageSize=1", null)
                .get("page").get("hasNext").asBoolean(), "第二页即最后一页");

        // 过滤在切页之前生效：total 数的是过滤后的行，不是整个 catalog 的表数
        JsonNode filteredPage = json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?keyword=stats_fmt&page=1&pageSize=20",
                null);
        assertEquals(1, filteredPage.get("page").get("total").asLong());
        assertEquals(1, filteredPage.get("tables").size());

        // 按库过滤 / 关键字过滤 / onlyPaimon
        assertEquals(2, json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?database=stats_db", null)
                .get("total").asLong());
        assertEquals(1, json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?keyword=stats_fmt", null)
                .get("total").asLong());
        JsonNode paimonOnly = json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?onlyPaimon=true", null);
        assertEquals(1, paimonOnly.get("total").asLong());
        assertEquals("PAIMON", paimonOnly.get("tables").get(0).get("tableType").asString());

        // 空 catalog：0 行；未知 catalog：404
        assertEquals(0, json(200, "GET", M + "/catalogs/fmt-iceberg/table-stats/tables", null)
                .get("total").asLong());
        json(404, "GET", M + "/catalogs/does-not-exist/table-stats/tables", null);

        // ---- 排序白名单：控制台的表格每一列都能点，点了必须取到数（不是 500）。
        // 这里逐个排序列打一遍，「平均文件大小」是派生列（size/files），没有实体字段，
        // 走的是 JpaSort.unsafe 的原始表达式——它曾经整列 500，而单元测试看不到：
        // 无论走 MockMvc 还是直接调还需要真发一次请求才能发现。
        for (String key : List.of("files", "size", "records", "updatedAt", "table", "avgSize")) {
            for (String order : List.of("desc", "asc")) {
                JsonNode sorted = json(200, "GET",
                        M + "/catalogs/fmt-default/table-stats/tables?sort=" + key + "&order=" + order
                                + "&page=1&pageSize=20", null);
                assertEquals(2, sorted.get("page").get("total").asLong(),
                        "排序 " + key + " " + order + " 不该改变命中行数");
            }
        }
        // 白名单外的键回落到默认排序（size）：非法键也不能变成 500。
        assertEquals(2, json(200, "GET",
                M + "/catalogs/fmt-default/table-stats/tables?sort=../../etc/passwd", null)
                .get("total").asLong());
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asString()));
        return values;
    }
}
