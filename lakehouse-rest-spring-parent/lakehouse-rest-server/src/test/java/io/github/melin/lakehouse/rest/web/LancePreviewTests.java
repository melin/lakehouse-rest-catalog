// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.dto.PreviewDtos.PreviewRequest;
import io.github.melin.lakehouse.rest.preview.ColumnFilter;
import io.github.melin.lakehouse.rest.preview.PreviewTarget;
import io.github.melin.lakehouse.rest.service.DataPolicyService.PreviewPolicy;
import io.github.melin.lakehouse.rest.service.SensitivitySampler;
import io.github.melin.lakehouse.rest.service.TablePreviewService;
import io.github.melin.lakehouse.rest.support.ApiException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.*;
import org.apache.arrow.vector.ipc.ArrowStreamReader;
import org.apache.arrow.vector.ipc.ArrowStreamWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lance.Dataset;
import org.lance.WriteParams;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "server.address=127.0.0.1",
        "spring.datasource.url=jdbc:h2:mem:lancepreview;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.authorization.enabled=true","lakehouse.rest.auth.enabled=true",
        "lakehouse.rest.authorization.bootstrap-principal=alice",
        "lakehouse.rest.auth.tokens[0]=alice","lakehouse.rest.auth.tokens[1]=other",
        "lakehouse.rest.authorization.service-admins[0]=alice","lakehouse.rest.policy.enabled=true"})
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@ActiveProfiles("test")
class LancePreviewTests {
    @Autowired TablePreviewService previews;
    @Autowired io.github.melin.lakehouse.rest.lance.preview.LancePreviewTableFactory factory;
    @Autowired SensitivitySampler sampler;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
    @Autowired MockMvc mvc;
    @org.springframework.boot.test.web.server.LocalServerPort int port;
    @Autowired SensitivityFindingRepository findings;

    private static void write(Path path, WriteParams.WriteMode mode, int first) throws Exception {
        write(path, mode, first, 3);
    }

    private static void write(Path path, WriteParams.WriteMode mode, int first, int count) throws Exception {
        try (var allocator = new RootAllocator();
             var root = VectorSchemaRoot.of(new IntVector("id", allocator), new VarCharVector(mode == WriteParams.WriteMode.OVERWRITE ? "contact" : "phone", allocator))) {
            root.allocateNew();
            for (int i = 0; i < count; i++) {
                ((IntVector) root.getVector(0)).setSafe(i, first + i);
                if (i != 1) ((VarCharVector) root.getVector(1)).setSafe(i,
                        Long.toString(13800000000L + first + i).getBytes(StandardCharsets.UTF_8));
            }
            root.setRowCount(count);
            var bytes = new ByteArrayOutputStream();
            try (var writer = new ArrowStreamWriter(root, null, bytes)) {
                writer.start();
                writer.writeBatch();
                writer.end();
            }
            try (var reader = new ArrowStreamReader(new ByteArrayInputStream(bytes.toByteArray()), allocator);
                 var ds = Dataset.write().allocator(allocator).reader(reader).uri(path.toString()).mode(mode).execute()) {
                assertTrue(ds.version() > 0);
            }
        }
    }

    private PreviewTarget register(Path path, String name) {
        var catalog = new CatalogEntity();
        catalog.setId(name);
        catalog.setPrefix(name);
        catalog.setCatalogFormat("LANCE");
        catalog.setWarehouse(path.toUri().toString());
        catalog.setAllowedLocations(List.of(catalog.getWarehouse()));
        catalog.markCreated("alice", 1);
        catalogs.saveAndFlush(catalog);
        var db = new DatabaseEntity();
        db.setId(name);
        db.setCatalogId(name);
        db.setName("sales");
        db.markCreated("alice", 1);
        databases.saveAndFlush(db);
        var table = new TableEntity();
        table.setId(name);
        table.setName(name);
        table.setCatalogId(name);
        table.setDatabaseId(name);
        table.setTableType("LANCE");
        table.setPath(catalog.getWarehouse());
        table.markCreated("alice", 1);
        tables.saveAndFlush(table);
        return previews.resolve(name);
    }

