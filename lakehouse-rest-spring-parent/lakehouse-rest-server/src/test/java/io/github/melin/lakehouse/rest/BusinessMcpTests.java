package io.github.melin.lakehouse.rest;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService;
import io.github.melin.lakehouse.rest.support.Json;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:mcp;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.auth.enabled=true","lakehouse.rest.auth.tokens[0]=alice","lakehouse.rest.auth.tokens[1]=eve",
        "lakehouse.rest.authorization.enabled=true","lakehouse.rest.authorization.service-admins[0]=alice",
        "lakehouse.rest.authorization.bootstrap-principal=alice","ontology.mcp.application=agent","ontology.mcp.secret=fixture"})
@ActiveProfiles("test")
class BusinessMcpTests {
    @Autowired MockMvc mvc;
    @Autowired BusinessSemanticService service;
    private final String domain = "d"+UUID.randomUUID();

    @AfterEach void clear() { RequestContext.clear(); }

    private long revision() {
        RequestContext.setPrincipal("alice");
        return service.board(domain,true,Long.MAX_VALUE,null,null).domain().revision();
    }

    private void grant(String actor, Right... rights) {
        service.change(domain,new Command(revision(),Action.GRANT,null,null,null,null,actor,Set.of(rights)));
    }

    private JsonNode rpc(String actor,String method,Object params) throws Exception {
        var res = mvc.perform(post("/api/mcp/ontology").header("Authorization","Bearer "+actor)
                .header("X-Ontology-Key","fixture").contentType("application/json")
                .content(Json.write(Map.of("jsonrpc","2.0","id",1,"method",method,"params",params))))
                .andReturn().getResponse();
        assertEquals(200,res.getStatus(),res.getContentAsString());
        return Json.readTree(res.getContentAsString());
    }

    private JsonNode call(String actor,String tool,Object args) throws Exception {
        var res = rpc(actor,"tools/call",Map.of("name","ontology_"+tool,"arguments",args));
        if (res.has("error")) return res;
        return Json.readTree(res.path("result").path("content").get(0).path("text").asString());
    }

    @Test void toolsEnforceBothPrincipals() throws Exception {
        RequestContext.setPrincipal("alice");
        service.create(domain,"alice");
        grant("bob",Right.PUBLISH);
        grant("agent",Right.READ);
        assertEquals(403,mvc.perform(post("/api/mcp/ontology").header("Authorization","Bearer alice")
                .contentType("application/json").content("{}")).andReturn().getResponse().getStatus());
        assertTrue(rpc("alice","initialize",Map.of()).has("result"));
        assertEquals(5,rpc("alice","tools/list",Map.of()).path("result").path("tools").size());
        var args = Map.of("domain",domain,"key","orders","name","Orders","revision",revision());
        assertTrue(call("alice","create_page",args).has("error"));
        grant("agent",Right.CONTRIBUTE,Right.FEEDBACK);
        var draft = Map.of("domain",domain,"key","orders","name","Orders","revision",revision());
        assertEquals("DRAFT",call("alice","create_page",draft).path("state").asString());
        assertTrue(call("alice","publish",args).has("error"));
        service.change(domain,new Command(revision(),Action.SUBMIT,"orders",1,null,null,null,null));
        long revision = revision();
        RequestContext.setPrincipal("bob");
        service.change(domain,new Command(revision,Action.PUBLISH,"orders",1,null,"ok",null,null));

        var query = Map.of("domains",List.of(domain),"query","Orders","offset",0,"limit",1);
        var asset = Map.of("domain",domain,"key","orders");
        var page = call("alice","search",query);
        assertEquals(1,page.path("total").asInt());
        assertEquals(1,page.get("hits").size());
        var empty = call("alice","search",Map.of("domains",List.of(domain),"offset",1,"limit",1));
        assertEquals(0,empty.get("hits").size());
        assertEquals(1,empty.get("total").asInt());
        assertTrue(page.toString().contains("/console/business?domain="+domain));
        assertFalse(page.toString().contains("credential"));
        assertEquals("Orders",call("alice","get_asset_info",asset).get("name").asString());
        assertTrue(call("alice","list_domains",Map.of()).toString().contains(domain));
        var feedback = Map.of("domain",domain,"requestId",page.get("requestId").asString(),
                "key","orders","number",1,"problem","口径变动");
        assertTrue(call("alice","submit_feedback",feedback).has("ticket"));
        assertTrue(call("alice","submit_feedback",Map.of("domain",domain,"requestId",page.get("requestId").asString(),
                "citations",List.of(Map.of("key","orders","number",1)))).has("accepted"));
        grant("eve",Right.CONTRIBUTE,Right.FEEDBACK);
        assertTrue(call("eve","submit_feedback",feedback).has("error"));
        grant("eve");
        for (var actor : List.of("eve","alice")) {
            if (actor.equals("alice")) grant("agent");
            assertFalse(call(actor,"list_domains",Map.of()).toString().contains(domain));
            assertTrue(call(actor,"search",query).has("error"));
            assertTrue(call(actor,"get_asset_info",asset).has("error"));
            assertTrue(call(actor,"create_page",Map.of("domain",domain,"key","other","name","Other",
                    "revision",revision())).has("error"));
            assertTrue(call(actor,"submit_feedback",feedback).has("error"));
        }
    }
}
