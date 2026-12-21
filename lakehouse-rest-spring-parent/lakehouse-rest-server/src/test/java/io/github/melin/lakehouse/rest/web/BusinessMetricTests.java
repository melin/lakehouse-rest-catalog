package io.github.melin.lakehouse.rest.web;

import static io.github.melin.lakehouse.rest.service.BusinessSemanticService.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.melin.lakehouse.rest.config.RequestContext;
import io.github.melin.lakehouse.rest.domain.entity.*;
import io.github.melin.lakehouse.rest.domain.repo.*;
import io.github.melin.lakehouse.rest.dto.DataPolicyDtos.PolicyUpsertRequest;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.PermissionAssignment;
import io.github.melin.lakehouse.rest.dto.PermissionDtos.PermissionResource;
import io.github.melin.lakehouse.rest.service.PermissionManagementService;
import io.github.melin.lakehouse.rest.service.TablePreviewService;
import io.github.melin.lakehouse.rest.service.AssetSearchService;
import io.github.melin.lakehouse.rest.service.BusinessMetricService;
import io.github.melin.lakehouse.rest.service.BusinessSemanticService;
import io.github.melin.lakehouse.rest.service.DataPolicyService;
import io.github.melin.lakehouse.rest.support.Json;
import io.github.melin.lakehouse.rest.support.QualityRuleContract;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.apache.iceberg.types.Types;
import org.apache.paimon.data.BinaryString;
import org.apache.paimon.data.GenericRow;
import org.apache.paimon.fs.local.LocalFileIO;
import org.apache.paimon.schema.FileSystemSchemaManager;
import org.apache.paimon.schema.Schema;
import org.apache.paimon.table.FileStoreTable;
import org.apache.paimon.table.FileStoreTableFactory;
import org.apache.paimon.types.DataTypes;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","spring.datasource.url=jdbc:h2:mem:payment;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "lakehouse.rest.authorization.enabled=true","lakehouse.rest.auth.enabled=true",
        "lakehouse.rest.authorization.bootstrap-principal=alice",
        "lakehouse.rest.auth.tokens[0]=alice","lakehouse.rest.auth.tokens[1]=A",
        "lakehouse.rest.authorization.service-admins[0]=alice","lakehouse.rest.policy.enabled=true"})
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@ActiveProfiles("test")
class BusinessMetricTests {
    @Autowired BusinessSemanticService business;
    @Autowired BusinessMetricService metrics;
    @Autowired CatalogRepository catalogs;
    @Autowired DatabaseRepository databases;
    @Autowired TableRepository tables;
    @Autowired DataPolicyService policies;
    @Autowired DataPolicyRepository policyRows;
    @Autowired MockMvc mvc;
    @org.springframework.boot.test.web.server.LocalServerPort int port;

    private void console(String expected) throws Exception {
        if (!"true".equals(System.getenv("METRIC_BROWSER"))) return;
        var script = Path.of("..","..","scripts","test-business-metric.cjs").toAbsolutePath().normalize();
        var process = new ProcessBuilder("node",script.toString(),String.valueOf(port),expected)
                .redirectErrorStream(true).start();
        process.getInputStream().transferTo(System.out);
        assertEquals(0,process.waitFor());
    }
    @Autowired PermissionManagementService permissions;
    @Autowired TablePreviewService reader;
    @Autowired QualityRuleController rules;
    @Autowired QualityRunController quality;
    @Autowired QualityRunRepository runs;
    @MockitoBean QualityProfileDispatch dispatch;

    @AfterEach void clear() { RequestContext.clear(); }
    private long revision;
    private void publish(String key, String json) {
        var definition = Json.read(json,Definition.class);
        business.change("sales",new Command(revision++,Action.SAVE,key,1,definition,null,null,null));
        business.change("sales",new Command(revision++,Action.SUBMIT,key,1,null,null,null,null));
        RequestContext.setPrincipal("bob");
        business.change("sales",new Command(revision++,Action.PUBLISH,key,1,null,"verified",null,null));
        RequestContext.setPrincipal("alice");
    }

