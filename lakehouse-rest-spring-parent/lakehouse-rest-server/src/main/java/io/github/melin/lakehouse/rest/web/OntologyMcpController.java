package io.github.melin.lakehouse.rest.web;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.config.RestServerProperties;
import io.github.melin.lakehouse.rest.service.BusinessIssueService;
import io.github.melin.lakehouse.rest.service.BusinessSearchService;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService;
import io.github.melin.lakehouse.rest.support.ApiException;
import io.github.melin.lakehouse.rest.support.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** 无会话 Streamable HTTP。应用密钥不作为目录令牌，也不能指定代行的用户。 */
@RestController
@RequiredArgsConstructor
public class OntologyMcpController {
    private static final String PROTOCOL = "2025-06-18";
    private final BusinessSearchService search;
    private final BusinessSemanticService business;
    private final BusinessIssueService issues;
    private final RestServerProperties properties;
    @Value("${ontology.mcp.application:}")
    private String application;
    @Value("${ontology.mcp.secret:}")
    private String secret;

    private static Map<String,Object> tool(String name, String description, String required, String fields) {
        var schema = new TreeMap<String,Object>();
        for (String field : fields.split(" ")) {
            if (field.isEmpty()) continue;
            String[] pair = field.split(":");
            schema.put(pair[0], switch (pair[1]) {
                case "list" -> Map.of("type","array","items",Map.of("type","string"));
                case "citations" -> Map.of("type","array","items",Map.of("type","object",
                        "required",List.of("key","number"),"properties",Map.of("key",Map.of("type","string"),
                                "number",Map.of("type","integer"))));
                default -> Map.of("type",pair[1]);
            });
        }
        return Map.of("name","ontology_"+name,"description",description,"inputSchema",Map.of(
                "type","object","additionalProperties",false,"properties",schema,
                "required",required.isEmpty() ? List.of() : List.of(required.split(" "))));
    }

    private static final List<?> TOOLS = List.of(
            tool("list_domains","列出应用和用户共同可见的业务域","",""),
            tool("search","检索已发布定义，返回请求编号和可引用版本","domains limit",
                    "domains:list query:string offset:integer limit:integer eventId:string"),
            tool("get_asset_info","按稳定标识读取业务定义及可见的资产名称","domain key","domain:string key:string"),
            tool("create_page","创建术语初稿，不发布","domain key name revision",
                    "domain:string key:string name:string description:string revision:integer"),
            tool("submit_feedback","提供 problem、key、number 创建工单，或用 citations 数组回传引用及可选评价",
                    "domain requestId","domain:string requestId:string key:string number:integer problem:string citations:citations rating:string"));

    private record Input(String domain,String key,String name,String description,Long revision,
                         String requestId,Integer number,String problem,Set<Ref> citations,
                         BusinessSearchService.Rating rating) {}

    private Object call(String name, JsonNode args) {
        if (name.equals("ontology_list_domains")) return search.domains(application);
        if (name.equals("ontology_search"))
            return search.search(Json.read(args.toString(),BusinessSearchService.Search.class),application);
        Input a = Json.read(args.toString(),Input.class);
        if (a.domain()==null) throw ApiException.badRequest("Domain required");
        return switch (name) {
            case "ontology_get_asset_info" -> search.asset(a.domain(),a.key(),application);
            case "ontology_create_page" -> {
                search.access(a.domain(),application,Right.CONTRIBUTE);
                var draft = new Definition(Kind.TERM,a.name(),List.of(),a.description(),null,null,null,null,
                        null,List.of(),null,null,null,null,null);
                var saved = business.change(a.domain(),new Command(a.revision(),Action.SAVE,a.key(),1,draft,null,null,null));
                yield Map.of("state","DRAFT","revision",saved.revision());
            }
            case "ontology_submit_feedback" -> {
                if (a.problem()!=null && a.number()!=null && a.citations()==null) {
                    yield Map.of("ticket",issues.report(a.domain(),application,new BusinessIssueService.Report(
                            a.requestId(),new Ref(a.key(),a.number()),a.problem())));
                }
                if (a.problem()!=null) throw ApiException.badRequest("Invalid feedback");
                search.answer(a.domain(),a.requestId(),application,new BusinessSearchService.Answer(a.citations(),a.rating()));
                yield Map.of("accepted",true);
            }
            default -> throw ApiException.badRequest("Unknown tool");
        };
    }

    private Object result(String method, JsonNode params) {
        return switch (method) {
            case "initialize" -> Map.of("protocolVersion",PROTOCOL,"capabilities",Map.of("tools",Map.of()),
                    "serverInfo",Map.of("name","lakehouse-ontology","version","1.0"));
            case "ping" -> Map.of();
            case "tools/list" -> Map.of("tools",TOOLS);
            case "tools/call" -> {
                var value = call(params.path("name").asString(""),params.path("arguments"));
                yield Map.of("content",List.of(Map.of("type","text","text",Json.write(value))));
            }
            default -> null;
        };
    }

    @PostMapping(value="/api/mcp/ontology",consumes="application/json",produces="application/json")
    public ResponseEntity<?> rpc(@RequestHeader(value="X-Ontology-Key",defaultValue="") String key,
            @RequestHeader(value="Origin",required=false) String origin,
            @RequestHeader(value="MCP-Protocol-Version",required=false) String protocol,@RequestBody JsonNode body) {
        if (origin!=null || !RequestContext.authenticated() || !properties.getAuthorization().isEnabled()
                || application.isBlank() || application.equalsIgnoreCase(RequestContext.principal())
                || secret.isBlank() || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),key.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if (protocol!=null && !PROTOCOL.equals(protocol)) return ResponseEntity.badRequest().build();
        if (!"2.0".equals(body.path("jsonrpc").asString("")) || !body.path("method").isString())
            return ResponseEntity.badRequest().build();
        if (!body.has("id")) return ResponseEntity.accepted().build();
        Map<String,Object> response = new HashMap<>();
        response.put("jsonrpc","2.0");
        response.put("id",body.get("id"));
        try {
            Object result = result(body.get("method").asString(),body.path("params"));
            if (result==null) response.put("error",Map.of("code",-32601,"message","Method not found"));
            else response.put("result",result);
        } catch (ApiException denied) {
            response.put("error",Map.of("code",-32001,"message","Tool unavailable or request rejected"));
        } catch (IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
            response.put("error",Map.of("code",-32602,"message","Invalid arguments"));
        }
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(response);
    }
}
