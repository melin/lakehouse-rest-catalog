package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import io.github.melin.lakehouse.rest.service.AssetSearchService;
import io.github.melin.lakehouse.rest.lance.service.LanceCatalogSupport;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import io.github.melin.lakehouse.rest.domain.repo.CatalogRepository;
import io.github.melin.lakehouse.rest.domain.repo.TableRepository;
import io.github.melin.lakehouse.rest.lance.LanceManifestFixture;
import io.github.melin.lakehouse.rest.lance.LanceManifestFixture.FieldSpec;
import io.github.melin.lakehouse.rest.support.Json;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import io.github.melin.lakehouse.rest.service.AttributePolicies;
import io.github.melin.lakehouse.rest.service.AttributePolicies.Rule;
import io.github.melin.lakehouse.rest.service.AttributePolicies.Mode;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

@SpringBootTest(properties = {"lakehouse.rest.policy.enabled=true", "lakehouse.rest.lineage.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:multi-governance;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class MultiFormatGovernanceTests {
    @Autowired io.github.melin.lakehouse.rest.service.BusinessSemanticService semantics;
    @Autowired AssetSearchService search;
    @MockitoSpyBean LanceCatalogSupport support;
    @Autowired AttributePolicies attributes;

    private int searchColumns(String catalog, String keyword) {
        BusinessSemanticTests.actor("alice");
        try {
            return search.search(new AssetSearchService.Query(keyword, AssetSearchService.Kind.COLUMN,
                    catalog, null, null, null, 0, 20)).total();
        } finally {
            io.github.melin.lakehouse.rest.config.RequestContext.clear();
        }
    }
    private static final String M = "/api/management/v1";
    private static final String LANCE = "/lance/v1/table/gov-lance$";
    private static final String POLICY = M + "/policies/tables/";
    private static final String MASK = """
            {"masks":[{"column":"email","mask":{"fn":"show_first_n","args":[2]}}]}
            """;

    @Autowired io.github.melin.lakehouse.rest.service.DataPolicyService service;
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired CatalogRepository catalogs;
    @Autowired TableRepository tables;
    @TempDir Path warehouse;

    private JsonNode call(int status, MockHttpServletRequestBuilder request, String body) throws Exception {
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        var response = mvc.perform(request).andReturn().getResponse();
        String result = response.getContentAsString();
        assertEquals(status, response.getStatus(), result);
        return result.isBlank() ? null : Json.readTree(result);
    }

    private void catalog(String name, String format) throws Exception {
        call(201, post(M + "/catalogs"), """
                {"catalog":{"type":"INTERNAL","name":"%s","catalogFormat":"%s","properties":{},
                "storageConfigInfo":{"storageType":"FILE","allowedLocations":["%s"]}}}
                """.formatted(name, format, warehouse.toUri()));
    }

    private String tableId(String catalog) {
        var id = catalogs.findByPrefix(catalog).orElseThrow().getId();
        var rows = tables.findAllByCatalogIdOrderByDatabaseIdAscNameAsc(id);
        assertEquals(1, rows.size());
        return rows.get(0).getId();
    }

    private void verifyPublication(String catalog) throws Exception {
        var idOfTable = tableId(catalog);
        BusinessSemanticTests.bind(semantics, catalog, catalogs.findByPrefix(catalog).orElseThrow().getId(), idOfTable, 1);
        var restriction = new Rule(idOfTable, Mode.ENFORCE, "team", "ops", "email", List.of("email"), java.util.Map.of("email", 2));
        var principal = io.github.melin.lakehouse.rest.config.RequestContext.principal();
        attributes.setRules(List.of(restriction));
        try {
            assertThrows(ApiException.class, () -> service.resolve(catalog, List.of("src.orders")));
            attributes.setSubjects(java.util.Map.of(principal, java.util.Map.of("team", "ops")));
            attributes.setRules(List.of(new Rule(idOfTable, Mode.ENFORCE, "team", "ops", "email",
                    List.of("email"), java.util.Map.of("email", 99))));
            assertThrows(ApiException.class, () -> service.resolve(catalog, List.of("src.orders")));
            attributes.setRules(List.of(restriction));
            var preview = service.previewPolicyOf(catalog, "src", "orders");
            var engine = service.resolve(catalog, List.of("src.orders")).policies().get(0);
            assertEquals(List.of("email"), preview.hiddenColumns());
            assertEquals(preview.hiddenColumns(), engine.hiddenColumns());
            assertEquals(preview.rowFilter(), engine.rowFilter());
            assertThrows(ApiException.class, () -> service.requireRawCredentialsAllowed(catalog, "src", "orders"));
            assertTrue(service.blocksUnscopedCredentials(catalog));
            attributes.setRules(List.of(restriction, new Rule(idOfTable, Mode.ENFORCE, "team", "hr", null, List.of(), java.util.Map.of())));
            assertThrows(ApiException.class, () -> service.previewPolicyOf(catalog, "src", "orders"));
        } finally {
            attributes.setRules(List.of());
            attributes.setSubjects(java.util.Map.of());
        }
        String policy = POLICY + catalog + "/src/orders";
        call(400, put(policy), """
                {"masks":[{"column":"id","mask":{"fn":"replace_with_null"}}]}
                """);
        call(204, get(policy), null);
        call(200, put(policy), MASK);
        var scan = call(202, post(M + "/sensitivity-scans"), """
                {"catalog":"%s","scope":"TABLE","database":"src","table":"orders",
                 "mode":"METADATA_ONLY","execution":"IN_PROCESS"}
                """.formatted(catalog));
        var detail = call(200, get(M + "/sensitivity-scans/" + scan.get("scanId").asString()), null);
        assertEquals(2, detail.get("columnsScanned").asInt());
        assertEquals(0, detail.get("tablesFailed").asInt());
        String rules = M + "/catalogs/" + catalog + "/quality/rules";
        String rule = """
                {"tableId":"%s","name":"email-present","dimension":"COMPLETENESS",
                 "column":"email","severity":"WARN","action":"FLAG"}
                """.formatted(tableId(catalog));
        call(400, post(rules), rule.replace("\"email\"", "\"missing\""));
        var published = call(201, post(rules), rule);
        String runs = M + "/catalogs/" + catalog + "/quality/runs";
        String token = UUID.randomUUID().toString();
        String id = UUID.randomUUID().toString();
        String request = """
                {"runId":"%s","tableId":"%s","inputRef":"test-batch:1"}
                """.formatted(id, tableId(catalog));
        var accepted = call(202, post(runs).header("X-Quality-Run-Token", token), request);
        assertEquals(1, accepted.get("rules").size());
        String result = """
                {"execution":"SUCCEEDED","commit":"NOT_APPLICABLE","rules":[
                 {"ruleId":"%s","ruleVersion":1,"counts":{"passed":1,"failed":0,"unknown":0,"notApplicable":0}}]}
                """.formatted(published.get("ruleId").asString());
        for (int retry = 0; retry < 2; retry++) {
            call(200, put(runs + "/" + id + "/result").header("X-Quality-Run-Token", token), result);
        }
        assertEquals("PASS", call(200, get(runs + "/" + id), null).get("qualityVerdict").asString());
        call(200, put(M + "/column-tags"), """
                {"catalog":"%s","database":"src","table":"orders","column":"email",
                 "tagKey":"owner.team","tagValue":"finance"}
                """.formatted(catalog));
    }

    @Test
    void fieldBindingChecksAllReferencesAndRejectsLegacyAndTypeDrift() {
        var table = new io.github.melin.lakehouse.rest.domain.entity.TableEntity();
        table.setId("asset");
        var columns = """
                {"fields":[{"id":1,"name":"a","type":"int"},{"id":2,"name":"b","type":"long"},
                {"id":3,"name":"k","type":"string"}]}
                """;
        table.setSchemaDoc(columns);
        var first = schemas.snapshot(table);
        var key = first.bind(List.of("a"), java.util.Map.of("otherColumn","b","keyColumn","k"));
        var row = first.bind(List.of(), java.util.Map.of("left", java.util.Map.of("col", "b")));
        assertFalse(first.matches(null));
        assertTrue(first.matches(key));
        table.setSchemaDoc(columns.replace("long", "int"));
        assertFalse(schemas.snapshot(table).matches(key));
        assertFalse(schemas.snapshot(table).matches(row));
        table.setSchemaDoc(columns.replace("\"id\":3", "\"id\":7"));
        assertFalse(schemas.snapshot(table).matches(key));
        assertTrue(schemas.snapshot(table).matches(row));
        table.setId("replacement");
        assertFalse(schemas.snapshot(table).matches(row));
    }

    @Autowired io.github.melin.lakehouse.rest.service.GovernanceSchemaService schemas;

    private String capture(String ref, String run) throws Exception {
        var base = M + "/lineage/runs";
        call(200, post(base), """
                {"runs":[{"runId":"%s","engine":"SPARK","engineVersion":"3.5.9","statementType":"INSERT","writeMode":"APPEND",
                 "mode":"BATCH","sqlHash":"test","targets":[{"table":"%s","columns":[
                 {"targetColumn":"email","kind":"DIRECT","sources":[]}]}],"sources":[]}]}
                """.formatted(run, ref));
        var url = base + "/" + run;
        assertEquals(1, call(200, get(url), null).at("/targets/0/columns").size());
        return url;
    }

    private void verifyMoved(String catalog) throws Exception {
        BusinessSemanticTests.verify(semantics, catalog, "dst.moved");
        call(200, get(POLICY + catalog + "/dst/moved"), null);
        capture(catalog + ".dst.moved", "before-rebuild-" + catalog);
        assertEquals(1, history(catalog).size());
        var page = call(200, get(M + "/column-tags?catalog=" + catalog), null);
        assertEquals(1, page.path("coverage").path("classifiedColumns").asInt());
        assertEquals(0, page.path("coverage").path("byLevel").size());
        var tags = page.get("items");
        assertEquals(1, tags.size());
        assertEquals("dst", tags.get(0).get("database").asString());
        assertEquals("moved", tags.get(0).get("table").asString());
    }

    private JsonNode history(String catalog) throws Exception {
        return call(200, get(M + "/catalogs/" + catalog + "/quality/runs?tableId=" + tableId(catalog)), null)
                .get("items");
    }

    private void verifyReplacement(String catalog, String oldId) throws Exception {
        BusinessSemanticTests.verify(semantics, catalog, null);
        assertNotEquals(oldId, tableId(catalog));
        call(404, get(M + "/lineage/runs/before-rebuild-" + catalog), null);
        assertEquals(0, call(200, get(M + "/lineage/runs?ref=" + catalog + ".dst.moved"), null)
                .get("runs").size());
        assertEquals(0, history(catalog).size());
        call(204, get(POLICY + catalog + "/dst/moved"), null);
        assertEquals(0, call(200, get(M + "/column-tags?catalog=" + catalog), null).get("items").size());
        assertEquals(0, call(200, get(M + "/catalogs/" + catalog
                + "/quality/rules?tableId=" + tableId(catalog)), null).size());
    }

    @Test
    void concurrentPublishAndLegacyLineage() throws Exception {
        catalog("race", "ICEBERG");
        call(200, post("/v1/race/namespaces"), "{\"namespace\":[\"src\"]}");
        call(200, post("/v1/race/namespaces/src/tables"), """
                {"name":"orders","schema":{"type":"struct","schema-id":0,"fields":[
                {"id":1,"name":"id","required":true,"type":"long"},
                {"id":2,"name":"email","required":false,"type":"string"}]}}
                """);
        String url = POLICY + "race/src/orders";
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            for (int version = 0; version < 4; version++) {
                var gate = new java.util.concurrent.CyclicBarrier(2);
                String body = version == 0 ? MASK : MASK.replace("{\"masks\"",
                        "{\"baseVersion\":" + version + ",\"masks\"");
                java.util.concurrent.Callable<Integer> publish = () -> {
                    gate.await(10, java.util.concurrent.TimeUnit.SECONDS);
                    return mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(body))
                            .andReturn().getResponse().getStatus();
                };
                var first = pool.submit(publish);
                var second = pool.submit(publish);
                assertEquals(java.util.Set.of(200, 409), new java.util.HashSet<>(List.of(
                        first.get(30, java.util.concurrent.TimeUnit.SECONDS),
                        second.get(30, java.util.concurrent.TimeUnit.SECONDS))));
                var detail = call(200, get(url), null);
                assertEquals(version + 1, detail.get("version").asInt());
                assertEquals(1, detail.get("masks").size());
            }
        } finally {
            pool.shutdownNow();
        }

        String ref = "race.src.orders";
        var old = capture(ref, "legacy-race");
        assertEquals(1, jdbc.update("update lakehouse_lineage_run set asset_ids=null, column_identities=null where run_id=?", "legacy-race"));
        assertEquals(1, jdbc.update("update lakehouse_lineage_column_edge set field_digest=null where target_ref=?", ref));
        assertEquals(0, call(200, get(old), null).at("/targets/0/columns").size());
        assertEquals(0, call(200, get(M + "/lineage/columns?direction=upstream&ref=" + ref), null).get("columns").size());
        capture(ref, "fresh-race");
        assertEquals(0, call(200, get(old), null).at("/targets/0/columns").size());
        assertEquals(1, call(200, get(M + "/lineage/columns?direction=upstream&ref=" + ref), null).get("columns").size());
    }

    @Test
    void icebergRequiredColumnsAndCrossNamespaceRename() throws Exception {
        String catalog = "gov-ice";
        catalog(catalog, "ICEBERG");
        String api = "/v1/" + catalog;
        for (String ns : List.of("src", "dst")) {
            call(200, post(api + "/namespaces"), "{\"namespace\":[\"" + ns + "\"]}");
        }
        String body = """
                {"name":"orders","schema":{"type":"struct","schema-id":0,"fields":[
                {"id":1,"name":"id","required":true,"type":"long"},
                {"id":2,"name":"email","required":false,"type":"string"}]}}
                """;
        call(200, post(api + "/namespaces/src/tables"), body);
        verifyPublication(catalog);
        String original = tableId(catalog);
        call(204, post(api + "/tables/rename"), """
                {"source":{"namespace":["src"],"name":"orders"},
                 "destination":{"namespace":["dst"],"name":"moved"}}
                """);
        assertEquals(original, tableId(catalog));
        verifyMoved(catalog);
        call(200, post(api + "/namespaces/dst/tables/moved/unregister"), null);
        call(200, post(api + "/namespaces/dst/tables"), body.replace("orders", "moved"));
        verifyReplacement(catalog, original);
    }

    @Test
    void lanceLatestSchemaAndProtectedRename() throws Exception {
        String catalog = "gov-lance";
        catalog(catalog, "LANCE");
        for (String ns : List.of("src", "dst")) {
            call(200, post("/lance/v1/namespace/" + catalog + "$" + ns + "/create"), "{}");
        }
        String table = LANCE + "src$orders";
        String location = call(200, post(table + "/declare"), "{}").get("location").asString();
        String policy = POLICY + catalog + "/src/orders";
        call(400, put(policy), MASK);
        var scan = call(202, post(M + "/sensitivity-scans"), """
                {"catalog":"gov-lance","scope":"TABLE","database":"src","table":"orders",
                 "mode":"METADATA_ONLY","execution":"IN_PROCESS"}
                """);
        var detail = call(200, get(M + "/sensitivity-scans/" + scan.get("scanId").asString()), null);
        assertEquals(1, detail.get("tablesFailed").asInt());
        assertEquals(0, detail.get("columnsScanned").asInt());
        Path versions = Files.createDirectories(Path.of(URI.create(location)).resolve("_versions"));
        Files.write(versions.resolve("1.manifest"), LanceManifestFixture.truncated());
        call(400, put(policy), MASK);
        var id = new FieldSpec(2, "id", 1, 0, "int64", false);
        Files.write(versions.resolve("1.manifest"), LanceManifestFixture.manifest(1, null, List.of(id), 0, 0));
        call(400, put(policy), MASK);
        Files.write(versions.resolve("2.manifest"), LanceManifestFixture.manifest(2, null,
                List.of(id, LanceManifestFixture.leaf("email", 2, 0, "string")), 0, 0));
        verifyPublication(catalog);
        clearInvocations(support);
        assertEquals(1, searchColumns(catalog, "id"));
        verify(support, times(1)).manifest(any(), any());
        assertEquals(0, searchColumns(catalog, "email"));
        var run = capture(catalog + ".src.orders", "field-reuse");
        Files.write(versions.resolve("3.manifest"), LanceManifestFixture.manifest(3, null, List.of(id), 0, 0));
        assertEquals(0, searchColumns(catalog, "id"));
        call(400, put(policy), MASK.replace("{\"masks\"", "{\"baseVersion\":1,\"masks\""));
        assertEquals(1, call(200, get(policy), null).get("masks").size());
        assertThrows(ApiException.class, () -> service.previewPolicyOf(catalog, "src", "orders"));
        BusinessSemanticTests.actor("alice");
        try {
            assertTrue(semantics.board(catalog, true, 0, null, null).items().isEmpty());
        } finally {
            io.github.melin.lakehouse.rest.config.RequestContext.clear();
        }
        Files.write(versions.resolve("4.manifest"), LanceManifestFixture.manifest(4, null,
                List.of(id, LanceManifestFixture.leaf("email", 3, 0, "string")), 0, 0));
        assertThrows(ApiException.class, () -> service.resolve(catalog, List.of("src.orders")));
        var stale = call(200, get(M + "/column-tags?catalog=" + catalog), null);
        assertTrue(stale.at("/items/0/reviewRequired").asBoolean());
        assertEquals(0, stale.get("coverage").get("classifiedColumns").asInt());
        // 重新发布策略并不能让历史列边绑定新字段。独立核对标签展开也拒绝漂移。
        call(200, put(policy), MASK.replace("{\"masks\"", "{\"baseVersion\":1,\"masks\""));
        assertEquals(0, call(200, get(run), null).at("/targets/0/columns").size());
        assertEquals(0, call(200, get(M + "/lineage/columns?direction=upstream&ref=gov-lance.src.orders"), null)
                .get("columns").size());
        call(200, put(M + "/tag-mask-bindings"), """
                {"catalog":"gov-lance","tagKey":"owner.team","mask":{"fn":"hash","args":["MD5"]}}
                """);
        assertThrows(ApiException.class, () -> service.resolve(catalog, List.of("src.orders")));
        // 恢复原字段身份后再核验表改名，不能靠同名替代旧字段。
        Files.write(versions.resolve("5.manifest"), LanceManifestFixture.manifest(5, null,
                List.of(id, LanceManifestFixture.leaf("email", 2, 0, "string")), 0, 0));
        call(200, put(policy), MASK.replace("{\"masks\"", "{\"baseVersion\":2,\"masks\""));
        assertEquals(1, call(200, get(run), null).at("/targets/0/columns").size());
        String original = tableId(catalog);
        String rename = "{\"new_name\":\"dst$moved\"}";
        call(403, post(table + "/rename?vend_credentials=true"), rename);
        call(200, get(policy), null);
        call(200, post(table + "/rename"), rename);
        assertEquals(original, tableId(catalog));
        verifyMoved(catalog);
        String moved = LANCE + "dst$moved";
        assertEquals(0, call(200, post(moved + "/describe"), null).path("storage_options").size());
        call(403, post(moved + "/describe?vend_credentials=true"), null);
        call(200, post(moved + "/deregister"), null);
        assertTrue(Files.exists(versions.resolve("2.manifest")));
        call(200, post(moved + "/declare"), "{}");
        verifyReplacement(catalog, original);
    }

    @Test
    void damagedAndMissingManifestsDoNotStopCatalogScan() throws Exception {
        catalog("mixed", "LANCE");
        call(200, post("/lance/v1/namespace/mixed$db/create"), "{}");
        for (String name : List.of("broken", "missing", "valid")) {
            String location = call(200, post("/lance/v1/table/mixed$db$" + name + "/declare"), "{}")
                    .get("location").asString();
            if (name.equals("missing")) continue;
            Path root = Files.createDirectories(Path.of(URI.create(location)).resolve("_versions"));
            Files.write(root.resolve("1.manifest"), name.equals("broken") ? LanceManifestFixture.truncated()
                    : LanceManifestFixture.manifest(1, null,
                            List.of(new FieldSpec(2, "id", 1, 0, "int64", false)), 0, 0));
        }
        var scan = call(202, post(M + "/sensitivity-scans"), """
                {"catalog":"mixed","scope":"CATALOG","mode":"METADATA_ONLY","execution":"IN_PROCESS"}
                """);
        var result = call(200, get(M + "/sensitivity-scans/" + scan.get("scanId").asString()), null);
        assertEquals(2, result.get("tablesFailed").asInt(), result.toString());
        assertEquals(1, result.get("columnsScanned").asInt(), result.toString());
    }
}