    private void definitions() {
        business.create("sales","alice");
        business.change("sales",new Command(revision++,Action.GRANT,null,null,null,null,"bob",Set.of(Right.PUBLISH)));
        business.change("sales",new Command(revision++,Action.GRANT,null,null,null,null,"A",Set.of(Right.READ)));
        publish("orders","""
            {"kind":"ENTITY","name":"订单","binding":{"catalogId":"ice","tableId":"orders","fieldId":1}}
            """);
        publish("customers","""
            {"kind":"ENTITY","name":"客户","binding":{"catalogId":"pcm","tableId":"customers","fieldId":0}}
            """);
        publish("relation","""
            {"kind":"RELATION","name":"下单客户","cardinality":"MANY_TO_ONE","dependencies":["orders","customers"]}
            """);
        publish("status","""
            {"kind":"DIMENSION","name":"付款状态","binding":{"catalogId":"ice","tableId":"orders","fieldId":2}}
            """);
        publish("test","""
            {"kind":"DIMENSION","name":"测试账号","binding":{"catalogId":"pcm","tableId":"customers","fieldId":1}}
            """);
        publish("paid","""
            {"kind":"METRIC","name":"支付客户数","grain":"客户","aggregate":"PAID_CUSTOMERS",
             "binding":{"catalogId":"ice","tableId":"orders","fieldId":1},"timeField":3,
             "dependencies":["relation","status","test"]}
            """);
    }

    private void register(String catalog, String format, String name, String location, String doc, String metadata) {
        var c = new CatalogEntity();
        c.setId(catalog);
        c.setPrefix(catalog);
        c.setCatalogFormat(format);
        c.setWarehouse(location);
        c.setAllowedLocations(List.of(location));
        c.markCreated("alice",1);
        catalogs.saveAndFlush(c);
        var db = new DatabaseEntity();
        db.setId(catalog);
        db.setCatalogId(catalog);
        db.setName("sales");
        db.markCreated("alice",1);
        databases.saveAndFlush(db);
        var t = new TableEntity();
        t.setId(name);
        t.setName(name);
        t.setCatalogId(catalog);
        t.setDatabaseId(catalog);
        t.setPath(location);
        t.setSchemaDoc(doc);
        t.setMetadataLocation(metadata);
        t.markCreated("alice",1);
        tables.saveAndFlush(t);
    }

    private String profile(String catalog,String table,String column,long snapshot,long size) {
        var rule = rules.create(catalog,new QualityRuleController.Publication(table,"complete",null,
                QualityRuleContract.Dimension.COMPLETENESS,QualityRuleContract.Action.FLAG,"ERROR",column,null,true,null,null));
        String id = UUID.randomUUID().toString();
        String token = UUID.randomUUID().toString();
        quality.request(catalog,new QualityRunController.Request(id,table,"snapshot:"+snapshot,true),token);
        // 仅替代远程派发。用已知行数核对读取完整性，按实际规则计算后走正式回写。
        var data = reader.sample(reader.resolve(table),List.of(column),100);
        assertEquals(snapshot,data.snapshotId());
        assertEquals(size,data.rows().size());
        var compiled = new QualityRuleContract.Rule(rule.ruleId(),rule.definition().action(),rule.definition().predicate());
        long passed = data.rows().stream().filter(row -> QualityRuleContract.evaluateRow(List.of(compiled),
                Map.of(column,row.get(0))).findings().get(0).outcome()==QualityRuleContract.Outcome.PASS).count();
        assertEquals(size,passed);
        var counts = new QualityRuleContract.RuleCounts(passed,0,0,0);
        var result = new QualityRunController.Result(QualityRunController.Execution.SUCCEEDED,
                QualityRunController.Commit.NOT_APPLICABLE,null,
                List.of(new QualityRunController.RuleResult(rule.ruleId(),1,counts)),
                new QualityRunController.BatchCounts(size,0,0,null),null);
        assertEquals("PASS",quality.finish(catalog,id,result,token).qualityVerdict());
        return id;
    }

