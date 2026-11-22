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
