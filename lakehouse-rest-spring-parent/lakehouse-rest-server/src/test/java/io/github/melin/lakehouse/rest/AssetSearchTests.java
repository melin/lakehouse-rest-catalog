package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.Access;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.ResourceType;
import io.github.melin.lakehouse.rest.scan.ColumnRefs;
import io.github.melin.lakehouse.rest.scan.ScanColumn;
import io.github.melin.lakehouse.rest.service.*;
import io.github.melin.lakehouse.rest.service.AssetSearchService.*;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.*;

class AssetSearchTests {
    private final AuthorizationService auth = mock(AuthorizationService.class);
    private final DataPolicyService.SearchPolicies scope = mock(DataPolicyService.SearchPolicies.class);
    private final DataPolicyService policy = mock(DataPolicyService.class);
    private final GovernanceSchemaService schemas = mock(GovernanceSchemaService.class);
    private final ColumnTagRepository tags = mock(ColumnTagRepository.class);
    private final CatalogRepository catalogs = mock(CatalogRepository.class);
    private final TableRepository tables = mock(TableRepository.class);
    private final DatabaseRepository databases = mock(DatabaseRepository.class);
    private final AssetSearchService search = new AssetSearchService(
            catalogs, databases, tables, tags, auth, schemas, policy,
            new AssetSearchExecution(mock(org.springframework.transaction.PlatformTransactionManager.class), 2, 1));

    @BeforeEach void prepare() {
        RequestContext.setPrincipal("reader");
        var list = new ArrayList<CatalogEntity>();
        for (String format : List.of("PAIMON", "LANCE", "ICEBERG")) {
            String name = format.toLowerCase(Locale.ROOT);
            var catalog = new CatalogEntity();
            catalog.setPrefix(name);
            catalog.setId(name);
            catalog.setCatalogFormat(format);
            list.add(catalog);
            var db = new DatabaseEntity();
            db.setId(name);
            db.setName("dw");
            var table = new TableEntity();
            table.setDatabaseId(name);
            table.setName("orders");
            table.setOwner("ops");
            table.setSchemaDoc("{\"comment\":\"线上交易\"}");
            when(databases.findAllByCatalogIdOrderByNameAsc(name)).thenReturn(List.of(db));
            when(tables.searchRows(eq(name), eq(""), any())).thenReturn(List.of(row(table)));
            var columns = mock(GovernanceSchemaService.SearchSchema.class);
            when(schemas.searchSchema(argThat(t -> t != null && name.equals(t.getDatabaseId())))).thenReturn(columns);
            when(columns.columns()).thenReturn(List.of(new ScanColumn("amount", "INT", "实付金额"),
                    new ScanColumn("phone", "STRING", "机密"), new ScanColumn("email", "STRING", "机密")));
        }
        when(policy.searchPolicies(any())).thenReturn(scope);
        when(auth.tableSelector(any())).thenReturn(new AuthorizationService.TableSelector((db, name) -> true, Optional.empty()));
        when(catalogs.findAll()).thenReturn(list);
        when(auth.allows(any(),any(),any(),any(),any())).thenReturn(true);
    }

    private TableRepository.SearchRow row(TableEntity t) {
        return new TableRepository.SearchRow(t.getName(), t.getDatabaseId(), t.getDatabaseId(), t.getName(),
                t.getOwner(), null, t.getSchemaDoc(), Map.of());
    }

    @AfterEach void clear() { RequestContext.clear(); }

    private Result lookup(String text) {
        return search.search(new Query(text, null, null, null, null, 0, 20));
    }

    @Test void formatsFiltersAndStablePages() {
        var q = new Query("ＯＲＤＥＲＳ", Kind.TABLE, null, null, "ops", 1, 1);
        assertEquals(3, search.search(q).total());
        assertEquals("lance", search.search(q).hits().get(0).catalog());
        assertEquals(1, search.search(new Query("线上",Kind.TABLE,null,"iceberg",null,0,1)).total());
        assertEquals(3, lookup("amount 金额").total());
        assertEquals(3, lookup("orders orders").total());
        assertEquals(0, lookup("%").total());
        assertThrows(ApiException.class, () -> lookup("  "));
        assertThrows(ApiException.class, () -> search.search(new Query("a",null,null,null,null,-1,101)));
    }