    private long orders(Path dir) throws Exception {
        var schema = new org.apache.iceberg.Schema(Types.NestedField.optional(1,"customer",Types.StringType.get()),
                Types.NestedField.required(2,"status",Types.StringType.get()),
                Types.NestedField.required(3,"paid_at",Types.TimestampType.withZone()));
        var live = new org.apache.iceberg.hadoop.HadoopTables(new org.apache.hadoop.conf.Configuration())
                .create(schema,dir.resolve("orders").toUri().toString());
        var output = live.io().newOutputFile(dir.resolve("orders.parquet").toUri().toString());
        var writer = org.apache.iceberg.parquet.Parquet.write(output).schema(schema)
                .createWriterFunc(org.apache.iceberg.data.parquet.GenericParquetWriter::create)
                .<org.apache.iceberg.data.Record>build();
        var end = YearMonth.now(ZoneId.of("Asia/Shanghai")).atDay(1).atStartOfDay(ZoneId.of("Asia/Shanghai"));
        var start = end.minusMonths(1).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
        try (writer) {
            for (String key : new String[]{"A","A","B","test",null,"","early","late","failed"}) {
                var row = org.apache.iceberg.data.GenericRecord.create(schema);
                row.setField("customer",key);
                row.setField("status","failed".equals(key)?"FAILED":"SUCCESS");
                row.setField("paid_at","early".equals(key)?start.minusSeconds(1):"late".equals(key)?
                        end.toOffsetDateTime():"B".equals(key)?end.minusSeconds(1).toOffsetDateTime():start);
                writer.add(row);
            }
        }
        live.newAppend().appendFile(org.apache.iceberg.DataFiles.builder(live.spec()).withPath(output.location())
                .withFileSizeInBytes(writer.length()).withMetrics(writer.metrics()).build()).commit();
        var metadata = ((org.apache.iceberg.BaseTable)live).operations().current();
        register("ice","ICEBERG","orders",live.location(),org.apache.iceberg.SchemaParser.toJson(schema),
                metadata.metadataFileLocation());
        return live.currentSnapshot().snapshotId();
    }

    private static void append(FileStoreTable table,String... names) throws Exception {
        var builder = table.newBatchWriteBuilder();
        try (var write = builder.newWrite()) {
            for (String name : names)
                write.write(GenericRow.of(name==null?null:BinaryString.fromString(name),"test".equals(name)));
            var messages = write.prepareCommit();
            try (var commit = builder.newCommit()) { commit.commit(messages); }
        }
    }

    private FileStoreTable customers(Path dir) throws Exception {
        var schema = Schema.newBuilder().column("customer",DataTypes.STRING()).column("is_test",DataTypes.BOOLEAN())
                .option("bucket","-1").option("file.format","parquet").build();
        var io = LocalFileIO.create();
        var path = new org.apache.paimon.fs.Path(dir.resolve("customers").toUri().toString());
        var stored = new FileSystemSchemaManager(io,path).createTable(schema);
        var table = FileStoreTableFactory.create(io,path,stored);
        append(table,"A","B","test","early","late","failed","",null);
        register("pcm","PAIMON","customers",path.toString(),stored.toString(),null);
        return table;
    }

    private BusinessMetricService.Result execute() { return metrics.execute("sales","paid",1); }