    @Test
    void cursorPinsVersionAndFiltersBeforeProjection(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("orders.lance");
        write(path, WriteParams.WriteMode.CREATE, 1);
        var target = register(path, "orders");
        var latest = previews.preview(target, new PreviewRequest(null, null, null, 1, null, null));
        var page = previews.preview(target, new PreviewRequest(null, null, List.of("phone","id"), 1, null, 1L));
        assertEquals(List.of(List.of("13800000001", 1)), page.rows());
        assertTrue(page.hasMore());
        write(path, WriteParams.WriteMode.APPEND, 4);
        assertEquals(409, assertThrows(ApiException.class, () -> previews.preview(target,
                new PreviewRequest(null,null,null,1,latest.cursor(),null))).getStatus());
        var next = previews.preview(target, new PreviewRequest(null, null, List.of("phone","id"), 4, page.cursor(), 1L));
        assertEquals(1L, next.snapshotId());
        assertEquals(2, next.rows().size());
        assertNull(next.rows().get(0).get(0));
        assertFalse(next.hasMore());
        var filter = List.of(new ColumnFilter("phone", "contains", "003"));
        var old = previews.preview(target, new PreviewRequest(filter, null, List.of("id"), 10, null, 1L));
        assertEquals(List.of(List.of(3)), old.rows());
        assertEquals(6, previews.preview(target, null).rows().size());
        assertEquals(404, assertThrows(ApiException.class, () -> previews.preview(target,
                new PreviewRequest(null, null, null, 1, null, 99L))).getStatus());
        assertThrows(ApiException.class, () -> previews.preview(target,
                new PreviewRequest(null, null, null, 1, page.cursor(), 2L)));
        if ("true".equals(System.getenv("LANCE_PREVIEW_BROWSER"))) {
            var script = Path.of("..", "..", "scripts", "test-lance-preview.cjs").toAbsolutePath().normalize();
            var process = new ProcessBuilder("node", script.toString(), String.valueOf(port))
                    .redirectErrorStream(true).start();
            process.getInputStream().transferTo(System.out);
            assertEquals(0, process.waitFor());
        }
        for (String who : List.of("alice", "other")) {
            var response = mvc.perform(post("/api/console/v1/tables/orders/preview")
                    .header("Authorization","Bearer " + who).contentType("application/json")
                    .content("{\"snapshotId\":1}")).andReturn().getResponse();
            assertEquals(who.equals("alice") ? 200 : 403, response.getStatus(), response.getContentAsString());
        }
    }

    @Test
    void protectedReadAndBoundedSampling(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("people.lance");
        write(path, WriteParams.WriteMode.CREATE, 1);
        var target = register(path, "people");
        var policy = new PreviewPolicy("hash", 1,
                Map.of("op","eq","left",Map.of("col","id"),"right",Map.of("lit",1)),
                Map.of("phone",Map.of("fn","mask_alphanum")), List.of("id"), List.of());
        assertEquals(List.of(List.of("nnnnnnnnnnn")), previews.preview(target, null, policy).rows());
        assertThrows(ApiException.class, () -> previews.preview(target,
                new PreviewRequest(null,null,List.of("id"),1,null,null),policy));
        assertThrows(ApiException.class, () -> previews.preview(target,
                new PreviewRequest(List.of(new ColumnFilter("phone","contains","138")),null,null,1,null,null),policy));
        var sample = sampler.sample("people","sales","people",List.of("phone"),2);
        assertEquals(2, sample.rowsRead());
        assertEquals("13800000001", sample.values("phone").values().get(0));
        assertNull(sample.values("phone").values().get(1));
        assertFalse(sample.maskedSamples("phone").isEmpty());
        assertFalse(sample.maskedSamples().toString().contains("13800000001"));
        assertFalse(sample.values().containsKey("id"));
        assertThrows(ApiException.class, () -> sampler.sample("people","sales","people",List.of("absent"),1));
    }

