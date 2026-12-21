package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.service.*;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;
import io.github.melin.lakehouse.rest.support.*;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BusinessAccessTests {
    private final BusinessDomainRepository domains = mock(BusinessDomainRepository.class);
    private final CatalogRepository catalogs = mock(CatalogRepository.class);
    private final DatabaseRepository databases = mock(DatabaseRepository.class);
    private final TableRepository tables = mock(TableRepository.class);
    private final AuthorizationService auth = mock(AuthorizationService.class);
    private final GovernanceSchemaService schemas = mock(GovernanceSchemaService.class);
    private final DataPolicyService policies = mock(DataPolicyService.class);
    private final BusinessSemanticService service = new BusinessSemanticService(domains, catalogs,
            databases, tables, auth, schemas, policies, Clock.systemUTC(), mock(BusinessVersionRepository.class));
    private final TableEntity table = new TableEntity();

    @AfterEach void cleanup() { RequestContext.clear(); }

    private BusinessDomainEntity domain(String id) {
        var d = new BusinessDomainEntity();
        d.setId(id);
        d.setRevision(1L);
        d.setOwner("owner");
        var definition = Json.read("""
                {"name":"营收","kind":"METRIC","aggregate":"SUM","grain":"订单","aliases":["敏感别名"],
                 "binding":{"catalogId":"c","tableId":"t","fieldId":1}}
                """,Definition.class);
        var v = new Version("sales",1,State.PUBLISHED,definition,"alice",1L,"bob",2L,"ok",Map.of(),"INTEGER");
        d.setDocument(Json.write(new Book(Map.of("reader",Set.of(Right.READ)),List.of(v))));
        when(domains.findById(id)).thenReturn(Optional.of(d));
        return d;
    }

    private void prepare() {
        var catalog = new CatalogEntity();
        catalog.setId("c");
        catalog.setPrefix("sales");
        var db = new DatabaseEntity();
        db.setName("src");
        table.setId("t");
        table.setName("orders");
        table.setCatalogId("c");
        table.setDatabaseId("db");
        when(catalogs.findById("c")).thenReturn(Optional.of(catalog));
        when(catalogs.findByPrefix("sales")).thenReturn(Optional.of(catalog));
        when(databases.findById("db")).thenReturn(Optional.of(db));
        when(tables.findById("t")).thenReturn(Optional.of(table));
        when(tables.findAllByCatalogIdOrderByDatabaseIdAscNameAsc("c")).thenReturn(List.of(table));
        when(auth.allows(any(),any(),any(),any(),any())).thenReturn(true);
        shape(1,"amount","BIGINT");
    }

    @Test void catalogSourceRechecksSelect() {
        prepare();
        RequestContext.setPrincipal("owner");
        table.setSchemaDoc("{\"comment\":\"订单目录说明\"}");
        var binding = new Binding("c","t",null);
        var domain = domain("orders");
        when(domains.findLockedById("orders")).thenReturn(Optional.of(domain));
        var sources = mock(BusinessSourceRepository.class);
        var knowledge = new BusinessKnowledgeService(service,sources,mock(BusinessSourceAudit.class),Clock.systemUTC());
        knowledge.sync("orders","guide",new BusinessKnowledgeService.Sync(0,binding,null,Set.of("owner")));
        var captor = org.mockito.ArgumentCaptor.forClass(BusinessSourceEntity.class);
        verify(sources).save(captor.capture());
        when(sources.findById("orders/guide")).thenReturn(Optional.of(captor.getValue()));
        assertEquals("订单目录说明",knowledge.read("orders","guide").fragments().get(0).text());
        doThrow(ApiException.forbidden("denied")).when(auth).require(any(),any(),any(),any(),any(),any());
        assertThrows(ApiException.class, () -> knowledge.read("orders","guide"));
    }

    private void shape(int id, String field, String type) {
        when(schemas.identifiedColumns(table)).thenReturn(List.of(
                new PolicyExpressions.SchemaView.Column(field,type,false,id)));
    }

    private Board search() { return service.board("orders",false,3L,"敏感别名","t"); }

    @Test void physicalVisibilityAndRevocation() {
        prepare();
        domain("orders");
        RequestContext.setPrincipal("reader");
        assertEquals("amount",search().items().get(0).source().column());
        assertThrows(ApiException.class, () -> service.board("orders",true,3L,null,null));
        when(policies.previewPolicyOf("sales","src","orders")).thenReturn(
                new DataPolicyService.PreviewPolicy("test",1,null,Map.of(),List.of("amount"),List.of()));
        assertFalse(Json.write(search()).contains("敏感别名"));
        when(policies.previewPolicyOf("sales","src","orders")).thenReturn(null);
        doThrow(ApiException.forbidden("revoked")).when(auth).require(any(),any(),any(),any(),any(),any());
        assertTrue(search().items().isEmpty());
    }

    @Test void multiDomainAndRebinding() {
        prepare();
        RequestContext.setPrincipal("owner");
        when(auth.isServiceAdmin("owner")).thenReturn(true);
        var a = domain("orders");
        var b = domain("finance");
        when(domains.findAll()).thenReturn(List.of(a,b));
        assertEquals(Set.of("orders","finance"),service.assets("orders","sales").get(0).domains());
        a.setDocument(Json.write(new Book(Map.of(),List.of())));
        assertEquals(Set.of("finance"),service.assets("orders","sales").get(0).domains());
        b.setDocument(Json.write(new Book(Map.of(),List.of())));
        assertTrue(service.assets("orders","sales").get(0).unclassified());
        domain("orders");
        shape(1,"gross","BIGINT");
        assertEquals("gross",search().items().get(0).source().column());
        shape(1,"gross","STRING");
        assertTrue(search().items().isEmpty());
        shape(2,"gross","BIGINT");
        assertTrue(search().items().isEmpty());
        assertFalse(service.board("orders",true,3L,null,null).items().get(0).valid());
    }
}
