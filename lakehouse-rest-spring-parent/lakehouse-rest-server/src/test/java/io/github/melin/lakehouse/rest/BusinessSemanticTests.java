package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:business;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.auth.tokens[0]=alice"})
@ActiveProfiles("test")
class BusinessSemanticTests {
    @Autowired BusinessSemanticService service;
    @Autowired io.github.melin.lakehouse.rest.domain.repo.BusinessDomainRepository domains;
    @Autowired io.github.melin.lakehouse.rest.domain.repo.BusinessVersionRepository snapshots;
    String id;

    @Test void splitLegacyVersionsAndKeepHistoryBeyondOneTextColumn() {
        var old = domains.findById(id).orElseThrow();
        var draft = new Version("order", 1, State.DRAFT, Json.read(TERM, Definition.class), "alice",
                1L, null, null, null, Map.of(), null);
        old.setDocument(Json.write(new Book(Map.of("bob",Set.of(Right.PUBLISH)),List.of(draft))));
        domains.saveAndFlush(old);
        long revision = history().domain().revision();
        assertEquals(draft, history().items().get(0).version());
        publish("order",1);
        var initial = snapshots.findByDomainIdAndDomainRevisionLessThanEqualOrderByDomainRevisionAscIdAsc(id,revision);
        assertEquals(1,initial.size());
        assertEquals(draft,Json.read(initial.get(0).getPayload(),Version.class));
        for (int i=2; i<=9; i++) {
            change(Action.SAVE,"order",i,TERM.replace("只作文本展示","长".repeat(3500)));
        }
        assertThrows(ApiException.class, () -> change(Action.SAVE,"order",10,
                TERM.replace("只作文本展示","长".repeat(21000))));
        assertEquals(9,history().items().size());
        assertEquals(State.PUBLISHED,history().items().get(0).version().state());
        assertFalse(domains.findById(id).orElseThrow().getDocument().contains("versions"));
    }

    @BeforeEach void setup() {
        id = "d" + UUID.randomUUID();
        actor("alice");
        service.create(id, "alice");
        service.change(id, new Command(0L, Action.GRANT, null, null, null, null, "bob", Set.of(Right.PUBLISH)));
    }

    @AfterEach void clear() { RequestContext.clear(); }
    static void actor(String name) { RequestContext.setPrincipal(name); }
    Board history() { return service.board(id,true,System.currentTimeMillis(),null,null); }
    void change(Action a, String key, int n, String json) {
        service.change(id, new Command(history().domain().revision(), a,key,n,
                json == null ? null : Json.read(json, Definition.class), "复核口径",null,null));
    }
    void publish(String key, int n) {
        change(Action.SUBMIT,key,n,null);
        actor("bob");
        try { change(Action.PUBLISH,key,n,null); }
        finally { actor("alice"); }
    }

    static final String TERM = """
        {"kind":"TERM","name":"订单","aliases":["交易"],"description":"只作文本展示"}
        """;

    @Test void reviewHistoryAndRollback() throws Exception {
        change(Action.SAVE,"order",1,TERM);
        assertThrows(ApiException.class, () -> change(Action.SAVE,"other",1,TERM.replace("订单","新订单")));
        change(Action.SUBMIT,"order",1,null);
        assertThrows(ApiException.class, () -> change(Action.PUBLISH,"order",1,null));
        actor("bob");
        change(Action.RETURN,"order",1,null);
        actor("alice");
        change(Action.SAVE,"order",2,TERM);
        publish("order",2);
        long first = history().items().get(1).version().reviewed();
        Thread.sleep(5);
        change(Action.SAVE,"order",3,TERM.replace("只作文本展示","修改说明"));
        publish("order",3);
        assertEquals(2, service.board(id,false,first,"交易",null).items().get(0).version().number());
        assertEquals(List.of("description"),history().items().get(2).changes());
        change(Action.ROLLBACK,"order",2,null);
        publish("order",4);
        var items = history().items();
        assertEquals("bob",items.get(0).version().reviewer());
        assertEquals("复核口径",items.get(0).version().reason());
        assertEquals(items.get(1).version().definition(),items.get(3).version().definition());
        assertEquals(1,service.board(id,false,Long.MAX_VALUE,null,null).items().size());
    }

    @Test void scheduleAndRevoke() {
        long start = System.currentTimeMillis()+90000;
        var later = TERM.replace("}",",\"start\":"+start+",\"end\":"+(start+1000)+"}");
        change(Action.SAVE,"order",1,later);
        publish("order",1);
        assertTrue(service.board(id,false,start-1,null,null).items().isEmpty());
        assertEquals(1,service.board(id,false,start,null,null).items().size());
        assertTrue(service.board(id,false,start+1000,null,null).items().isEmpty());
        change(Action.SAVE,"order",2,later);
        assertThrows(ApiException.class, () -> publish("order",2));
        service.change(id, new Command(history().domain().revision(),Action.GRANT,null,null,null,null,"bob",Set.of()));
        actor("bob");
        assertThrows(ApiException.class, this::history);
    }

    @Autowired org.springframework.test.web.servlet.MockMvc mvc;