    @Test
    void sampledScanPersistsMaskedEvidence(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("contacts.lance");
        // 保留一个空值，另提供达到可信阈值的 200 个有效样本。
        write(path, WriteParams.WriteMode.CREATE, 1, 201);
        register(path, "contacts");
        var response = mvc.perform(post("/api/management/v1/sensitivity-scans")
                .header("Authorization","Bearer alice").contentType("application/json")
                .content("""
                        {"catalog":"contacts","scope":"TABLE","database":"sales","table":"contacts",
                         "mode":"SAMPLED","execution":"IN_PROCESS","sampleSize":201}
                        """)).andReturn().getResponse();
        String body = response.getContentAsString();
        assertEquals(202, response.getStatus(), body);
        var scan = io.github.melin.lakehouse.rest.support.Json.readTree(body);
        assertEquals("SUCCEEDED", scan.get("status").asString(), body);
        var records = findings.findByScanIdOrderByConfidenceDesc(scan.get("scanId").asString());
        assertTrue(records.stream().anyMatch(f -> f.getMaskedSamplesJson() != null
                && f.getMaskedSamplesJson().length() > 2), body);
        for (var record : records) {
            var masked = record.getMaskedSamplesJson();
            assertNotNull(masked);
            assertFalse(masked.matches(".*138[0-9]{8}.*"));
            assertTrue(io.github.melin.lakehouse.rest.support.Json.readTree(masked).size() <= 5);
        }
    }

    @Test
    void invalidLocationsAndUnreadableManifestsFailClosed(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("empty.lance");
        write(path, WriteParams.WriteMode.CREATE, 1, 0);
        var target = register(path, "empty");
        assertTrue(previews.preview(target, null).rows().isEmpty());
        target.table().setPath("s3://example.invalid/data");
        assertThrows(ApiException.class, () -> previews.preview(target, null));
        target.table().setPath(dir.toUri().toString());
        assertThrows(ApiException.class, () -> previews.preview(target, null));
        target.table().setPath(path.toUri().toString());
        try (var manifests = java.nio.file.Files.list(path.resolve("_versions"))) {
            for (var file : manifests.filter(f -> f.toString().endsWith(".manifest")).toList()) {
                java.nio.file.Files.writeString(file, "invalid");
            }
        }
        assertThrows(ApiException.class, () -> previews.preview(target, null));
        assertThrows(ApiException.class, () -> sampler.sample("empty", "sales", "empty", List.of("id"), 1));
    }

    @Test
    void historicalPoliciesAndRecreatedTablesFailClosed(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("changed.lance");
        write(path, WriteParams.WriteMode.CREATE, 1);
        var target = register(path, "changed");
        var request = new PreviewRequest(null, null, null, 1, null, 1L);
        var page = previews.preview(target, request);
        target.table().setId("another-table");
        assertEquals(409, assertThrows(ApiException.class, () -> previews.preview(target,
                new PreviewRequest(null, null, null, 1, page.cursor(), 1L))).getStatus());
        target.table().setId("changed");
        write(path, WriteParams.WriteMode.OVERWRITE, 4);
        assertEquals("phone", previews.preview(target, request).columns().get(1).name());
        assertEquals("contact", previews.preview(target, null).columns().get(1).name());
        var policy = new PreviewPolicy("key", 2, null, Map.of(), List.of("contact"), List.of());
        assertEquals(409, assertThrows(ApiException.class, () -> previews.preview(target, request, policy)).getStatus());
    }

    @Test
    void fileAndTimeBudgetsReportConsumption(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("limits.lance");
        write(path, WriteParams.WriteMode.CREATE, 1);
        write(path, WriteParams.WriteMode.APPEND, 4);
        var target = register(path, "limits");
        try (var table = factory.open(target, null)) {
            var chunk = table.read(new io.github.melin.lakehouse.rest.preview.PreviewTable.ReadSpec(
                    new int[]{0}, 1, List.of(), List.of(), 0, 0, 10, 1, Long.MAX_VALUE, 0));
            assertFalse(chunk.exhausted());
            assertEquals(1, chunk.filesRead());
            assertEquals(3, chunk.rowsRead());
            assertEquals(1, chunk.nextSplitOffset());
            assertTrue(table.read(new io.github.melin.lakehouse.rest.preview.PreviewTable.ReadSpec(
                    new int[]{0}, 1, List.of(), List.of(), 0, 0, 10, 8, Long.MAX_VALUE, 1)).timedOut());
            assertThrows(ApiException.class, () -> table.read(new io.github.melin.lakehouse.rest.preview.PreviewTable.ReadSpec(
                    new int[]{0}, 1, List.of(), List.of(), 0, 0, 10, 8, 1, 0)));
        }
    }
}