    private ColumnTagEntity tag(String column, String name) {
        var tag = new ColumnTagEntity();
        tag.setDatabaseName("dw");
        tag.setTableName("orders");
        tag.setColumnName(column);
        tag.setTagKey(name);
        tag.setTagValue("治理");
        tag.setColumnRefHash(ColumnRefs.hash("paimon", "dw", "orders", column));
        return tag;
    }

    @Test void tagPruningKeepsUnmatchedMaskInputsAndSkipsUnrelatedSchemas() {
        when(tags.findByCatalogNameAndEnabledTrue("paimon"))
                .thenReturn(List.of(tag("phone", "contact"), tag("phone", "restricted")));
        var miss = new Query("unrelated", Kind.TAG, null, null, null, 0, 20);
        assertEquals(0, search.search(miss).total());
        verifyNoInteractions(schemas, tables);
        when(scope.preview(any(), any(), any(), any())).thenReturn(new DataPolicyService.PreviewPolicy(
                "hash", 1, null, Map.of("phone", Map.of()), List.of(), List.of()));
        assertEquals(0, search.search(new Query("contact", Kind.TAG, null, null, null, 0, 20)).total());
        verify(schemas, times(1)).searchSchema(any());
    }

    @Test void policyAndRevocationPrecedeMatchingAndCounts() {
        var disabled = tag("", "disabled");
        disabled.setEnabled(false);
        when(tags.findByCatalogNameAndEnabledTrue("paimon"))
                .thenReturn(List.of(tag("", "team"), tag("amount", "money"),tag("phone", "private"),
                        tag("email", "masked"), tag("dropped", "stale"), disabled));
        when(scope.preview(any(),any(),any(),any())).thenReturn(new DataPolicyService.PreviewPolicy(
                "hash", 1, null, Map.of("email",Map.of()), List.of("phone"), List.of()));
        assertEquals(0, lookup("机密").total());
        assertEquals(0, lookup("email").total());
        var result = lookup("治理");
        assertEquals(2, result.total());
        assertEquals(List.of("money","team"), result.hits().stream().map(Hit::name).toList());
        when(auth.allows("paimon", ResourceType.CATALOG, List.of(), null, Access.DESCRIBE)).thenReturn(false);
        assertEquals(0, lookup("治理").total());
        when(auth.tableSelector("paimon")).thenReturn(new AuthorizationService.TableSelector((db, name) -> false, Optional.of(Set.of())));
        var page = lookup("orders");
        assertFalse(Json.write(page).contains("paimon"));
        assertEquals(2, page.total());
        assertEquals(1,lookup("iceberg.dw.orders.amount").total());
        RequestContext.clear();
        assertThrows(ApiException.class, () -> lookup("orders"));
    }

    @Test void exactNamesBeatPrefixesAndComments() {
        var catalog = catalogs.findAll().get(0);
        var rows = new ArrayList<TableEntity>();
        for (String name : List.of("a", "old_sales", "sales_old", "sales")) {
            var table = new TableEntity();
            table.setName(name);
            table.setDatabaseId(catalog.getId());
            table.setSchemaDoc("{\"comment\":\"sales\"}");
            rows.add(table);
        }
        when(tables.searchRows(eq(catalog.getId()),eq(""),any())).thenReturn(rows.stream().map(this::row).toList());
        var page = search.search(new Query("Sales",Kind.TABLE,"paimon",null,null,0,10));
        assertEquals(List.of("sales","sales_old","old_sales","a"),page.hits().stream().map(Hit::name).toList());
    }