    @Test void realPayments(@TempDir Path dir) throws Exception {
        RequestContext.setPrincipal("alice");
        long snapshot = orders(dir);
        var customers = customers(dir);
        var customersSelect = new PermissionResource("TABLE","sales","customers",null,null);
        var ordersSelect = new PermissionResource("TABLE","sales","orders",null,null);
        for (var principal : List.of("A","bob")) {
            permissions.grant("ice",new PermissionAssignment(ordersSelect,"SELECT",principal,null,null));
            permissions.grant("pcm",new PermissionAssignment(customersSelect,"SELECT",principal,null,null));
        }
        definitions();
        assertEquals("QUALITY_UNAVAILABLE",execute().reason());
        var run = profile("ice","orders","status",snapshot,9);
        profile("pcm","customers","is_test",customers.latestSnapshot().orElseThrow().id(),8);
        var result = execute();
        assertEquals(2,result.value(),result.toString());
        assertEquals(Long.toString(snapshot),result.inputs().get(0).snapshot());
        assertEquals(run,result.inputs().get(0).profile());
        addTickets(dir);
        verifyAssetSearch();
        var adminSearch = mvc.perform(post("/api/management/v1/asset-search/query")
                .header("Authorization","Bearer alice").contentType("application/json")
                .content(Json.write(Map.of("query","不存在的对象","kind","TABLE")))).andReturn().getResponse();
        assertEquals(200,adminSearch.getStatus(),adminSearch.getContentAsString());
        var stats = Json.readTree(adminSearch.getContentAsString()).path("stats");
        assertEquals(1,stats.path("misses").asInt());
        assertFalse(stats.toString().contains("alice"));
        RequestContext.setPrincipal("alice");
        assertEquals(2,execute().value());
        policies.upsert("pcm","sales","customers",Json.read("""
            {"rowFilter":{"op":"eq","left":{"col":"customer"},"right":{"principal":true}},"subjects":["A"]}
            """,PolicyUpsertRequest.class),"alice");
        var response = mvc.perform(post("/api/management/v1/business-domains/sales/metrics/paid/versions/1/execute")
                .header("Authorization","Bearer A")).andReturn().getResponse();
        assertEquals(200,response.getStatus(),response.getContentAsString());
        assertEquals(1,Json.readTree(response.getContentAsString()).path("value").asInt(),response.getContentAsString());
        RequestContext.setPrincipal("alice");
        console("1");
        // 模拟更新的策略语法已经落库，当前执行器不能求值，禁止降级成无过滤或零值。
        var policy = policyRows.findAll().stream().filter(p -> "customers".equals(p.getTableName())).findFirst().orElseThrow();
        policy.setRowFilterJson("{\"op\":\"unsupported_policy\"}");
        policyRows.saveAndFlush(policy);
        RequestContext.setPrincipal("A");
        var blocked = execute();
        assertEquals("POLICY_OR_ENGINE_UNAVAILABLE",blocked.reason());
        assertEquals("支付客户数",blocked.definition().name());
        assertFalse(Json.readTree(Json.write(blocked)).has("value"));
        console("blocked");
        RequestContext.setPrincipal("alice");
        permissions.revoke("ice",new PermissionAssignment(ordersSelect,"SELECT","A",null,null));
        RequestContext.setPrincipal("A");
        assertEquals(0,find("支付客户数","METRIC").total());
        assertEquals(0,find("orders","TABLE").total());
        assertEquals(1,find("customer","COLUMN").total());
        assertEquals(403,assertThrows(io.github.melin.lakehouse.rest.support.ApiException.class,this::execute).getStatus());
        var denied = mvc.perform(post("/api/management/v1/business-domains/sales/metrics/paid/versions/1/execute")
                .header("Authorization","Bearer A")).andReturn().getResponse();
        assertEquals(403,denied.getStatus(),denied.getContentAsString());
        assertFalse(denied.getContentAsString().contains("支付客户数"));
        RequestContext.setPrincipal("alice");
        var evidence = runs.findById(run).orElseThrow();
        evidence.setEvaluatedAt(1);
        runs.saveAndFlush(evidence);
        assertEquals("QUALITY_UNAVAILABLE",execute().reason());
        assertNull(execute().value());
        append(customers,"B");
        assertEquals("DUPLICATE_CUSTOMER",execute().reason());
        assertNull(execute().value());
    }

    private AssetSearchService.Result find(String word, String kind) {
        return assets.search(new AssetSearchService.Query(word,
                AssetSearchService.Kind.valueOf(kind),
                null,null,null,null,0,20));
    }

    @Autowired AssetSearchService assets;

    private void verifyAssetSearch() {
        assertEquals(1,find("tickets","TABLE").total());
        var columns = find("customer","COLUMN").hits();
        var formats = columns.stream().map(h -> h.format()).collect(java.util.stream.Collectors.toSet());
        assertTrue(formats.containsAll(List.of("PAIMON","ICEBERG")),columns.toString());
        if (System.getenv("METRIC_LANCE_PYTHON") != null) assertTrue(formats.contains("LANCE"),columns.toString());
        RequestContext.setPrincipal("A");
        assertEquals(0,find("tickets","TABLE").total());
        assertEquals(Set.of("PAIMON","ICEBERG"),find("customer","COLUMN").hits().stream()
                .map(h -> h.format()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(2,find("customer","COLUMN").total());
        assertEquals(1,find("支付客户数","METRIC").total());
        RequestContext.setPrincipal("alice");
    }

    private void addTickets(Path dir) throws Exception {
        var path = dir.resolve("tickets.lance");
        String python = System.getenv("METRIC_LANCE_PYTHON");
        if (python!=null) {
            var process = new ProcessBuilder(python,"-c","""
                import sys, lance, pyarrow as pa
                ds=lance.write_dataset(pa.table({'customer':['A']*5}),sys.argv[1])
                assert ds.count_rows()==5
                """,path.toString()).redirectErrorStream(true).start();
            process.getInputStream().transferTo(System.out);
            assertEquals(0,process.waitFor());
        }
        register("support","LANCE","tickets",path.toUri().toString(),null,null);
    }
}
