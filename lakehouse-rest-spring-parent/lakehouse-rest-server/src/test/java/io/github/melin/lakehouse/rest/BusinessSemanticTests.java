package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;
import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService;
import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.service.BusinessKnowledgeService;
import io.github.melin.lakehouse.rest.service.BusinessKnowledgeService.*;
import io.github.melin.lakehouse.rest.service.AssetSearchService;
import io.github.melin.lakehouse.rest.service.BusinessSearchService;
import io.github.melin.lakehouse.rest.service.BusinessSearchService.*;
import io.github.melin.lakehouse.rest.service.BusinessIssueService;
import io.github.melin.lakehouse.rest.service.BusinessIssueService.*;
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
    @Autowired BusinessKnowledgeService knowledge;
    String id;
    @Autowired BusinessSearchService search;
    @Autowired AssetSearchService assets;
    @Autowired BusinessIssueService issues;

    @Test void ticketProofAndLifecycle() {
        change(Action.SAVE,"order",1,TERM);
        publish("order",1);
        var page = search.search(new Search(List.of(id),"交易",0,10,"question"),null);
        var ref = page.hits().get(0).ref();
        var report = new Report(page.requestId(),ref,"请补充定义");
        assertThrows(ApiException.class, () -> issues.report(id,null,new Report(page.requestId(),new Ref("order",2),"伪造")));
        service.change(id,new Command(history().domain().revision(),Action.GRANT,null,null,null,null,"eve",Set.of(Right.FEEDBACK)));
        actor("eve");
        assertThrows(ApiException.class, () -> issues.report(id,null,report));
        actor("alice");
        var key = issues.report(id,null,report);
        assertEquals(key,issues.report(id,null,report));
        assertEquals(1,issues.list(id).size());
        var next = search.search(new Search(List.of(id),"交易",0,10,"retry"),null);
        assertEquals(key,issues.report(id,null,new Report(next.requestId(),ref,report.problem())));
        assertThrows(ApiException.class, () -> search.answer(id,next.requestId(),null,
                new Answer(Set.of(new Ref("order",2)),Rating.NEGATIVE)));
        issues.decide(id,key,new Decision(Step.ASSIGN,"alice",null,"核对"));
        assertThrows(ApiException.class, () -> issues.decide(id,key,new Decision(Step.CLOSE,null,null,"跳过")));
        change(Action.SAVE,"order",2,TERM);
        publish("order",2);
        issues.decide(id,key,new Decision(Step.LINK,null,2,"修订"));
        assertThrows(ApiException.class, () -> issues.decide(id,key,new Decision(Step.CLOSE,null,null,"跳过")));
        issues.decide(id,key,new Decision(Step.VERIFY,null,2,"已核实"));
        issues.decide(id,key,new Decision(Step.CLOSE,null,null,"通过"));
        assertEquals(6,issues.decide(id,key,new Decision(Step.REOPEN,null,null,"复查")).history().size());
    }

    @Test void healthDenominatorsAndRetries() {
        change(Action.SAVE,"order",1,TERM);
        publish("order",1);
        var ref = new Ref("order",1);
        String first = id;
        id = "d"+UUID.randomUUID();
        service.create(id,"alice");
        service.change(id,new Command(0L,Action.GRANT,null,null,null,null,"bob",Set.of(Right.PUBLISH)));
        change(Action.SAVE,"order",1,TERM);
        publish("order",1);
        var scope = List.of(first,id);
        for (int i=0;i<10;i++) {
            var q = new Search(scope,"订单",0,10,"q"+i);
            String request = search.search(q,null).requestId();
            assertEquals(request,search.search(q,null).requestId());
            if (i<6) {
                var answer = new Answer(i<3 ? Set.of(ref) : Set.of(), Rating.POSITIVE);
                search.answer(first,request,null,answer);
                search.answer(first,request,null,answer);
            }
        }
        assertNull(search.health(List.of(id),ref).citationRate());
        var health = search.health(scope,null);
        assertThrows(ApiException.class, () -> search.health(scope,ref));
        assertEquals(10,health.searches());
        assertEquals(6,health.returned());
        assertEquals(3,health.cited());
        assertEquals(0.6,health.returnRate());
        assertEquals(0.5,health.citationRate());
        assertEquals(6,health.ratings().get(Rating.POSITIVE));
    }


    @Test void restrictedSourceOperations() {
        var readers = Set.of("bob");
        knowledge.sync(id,"ops",new Sync(0,null,"private",readers));
        assertThrows(ApiException.class, () -> knowledge.sync(id,"ops",new Sync(1,null,"x".repeat(5000),readers)));
        var status = knowledge.status(id,"ops");
        assertEquals(1,status.generation());
        assertNotNull(status.lastSuccess());
        assertEquals("SYNC_INVALID",status.events().get(0).action());
        assertFalse(Json.write(status).contains("private"));
        assertThrows(ApiException.class, () -> knowledge.read(id,"ops"));
        knowledge.permit(id,"ops","bob",new Permit(Long.MAX_VALUE,Set.of(Operation.DRILL)));
        actor("bob");
        assertTrue(knowledge.inspect(id,"ops",Operation.DRILL).rows().isEmpty());
        assertThrows(ApiException.class, () -> knowledge.read(id,"ops"));
        assertThrows(ApiException.class, () -> knowledge.inspect(id,"ops",Operation.SAMPLE));
        assertThrows(ApiException.class, () -> knowledge.inspect(id,"ops",Operation.EXPORT));
        actor("alice");
        knowledge.permit(id,"ops","bob",new Permit(Long.MAX_VALUE,Set.of(Operation.EXPORT)));
        actor("bob");
        assertEquals("private",knowledge.inspect(id,"ops",Operation.EXPORT).rows().get(0).text());
        actor("alice");
        var event = knowledge.status(id,"ops").events().get(0);
        assertEquals("EXPORT",event.action());
        assertEquals("bob",event.actor());
        knowledge.permit(id,"ops","bob",new Permit(1,Set.of(Operation.EXPORT)));
        actor("bob");
        assertThrows(ApiException.class, () -> knowledge.inspect(id,"ops",Operation.EXPORT));
    }

    @Test void limitedReaderNeverHasFullTextDuringOnboarding() {
        var initial = Map.of("bob",new Permit(Long.MAX_VALUE,Set.of(Operation.DRILL)));
        knowledge.sync(id,"guide",new Sync(0,null,"private",Set.of("bob"),initial));
        actor("bob");
        assertThrows(ApiException.class, () -> knowledge.read(id,"guide"));
        assertEquals(1,knowledge.inspect(id,"guide",Operation.DRILL).count());
        actor("alice");
        knowledge.permit(id,"guide","bob",new Permit(1,Set.of()));
        knowledge.sync(id,"guide",new Sync(1,null,"private",Set.of("bob"),initial));
        actor("bob");
        assertThrows(ApiException.class, () -> knowledge.inspect(id,"guide",Operation.DRILL));
    }

    @Test void revokeSampleAtNextRequest() {
        knowledge.sync(id,"guide",new Sync(0,null,"private",Set.of("bob")));
        knowledge.permit(id,"guide","bob",new Permit(Long.MAX_VALUE,Set.of(Operation.SAMPLE)));
        actor("bob");
        assertEquals(1,knowledge.inspect(id,"guide",Operation.SAMPLE).rows().size());
        assertThrows(ApiException.class, () -> knowledge.inspect(id,"guide",Operation.DRILL));
        actor("alice");
        knowledge.sync(id,"guide",new Sync(1,null,"private",Set.of()));
        actor("bob");
        assertThrows(ApiException.class, () -> knowledge.inspect(id,"guide",Operation.SAMPLE));
        assertThrows(ApiException.class, () -> knowledge.read(id,"guide"));
    }

    @Test void atomicSourceReplacementAndRevocation() {
        var request = new Sync(0,null,"一\n\n二",Set.of("alice","bob"));
        assertEquals(1,knowledge.sync(id,"guide",request));
        var retry = new Sync(1,null,request.markdown(),request.readers());
        assertEquals(1,knowledge.sync(id,"guide",retry));
        assertThrows(ApiException.class, () -> knowledge.sync(id,"guide",
                new Sync(1,null,"新行\n" + "x".repeat(4097),request.readers())));
        actor("bob");
        var view = knowledge.read(id,"guide");
        assertEquals(1,view.generation());
        assertEquals(List.of("一","二"),view.fragments().stream().map(Fragment::text).toList());
        assertThrows(ApiException.class, () -> knowledge.sync(id,"guide",retry));
        actor("alice");
        assertEquals(2,knowledge.sync(id,"guide",new Sync(1,null,"一",Set.of("alice"))));
        assertEquals(1,knowledge.read(id,"guide").fragments().size());
        assertThrows(ApiException.class, () -> knowledge.sync(id,"guide",retry));
        actor("bob");
        assertThrows(ApiException.class, () -> knowledge.read(id,"guide"));
    }

    @Test void promotionRetainsEvidenceWithoutCopyingSourceText() {
        knowledge.sync(id,"guide",new Sync(0,null,"内部原文",Set.of("alice")));
        var fragment = knowledge.read(id,"guide").fragments().get(0);
        var request = new Promote(history().domain().revision(),1,1,fragment.digest(),"order","公开订单");
        var evidence = knowledge.promote(id,"guide",request);
        assertEquals(evidence,knowledge.promote(id,"guide",request));
        assertEquals("alice",evidence.actor());
        assertEquals(1,history().items().size());
        assertEquals(State.DRAFT,history().items().get(0).version().state());
        assertEquals(evidence.reference(),history().items().get(0).version().definition().evidence());
        publish("order",1);
        knowledge.sync(id,"guide",new Sync(1,null,"",Set.of("alice")));
        assertThrows(ApiException.class, () -> knowledge.promote(id,"guide",request));
        assertTrue(knowledge.read(id,"guide").references().get(0).needsReview());
        actor("bob");
        assertThrows(ApiException.class, () -> knowledge.read(id,"guide"));
        assertFalse(Json.write(history()).contains("内部原文"));
        assertEquals(State.PUBLISHED,history().items().get(0).version().state());
    }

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

    @Test void unifiedSearchAndBusinessSearchRankBeforePaging() throws Exception {
        change(Action.SAVE,"aaa",1,TERM.replace("订单","发货").replace("交易","出库").replace("只作文本展示","交易记录"));
        publish("aaa",1);
        change(Action.SAVE,"zzz",1,TERM);
        publish("zzz",1);
        change(Action.SAVE,"draft",1,TERM.replace("订单","草稿").replace("交易","未发布"));
        assertEquals("zzz",search.search(new Search(List.of(id),"交易",0,1,null),null).hits().get(0).ref().key());
        assertEquals("aaa",search.search(new Search(List.of(id),"交易",1,1,null),null).hits().get(0).ref().key());
        assertEquals("aaa",service.board(id,false,System.currentTimeMillis(),"发货 记录",null).items().get(0).version().key());
        assertEquals(0,assets.search(new AssetSearchService.Query("未发布",null,null,null,id,null,0,10)).total());
        var body = Json.write(Map.of("domain",id,"query","交易","limit",1));
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/management/v1/asset-search/query")
                .header("Authorization","Bearer alice").contentType("application/json").content(body))
                .andReturn().getResponse();
        assertEquals(200,response.getStatus(),response.getContentAsString());
        var page = Json.readTree(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(2,page.path("total").asInt());
        assertEquals("zzz",page.path("hits").get(0).path("key").asString());
        assertFalse(page.path("ticket").asString().isBlank());
        assertFalse(page.hasNonNull("stats"));
        actor("outsider");
        assertFalse(service.list().stream().anyMatch(d -> d.id().equals(id)));
        assertEquals(0, assets.search(new AssetSearchService.Query("交易",null,null,null,id,null,0,10)).total());
    }

    @Test void knowledgeApiContract() throws Exception {
        String path = "/api/management/v1/business-domains/" + id + "/sources/guide";
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                .header("Authorization","Bearer alice").contentType("application/json")
                .content(Json.write(new Sync(0,null,"private",Set.of("alice"))))).andReturn().getResponse();
        assertEquals(200,response.getStatus(),response.getContentAsString());
        var view = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                .header("Authorization","Bearer alice")).andReturn().getResponse();
        assertEquals(200,view.getStatus(),view.getContentAsString());
        var digest = Json.readTree(view.getContentAsString()).get("fragments").get(0).get("digest").asString();
        var promoted = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "/promotions")
                .header("Authorization","Bearer alice").contentType("application/json")
                .content(Json.write(new Promote(1,1,1,digest,"order","Orders")))).andReturn().getResponse();
        assertEquals(200,promoted.getStatus(),promoted.getContentAsString());
        assertEquals("alice", Json.readTree(promoted.getContentAsString()).get("actor").asString());
    }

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
