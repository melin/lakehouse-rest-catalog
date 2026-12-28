// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 血缘写入的列级源判权回归（设计稿 §6.5）。
 *
 * <p>历史上 {@code requirePermission} 只查顶层 {@code sources[]}，而列边实际写的是
 * {@code targets[].columns[].sources[].table}。于是可以构造「{@code sources:[]} +
 * 列级源填一张无权表」绕过判权，把它的列血缘写进图。本类钉住这条路必须 403。
 *
 * <p>用独立的 H2 库，避免与 {@link AuthorizationTests} 等共享 seed。
 */
@SpringBootTest(properties = {
        "lakehouse.rest.authorization.enabled=true",
        "lakehouse.rest.lineage.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:paimon-lineage-authz;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class LineageAuthorizationTests {

    private static final String M = "/api/management/v1/lineage";
    private static final String GRANT = "/v1/paimon/permissions/grant";
    private static final String ROOT = "root";
    private static final String BOB = "lineage-authz-bob";

    @Autowired
    private MockMvc mockMvc;

    private MvcResult call(String principal, String path, String body) throws Exception {
        MockHttpServletRequestBuilder request = post(path)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (principal != null) {
            request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + principal);
        }
        return mockMvc.perform(request).andReturn();
    }

    private String read(int status, String path) throws Exception {
        var response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get(M + path).header(HttpHeaders.AUTHORIZATION, "Bearer " + BOB)).andReturn().getResponse();
        assertEquals(status, response.getStatus(), response.getContentAsString());
        return response.getContentAsString();
    }

    @Test
    void unreadableTablesNeverEnterGraphsBudgetsOrRunDetails() throws Exception {
        grant("""
                {"type":"TABLE","database":"dw","table":"visible"}
                """, "DESCRIBE", BOB);
        var result = call(ROOT, M + "/runs", """
                {"runs":[{"runId":"private-edge","engine":"SPARK","engineVersion":"3.5",
                "statementType":"INSERT","writeMode":"APPEND","mode":"BATCH",
                "targets":[{"table":"paimon.dw.visible","columns":[{"targetColumn":"id","kind":"DIRECT",
                "sources":[{"table":"paimon.dw.private_table","column":"x"}]}]},
                {"table":"paimon.dw.private_target"}],
                "attributes":{"lineage.views":[
                  {"kind":"TEMPORARY","ref":"private_local","bases":["paimon.dw.visible"]},
                  {"kind":"PERSISTENT","ref":"paimon.dw.visible","bases":["paimon.dw.private_table"]},
                  {"kind":"PERSISTENT","ref":"paimon.dw.visible","bases":["paimon.dw.visible"],"raw":"private_text"}]},
                "sources":[{"table":"paimon.dw.private_table","kind":"TABLE"}]}]}
                """);
        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        read(403, "/tables?ref=paimon.dw.private_table");
        for (String path : java.util.List.of("/tables?ref=paimon.dw.visible&direction=both&maxNodes=1&columnCount=1",
                "/tables?ref=paimon.dw.visible&direction=both&compact=1", "/columns?ref=paimon.dw.visible&direction=both",
                "/runs?ref=paimon.dw.visible", "/runs/private-edge")) {
            String json = read(200, path);
            org.junit.jupiter.api.Assertions.assertFalse(json.contains("private_"), json);
            if (path.equals("/runs/private-edge")) {
                assertEquals(1, io.github.melin.lakehouse.rest.support.Json.readTree(json)
                        .path("attributes").path("lineage.views").size());
            }
            if (path.startsWith("/tables")) {
                var budget = io.github.melin.lakehouse.rest.support.Json.readTree(json).get("budget");
                assertEquals(0, budget.get("upstream").asInt());
                org.junit.jupiter.api.Assertions.assertFalse(budget.get("truncated").asBoolean());
            }
        }
    }

    @Test
    void bothDirectionsStopAtUnreadableIntermediateTables() throws Exception {
        for (String table : java.util.List.of("center", "before1", "before2", "after1", "after2", "beyond")) {
            grant("""
                    {"type":"TABLE","database":"dw","table":"%s"}
                    """.formatted(table), "DESCRIBE", BOB);
        }
        for (String pair : java.util.List.of("before2 before1", "before1 center", "center after1",
                "after1 after2", "center secret_out", "secret_out beyond", "beyond secret_in", "secret_in center")) {
            String[] names = pair.split(" ");
            var result = call(ROOT, M + "/runs", """
                    {"runs":[{"runId":"graph-%s-%s","engine":"SPARK","engineVersion":"3.5",
                     "statementType":"INSERT","writeMode":"APPEND","mode":"BATCH",
                     "targets":[{"table":"paimon.dw.%s"}],
                     "sources":[{"table":"paimon.dw.%s","kind":"TABLE"}]}]}
                    """.formatted(names[0], names[1], names[1], names[0]));
            assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString());
        }
        for (String direction : java.util.List.of("upstream", "downstream")) {
            String query = "/tables?ref=paimon.dw.center&direction=" + direction;
            String prefix = direction.equals("upstream") ? "before" : "after";
            String shallow = read(200, query + "&depth=1");
            assertEquals(true, shallow.contains(prefix + "1"), shallow);
            assertEquals(false, shallow.contains(prefix + "2"), shallow);
            String graph = read(200, query + "&depth=2");
            assertEquals(true, graph.contains(prefix + "2"), graph);
            assertEquals(false, graph.contains(prefix.equals("before") ? "after1" : "before1"), graph);
            assertEquals(false, graph.contains("secret_") || graph.contains("beyond"), graph);
            var budget = io.github.melin.lakehouse.rest.support.Json.readTree(graph).get("budget");
            assertEquals(1, budget.get(direction).asInt(), graph);
        }
    }

    private void grant(String resourceJson, String access, String principal) throws Exception {
        String body = "{\"resource\":" + resourceJson + ",\"access\":\"" + access
                + "\",\"principal\":\"" + principal + "\"}";
        MvcResult result = call(ROOT, GRANT, body);
        int status = result.getResponse().getStatus();
        // 重复赋权（多个用例共享库）返回 409，容忍
        if (status != 201 && status != 409) {
            throw new AssertionError("grant failed: " + status + " " + result.getResponse().getContentAsString());
        }
    }

    /**
     * 顶层 sources 为空、列级源指向未授权表：必须 403。
     *
     * <p>BOB 只对目标表有 UPDATE，对列级源表无任何权限。修复前只判顶层 sources（空），
     * 于是放行并把列边写进图——这正是被钉住的绕过。
     */
    @Test
    void columnLevelSourceWithoutDescribeIsRejected() throws Exception {
        grant("{\"type\":\"TABLE\",\"database\":\"dw\",\"table\":\"t_target\"}", "UPDATE", BOB);

        String body = "{\"runs\":[{\"runId\":\"run-col-authz\",\"engine\":\"SPARK\","
                + "\"engineVersion\":\"3.5\",\"statementType\":\"INSERT\",\"writeMode\":\"APPEND\","
                + "\"mode\":\"BATCH\",\"targets\":[{\"table\":\"paimon.dw.t_target\",\"columns\":[{"
                + "\"targetColumn\":\"id\",\"kind\":\"DIRECT\",\"sources\":[{"
                + "\"table\":\"paimon.dw.t_secret_source\",\"column\":\"id\"}]}]}],"
                + "\"sources\":[]}]}";

        MvcResult result = call(BOB, M + "/runs", body);
        assertEquals(403, result.getResponse().getStatus(),
                "列级源指向未授权表必须 403，实际 body=" + result.getResponse().getContentAsString());
    }

    /** 顶层 sources 里的无权表仍然要 403（原有判据不能回退）。 */
    @Test
    void topLevelSourceWithoutDescribeIsStillRejected() throws Exception {
        grant("{\"type\":\"TABLE\",\"database\":\"dw\",\"table\":\"t_target2\"}", "UPDATE", BOB);

        String body = "{\"runs\":[{\"runId\":\"run-top-authz\",\"engine\":\"SPARK\","
                + "\"engineVersion\":\"3.5\",\"statementType\":\"INSERT\",\"writeMode\":\"APPEND\","
                + "\"mode\":\"BATCH\",\"targets\":[{\"table\":\"paimon.dw.t_target2\"}],"
                + "\"sources\":[{\"table\":\"paimon.dw.t_secret_top\",\"kind\":\"TABLE\"}]}]}";

        MvcResult result = call(BOB, M + "/runs", body);
        assertEquals(403, result.getResponse().getStatus(),
                "顶层源无权必须 403，实际 body=" + result.getResponse().getContentAsString());
    }
}
