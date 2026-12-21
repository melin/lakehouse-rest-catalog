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
    private final DataPolicyService policy = mock(DataPolicyService.class);
    private final GovernanceSchemaService schemas = mock(GovernanceSchemaService.class);
    private final ColumnTagRepository tags = mock(ColumnTagRepository.class);
    private final CatalogRepository catalogs = mock(CatalogRepository.class);
    private final TableRepository tables = mock(TableRepository.class);
    private final DatabaseRepository databases = mock(DatabaseRepository.class);
    private final AssetSearchService search = new AssetSearchService(mock(BusinessSemanticService.class),
            catalogs, databases, tables, tags, auth, schemas, policy, Clock.systemUTC());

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
            when(tables.findAllByCatalogIdOrderByDatabaseIdAscNameAsc(name)).thenReturn(List.of(table));
            when(schemas.scanColumns(table)).thenReturn(List.of(new ScanColumn("amount", "INT", "实付金额"),
                    new ScanColumn("phone", "STRING", "机密"), new ScanColumn("email", "STRING", "机密")));
        }
        when(catalogs.findAll()).thenReturn(list);
        when(auth.allows(any(),any(),any(),any(),any())).thenReturn(true);
    }

    @AfterEach void clear() { RequestContext.clear(); }

    private Result lookup(String text) {
        return search.search(new Query(text, null, null, null, null, null, 0, 20));
    }

    @Test void formatsFiltersAndStablePages() {
        var q = new Query("ＯＲＤＥＲＳ", Kind.TABLE, null, null, null, "ops", 1, 1);
        assertEquals(3, search.search(q).total());
        assertEquals("lance", search.search(q).hits().get(0).catalog());
        assertEquals(1, search.search(new Query("线上",Kind.TABLE,null,"iceberg",null,null,0,1)).total());
        assertEquals(3, lookup("amount 金额").total());
        assertEquals(3, lookup("orders orders").total());
        assertEquals(0, lookup("%").total());
        assertThrows(ApiException.class, () -> lookup("  "));
        assertThrows(ApiException.class, () -> search.search(new Query("a",null,null,null,null,null,-1,101)));
    }

    private ColumnTagEntity tag(String column, String name) {
        var tag = new ColumnTagEntity();
        tag.setColumnName(column);
        tag.setTagKey(name);
        tag.setTagValue("治理");
        tag.setColumnRefHash(ColumnRefs.hash("paimon", "dw", "orders", column));
        return tag;
    }

    @Test void policyAndRevocationPrecedeMatchingAndCounts() {
        var disabled = tag("", "disabled");
        disabled.setEnabled(false);
        when(tags.findByCatalogNameAndDatabaseNameAndTableName("paimon","dw","orders"))
                .thenReturn(List.of(tag("", "team"), tag("amount", "money"),tag("phone", "private"),
                        tag("email", "masked"), tag("dropped", "stale"), disabled));
        when(policy.previewPolicyOf(any(),any(),any())).thenReturn(new DataPolicyService.PreviewPolicy(
                "hash", 1, null, Map.of("email",Map.of()), List.of("phone"), List.of()));
        assertEquals(0, lookup("机密").total());
        assertEquals(0, lookup("email").total());
        var result = lookup("治理");
        assertEquals(2, result.total());
        assertEquals(List.of("money","team"), result.hits().stream().map(Hit::name).toList());
        when(auth.allows("paimon", ResourceType.CATALOG, List.of(), null, Access.DESCRIBE)).thenReturn(false);
        assertEquals(0, lookup("治理").total());
        when(auth.allows("paimon", ResourceType.TABLE, List.of("dw"), "orders", Access.SELECT)).thenReturn(false);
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
        when(tables.findAllByCatalogIdOrderByDatabaseIdAscNameAsc(catalog.getId())).thenReturn(rows);
        var page = search.search(new Query("Sales",Kind.TABLE,"paimon",null,null,null,0,10));
        assertEquals(List.of("sales","sales_old","old_sales","a"),page.hits().stream().map(Hit::name).toList());
    }

    @Test void statisticsCountRequestsNotPagesOrRepeatedClicks() {
        Clock clock = mock(Clock.class);
        var stats = new AssetSearchStats(clock);
        var first = new Query("敏感问题",null,null,null,null,null,0,1);
        var next = new Query("敏感问题",null,null,null,null,null,1,1);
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