    @Test void managementContract() throws Exception {
        String path = "/api/management/v1/business-domains/" + id;
        var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .header("Authorization","Bearer alice").contentType("application/json")
                .content("""
                        {"revision":1,"action":"SAVE","key":"order","definition":{"kind":"TERM","name":"订单"}}
                        """)).andReturn().getResponse();
        assertEquals(200,result.getStatus(),result.getContentAsString());
        var view = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                .header("Authorization","Bearer alice").param("history","true")).andReturn().getResponse();
        assertEquals(200,view.getStatus(),view.getContentAsString());
        assertEquals("DRAFT",Json.readTree(view.getContentAsString()).get("items").get(0).get("version").get("state").asString());
        actor("alice");
        assertThrows(ApiException.class, () -> change(Action.SAVE,"order",1,TERM));
        change(Action.SUBMIT,"order",1,null);
        actor("bob");
        assertThrows(ApiException.class, () -> service.change(id,
                new Command(2L,Action.PUBLISH,"order",1,null,"旧评审",null,null)));
    }

    @Test void concurrentRevision() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            var barrier = new CyclicBarrier(2);
            Callable<Integer> write = () -> {
                actor("alice");
                try {
                    barrier.await(10,TimeUnit.SECONDS);
                    service.change(id,new Command(1L,Action.SAVE,"order",null,Json.read(TERM,Definition.class),null,null,null));
                    return 200;
                } catch (ApiException failure) { return failure.getStatus(); }
                finally { clear(); }
            };
            var one = pool.submit(write);
            var two = pool.submit(write);
            assertEquals(Set.of(200,409),Set.of(one.get(20,TimeUnit.SECONDS),two.get(20,TimeUnit.SECONDS)));
        } finally { pool.shutdownNow(); }
    }

    @Test void modelDependenciesAndChanges() {
        change(Action.SAVE, "order",1,TERM);
        publish("order",1);
        String child = """
            {"kind":"TERM","name":"客户订单","dependencies":["order"]}
            """;
        change(Action.SAVE,"child",1,child);
        publish("child",1);
        assertTrue(history().items().get(0).impact().contains("child"));
        assertThrows(ApiException.class, () -> change(Action.SAVE,"order",2,TERM.replace("}",
                ",\"dependencies\":[\"child\"]}")));
        change(Action.SAVE,"order",2,TERM.replace("只作文本展示","说明变化"));
        publish("order",2);
        assertEquals(2,service.board(id,false,Long.MAX_VALUE,null,null).items().size());
        change(Action.SAVE,"order",3,TERM.replace("}",",\"rule\":\"新口径\"}"));
        publish("order",3);
        assertFalse(history().items().get(1).valid());
        assertEquals(1,service.board(id,false,Long.MAX_VALUE,null,null).items().size());
    }

    static void model(BusinessSemanticService service, String catalog, String table) {
        var flow = new BusinessSemanticTests();
        flow.service = service;
        flow.setup();
        try {
            String binding = """
                {"catalogId":"%s","tableId":"%s","fieldId":0}
                """.formatted(catalog,table).strip();
            String entity = """
                {"kind":"ENTITY","name":"订单","binding":%s}
                """.formatted(binding);
            flow.change(Action.SAVE,"order",1,entity);
            flow.publish("order",1);
            flow.change(Action.SAVE,"customer",1,entity.replace("订单","客户"));
            flow.publish("customer",1);
            String relation = """
                {"kind":"RELATION","name":"订单归属","dependencies":["order","customer"],"cardinality":"MANY_TO_ONE"}
                """;
            assertThrows(ApiException.class, () -> flow.change(Action.SAVE,"link",1,
                    relation.replace("MANY_TO_ONE","ONE_TO_MANY")));
            flow.change(Action.SAVE,"link",1,relation);
            flow.publish("link",1);
            String metric = """
                {"kind":"METRIC","name":"订单数","grain":"order","aggregate":"COUNT","binding":%s,
                 "dependencies":["link"],"filter":"IS_NOT_NULL"}
                """.formatted(binding);
            assertThrows(ApiException.class, () -> flow.change(Action.SAVE,"count",1,
                    metric.replace("COUNT","SUM").replace("\"fieldId\":0","\"fieldId\":1")));
            flow.change(Action.SAVE,"count",1,metric);
            flow.publish("count",1);
            flow.change(Action.SAVE,"count",2,metric.replace("IS_NOT_NULL","IS_NULL"));
            var items=flow.history().items();
            assertEquals(List.of("filter"),items.get(4).changes());
            assertTrue(items.get(0).impact().contains("count"));
            assertTrue(service.assets(flow.id,"paimon").stream().anyMatch(
                    a -> a.tableId().equals(table) && a.domains().contains(flow.id)));
        } finally { RequestContext.clear(); }
    }

    static void bind(BusinessSemanticService service, String id, String catalog, String table, int field) {
        actor("alice");
        try {
            service.create(id,"alice");
            var metric = Json.read("""
                {"kind":"METRIC","name":"总额","aggregate":"SUM","grain":"order",
                 "binding":{"catalogId":"%s","tableId":"%s","fieldId":%d}}
                """.formatted(catalog,table,field),Definition.class);
            service.change(id,new Command(0L,Action.SAVE,"total",null,metric,null,null,null));
            assertEquals(1,service.board(id,true,0,null,table).items().size());
            assertThrows(ApiException.class, () -> service.change(id,new Command(1L,Action.SAVE,"bad",null,
                    Json.read(Json.write(metric).replace("总额","错误").replace("SUM","SQL"),Definition.class),null,null,null)));
        } finally { RequestContext.clear(); }
    }

    static void verify(BusinessSemanticService service, String id, String expected) {
        actor("alice");
        try {
            var item = service.board(id,true,0,null,null).items().get(0);
            assertEquals(expected != null,item.valid());
            if (expected != null) assertTrue(item.source().name().endsWith(expected),item.source().name());
        } finally { RequestContext.clear(); }
    }
}