    @Test void interruptedWaitDoesNotBeginTransactionOrLeakPermit() throws Exception {
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        var execution = new AssetSearchExecution(manager, 2, 0);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var finish = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var first = pool.submit(() -> execution.read(() -> {
                entered.countDown();
                try {
                    finish.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("read failed");
            }));
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            Thread.currentThread().interrupt();
            try {
                assertEquals(503, assertThrows(ApiException.class, () -> execution.read(() -> false)).getStatus());
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }
            verify(manager, times(1)).getTransaction(any());
            finish.countDown();
            var failed = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> first.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failed.getCause());
            assertEquals("ok", execution.read(() -> "ok"));
        } finally {
            finish.countDown();
            pool.shutdownNow();
        }
    }

    @Test void noSelectableTablesSkipsMetadataAndPolicies() {
        when(auth.tableSelector("paimon")).thenReturn(
                new AuthorizationService.TableSelector((db, name) -> false, Optional.of(Set.of())));
        var q = new Query("amount", Kind.COLUMN, "paimon", null, null, 0, 20);
        assertEquals(new Result(List.of(), 0), search.search(q));
        verifyNoInteractions(tables, databases, tags, policy, schemas);
    }

    @Test void explicitGrantsUseActualCaseAndRecheckRowsAcrossNamePages() {
        when(auth.tableSelector("paimon")).thenReturn(new AuthorizationService.TableSelector(
                (db, name) -> "orders".equalsIgnoreCase(name), Optional.of(Set.of("dw"))));
        var names = java.util.stream.IntStream.range(0, 2048).mapToObj(i -> "blocked" + (10000 + i)).toList();
        when(tables.searchNames(eq("paimon"), eq("paimon"), eq(""), any())).thenReturn(names);
        when(tables.searchNames(eq("paimon"), eq("paimon"), eq("blocked12047"), any()))
                .thenReturn(List.of("ORDERS", "orders_private"));
        when(tables.searchNamedRows("paimon", "paimon", List.of("ORDERS"))).thenReturn(List.of(
                new TableRepository.SearchRow("a", "paimon", "paimon", "ORDERS", "ops", null, null, Map.of()),
                new TableRepository.SearchRow("b", "paimon", "paimon", "orders_private", "ops", null, null, Map.of())));
        var result = search.search(new Query("orders", Kind.TABLE, "paimon", null, null, 0, 20));
        assertEquals(1, result.total());
        assertEquals("ORDERS", result.hits().get(0).name());
        verify(tables, never()).searchRows(any(), any(), any());
        verify(tables, times(1)).searchNamedRows(any(), any(), any());
    }

    private TableRepository.SearchRow deferred(String id, long bytes) {
        return new TableRepository.SearchRow(id, "paimon", "paimon", "orders_" + id,
                "ops", null, null, Map.of(), bytes);
    }

    private TableRepository.SearchRow loaded(String id) {
        return new TableRepository.SearchRow(id, "paimon", "paimon", "orders_" + id,
                "ops", null, "{\"comment\":\"完整\"}", Map.of());
    }

    @Test void schemaBudgetHandlesBoundaryGrowthAndOversizedRows() {
        long half = TableRepository.SEARCH_BATCH_BYTES / 2;
        var a = deferred("a", half);
        var b = deferred("b", half);
        var big = deferred("big", half * 2 + 1);
        var c = deferred("c", 2048);
        assertThrows(IllegalStateException.class, big::table);
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(List.of(a, b, big, c));
        when(tables.searchByIds("paimon", List.of("a", "b"), half))
                .thenReturn(List.of(loaded("a"), deferred("b", half + 1)));
        for (var id : List.of("b", "big", "c")) {
            when(tables.searchByIds("paimon", List.of(id), Integer.MAX_VALUE)).thenReturn(List.of(loaded(id)));
        }
        var result = search.search(new Query("完整", Kind.TABLE, "paimon", null, null, 0, 10));
        assertEquals(List.of("orders_a", "orders_b", "orders_big", "orders_c"),
                result.hits().stream().map(Hit::name).toList());
        verify(tables, times(4)).searchByIds(any(), any(), anyLong());
    }

    @Test void deferredExplicitRowsRecheckAccessAndIgnoreDeletedTables() {
        when(auth.tableSelector("paimon")).thenReturn(new AuthorizationService.TableSelector(
                (db, name) -> !name.equals("orders_denied"), Optional.of(Set.of("dw"))));
        var names = List.of("orders_a", "orders_b", "orders_c");
        when(tables.searchNames(eq("paimon"), eq("paimon"), eq(""), any())).thenReturn(names);
        when(tables.searchNamedRows("paimon", "paimon", names)).thenReturn(List.of(
                deferred("a", 2048), deferred("b", 2048), deferred("c", 2048), deferred("denied", 2048)));
        // b 改名后无权，c 在回读前被删除。
        var renamed = new TableRepository.SearchRow("b", "paimon", "paimon", "orders_denied",
                "ops", null, "{}", Map.of());
        when(tables.searchByIds(eq("paimon"), eq(List.of("a", "b", "c")), anyLong()))
                .thenReturn(List.of(loaded("a"), renamed));
        var result = search.search(new Query("orders", Kind.TABLE, "paimon", null, null, 0, 10));
        assertEquals(1, result.total());
        assertEquals("orders_a", result.hits().get(0).name());
        // 展示页失效后只允许一次普通扫描，重新计算权限、总数和页内排名。
        verify(tables, times(2)).searchByIds(any(), any(), anyLong());
    }

    @Test void onlyDisplayedWideNamesReadTheirComments() {
        var rows = List.of(deferred("c", 2048), deferred("b", 2048), deferred("a", 2048));
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(rows);
        when(tables.searchByIds("paimon", List.of("b"), Integer.MAX_VALUE)).thenReturn(List.of(loaded("b")));
        var page = search.search(new Query("orders", Kind.TABLE, "paimon", null, null, 1, 1));
        assertEquals(3, page.total());
        assertEquals("orders_b", page.hits().get(0).name());
        assertEquals("完整", page.hits().get(0).description());
        assertTrue(search.search(new Query("orders", Kind.TABLE, "paimon", null, null, 3, 1)).hits().isEmpty());
        verify(tables, times(1)).searchByIds(any(), any(), anyLong());
    }

    @Test void propertyOverrideAndMultiWordCommentStillDetermineRank() {
        var a = new TableRepository.SearchRow("a", "paimon", "paimon", "orders_a",
                "ops", null, null, Map.of("comment", "覆盖"), 4096);
        var b = new TableRepository.SearchRow("ab", "paimon", "paimon", "orders_ab",
                "ops", null, "{\"comment\":\"orders a\"}", Map.of());
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(List.of(a, deferred("ab", 2048)));
        when(tables.searchByIds("paimon", List.of("ab"), Integer.MAX_VALUE)).thenReturn(List.of(b));
        var page = search.search(new Query("orders a", Kind.TABLE, "paimon", null, null, 0, 10));
        assertEquals(List.of("orders_ab", "orders_a"), page.hits().stream().map(Hit::name).toList());
        assertEquals("覆盖", page.hits().get(1).description());
        verify(tables).searchByIds(any(), any(), anyLong());
    }

    @Test void identicalSchemasKeepPerTableCommentsAndUnicodeRanking() {
        var doc = "{\"comment\":\"ＯＲＤＥＲ   详情\"}";
        var rows = List.of(
                new TableRepository.SearchRow("1", "paimon", "paimon", "a", "ops", null, doc, Map.of()),
                new TableRepository.SearchRow("2", "paimon", "paimon", "b", "ops", null, doc, Map.of("comment", "私有")),
                new TableRepository.SearchRow("3", "paimon", "paimon", "c", "ops", null, doc, Map.of()),
                new TableRepository.SearchRow("4", "paimon", "paimon", "d", "ops", null, "{}", Map.of()));
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(rows);
        var result = search.search(new Query("order 详情", Kind.TABLE, "paimon", null, null, 0, 20));
        assertEquals(List.of("a", "c"), result.hits().stream().map(Hit::name).toList());
        assertEquals("私有", search.search(new Query("b", Kind.TABLE, "paimon", null, null, 0, 20))
                .hits().get(0).description());
    }

    @Test void combinedSearchKeepsMasksOverridesAndSameLengthChanges() {
        var prefix = "{\"padding\":\"" + "x".repeat(1100) + "\",\"fields\":[{\"name\":\"marker_";
        var suffix = "\"}],\"comment\":\"marker_table\"}";
        var first = new TableRepository.SearchRow("a", "paimon", "paimon", "a", "ops", null,
                prefix + "a" + suffix, Map.of());
        var changed = new TableRepository.SearchRow("a", "paimon", "paimon", "a", "ops", null,
                prefix + "b" + suffix, Map.of());
        var masked = new TableRepository.SearchRow("b", "paimon", "paimon", "b", "ops", null,
                first.schemaDoc(), Map.of("comment", "覆盖"));
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(List.of(first, masked))
                .thenReturn(List.of(changed, masked));
        when(schemas.searchSchema(any())).thenReturn(mock(GovernanceSchemaService.SearchSchema.class));
        when(scope.preview(any(), argThat(t -> "b".equals(t.getName())), any(), any()))
                .thenReturn(new DataPolicyService.PreviewPolicy(
                        "hash", 1, null, Map.of("marker_a", Map.of()), List.of(), List.of()));
        var query = new Query("marker", null, "paimon", null, null, 0, 20);
        for (String expected : List.of("marker_a", "marker_b")) {
            var result = search.search(query);
            assertEquals(2, result.total());
            assertEquals(List.of(expected, "a"), result.hits().stream().map(Hit::name).toList());
            assertEquals("marker_table", result.hits().get(1).description());
        }
        verify(scope, times(4)).preview(any(), any(), any(), any());
    }

    @Test void differentWideSchemasKeepLastColumnAndPerTableMasks() {
        String prefix = "{\"padding\":\"" + "x".repeat(1024) + "\",\"fields\":[{\"name\":\"marker_";
        var rows = List.of("a", "b", "c").stream().map(name -> new TableRepository.SearchRow(
                name, "paimon", "paimon", name, "ops", null, prefix + name + "\"}]}", Map.of())).toList();
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(rows);
        when(schemas.searchSchema(any())).thenReturn(mock(GovernanceSchemaService.SearchSchema.class));
        when(scope.preview(any(), argThat(t -> "b".equals(t.getName())), any(), any()))
                .thenReturn(new DataPolicyService.PreviewPolicy(
                        "hash", 1, null, Map.of("marker_b", Map.of()), List.of(), List.of()));
        var result = search.search(new Query("marker", Kind.COLUMN, "paimon", null, null, 0, 20));
        assertEquals(2, result.total());
        assertEquals(List.of("marker_a", "marker_c"), result.hits().stream().map(Hit::column).toList());
        verify(scope, times(3)).preview(any(), any(), any(), any());
    }

    @Test void identicalInlineColumnsStillApplyEachTablePolicy() {
        var rows = List.of("a", "b", "c").stream().map(name -> new TableRepository.SearchRow(
                name, "paimon", "paimon", name, "ops", null, "{}", Map.of())).toList();
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(rows);
        var schema = mock(GovernanceSchemaService.SearchSchema.class);
        when(schemas.searchSchema(any())).thenReturn(schema);
        when(schema.columns()).thenReturn(List.of(new ScanColumn("amount", "int", null)));
        when(scope.preview(any(), argThat(t -> "b".equals(t.getName())), any(), any()))
                .thenReturn(new DataPolicyService.PreviewPolicy(
                        "hash", 1, null, Map.of("amount", Map.of()), List.of(), List.of()));
        var q = new Query("amount", Kind.COLUMN, "paimon", null, null, 0, 10);
        assertEquals(List.of("a", "c"), search.search(q).hits().stream().map(Hit::table).toList());
        verify(schema).columns();
        verify(scope, times(3)).preview(any(), any(), any(), any());
        search.search(q);
        verify(schema, times(2)).columns();
    }

    @Test void wideRowsReduceNextPageSizeWithoutLosingCursor() {
        var first = new TableRepository.SearchRow("a", "paimon", "paimon", "a", "ops", null, null, Map.of());
        var wide = new TableRepository.SearchRow("b", "paimon", "paimon", "b", "ops", null,
                "{\"comment\":\"" + "x".repeat(1025) + "\"}", Map.of());
        var last = new TableRepository.SearchRow("c", "paimon", "paimon", "target", "ops", null, null, Map.of());
        var small = org.springframework.data.domain.PageRequest.of(0, 512);
        var large = org.springframework.data.domain.PageRequest.of(0, 2048);
        when(tables.searchRows("paimon", "", small)).thenReturn(java.util.Collections.nCopies(512, first));
        when(tables.searchRows("paimon", "a", large)).thenReturn(java.util.Collections.nCopies(2048, wide));
        when(tables.searchRows("paimon", "b", small)).thenReturn(List.of(last));
        var result = search.search(new Query("target", Kind.TABLE, "paimon", null, null, 0, 1));
        assertEquals(1, result.total());
        assertEquals("target", result.hits().get(0).name());
    }

    @Test void laterBatchCanDisplaceEarlierHitsAndOffsetsCannotOverflow() {
        var first = new ArrayList<TableRepository.SearchRow>();
        for (int i = 0; i < 512; i++) {
            first.add(new TableRepository.SearchRow("id" + i, "paimon", "paimon", "sales_" + (1000 + i),
                    "ops", null, null, Map.of()));
        }
        when(tables.searchRows(eq("paimon"), eq(""), any())).thenReturn(first);
        var exact = new TableRepository.SearchRow("last", "paimon", "paimon", "sales", "ops", null, null, Map.of());
        when(tables.searchRows(eq("paimon"), eq("id511"), any())).thenReturn(List.of(exact));
        for (int offset : List.of(0, 1, 511, 512, 513, Integer.MAX_VALUE)) {
            var page = search.search(new Query("sales", Kind.TABLE, "paimon", null, null, offset, 1));
            assertEquals(513, page.total());
            if (offset > 512) assertTrue(page.hits().isEmpty());
            else assertEquals(offset == 0 ? "sales" : "sales_" + (999 + offset), page.hits().get(0).name());
        }
        verify(tables, times(6)).searchRows(eq("paimon"), eq("id511"),
                eq(org.springframework.data.domain.PageRequest.of(0, 2048)));
        verifyNoInteractions(schemas, policy, tags);
    }

    @Test void statisticsCountRequestsNotPagesOrRepeatedClicks() {
        Clock clock = mock(Clock.class);
        var stats = new AssetSearchStats(clock);
        var first = new Query("敏感问题",null,null,null,null,0,1);
        var next = new Query("敏感问题",null,null,null,null,1,1);
        assertNull(stats.record("alice",first,0,null));
        String id = stats.record("alice",first,2,null);
        assertEquals(id,stats.record("alice",next,2,id));
        assertNull(stats.record("bob",next,2,id));
        stats.click("bob",id);
        assertEquals(0,stats.summary().clicks());
        stats.click("alice",id);
        stats.click("alice",id);
        var expired = stats.record("alice",first,2,null);
        when(clock.millis()).thenReturn(900001L);
        stats.click("alice",expired);
        assertEquals(new AssetSearchStats.Summary(3,2,1,1),stats.summary());
        assertFalse(Json.write(stats.summary()).contains("敏感问题"));
    }
}
