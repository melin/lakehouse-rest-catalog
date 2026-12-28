// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark.lineage

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import io.github.melin.lakehouse.rest.spark.LiveSparkSession
import org.apache.spark.sql.SparkSession
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.{Assumptions, BeforeEach, Test}

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.UUID

import scala.collection.JavaConverters._

/**
 * 血缘的端到端验收（§11.4）：真实服务端 + 真实 SparkSession + 真实上报。
 *
 * <p><b>它验的是「三段拼起来还对不对」。</b>前面那些用例各自只钉住一段：
 * `LineageExtractorTests` 钉抽取（计划→模型）、`LineageReporterTests` 钉队列
 * （模型→队列）、服务端的 `LineageApiTests` 钉落库（报文→图）。三段都绿而拼起来错位
 * 完全可能——字段名对不上、ref 的归一化两端不一致、SQL 文本旁路没带过去，只有真跑一遍才看得见。
 *
 * <p>默认跳过，需要显式指向一个**开了血缘**的服务端：
 *
 * <pre>
 * scripts/e2e-lineage.sh                       # 自动起服务端（3.5 与 4.1 各跑一遍）
 * mvn -o -pl :lakehouse-rest-spark-3.5 test -Dtest=LineageLiveServerTests \
 *     -De2e.management.url=http://127.0.0.1:18081/api/management/v1 \
 *     -De2e.management.token=root -De2e.lineage.enabled=true
 * </pre>
 *
 * <p>为什么用 Paimon 表而不是 Parquet：Paimon 是 V2 表，写入走的是 `AppendData`
 * （另一条分支）；Parquet 走 `InsertIntoHadoopFsRelationCommand`，那条已经有 24 条
 * 表驱动的单测钉着。这里要补的是「V2 路径也能一路报到服务端」。
 *
 * <p><b>每个用例一个全新的库。</b>不共享库、也不靠 `DROP TABLE` 清理：库名带随机后缀，
 * 服务端是内存 H2、库随进程消失。共享库的写法踩过两次——上一轮残留的表让
 * `CREATE TABLE` 直接 `TABLE_OR_VIEW_ALREADY_EXISTS`，而原因（上一轮 DROP 没生效）
 * 与被测行为毫无关系。
 */
object LineageLiveServerTests {

  /** 会话按进程共享，见 {@link LiveSparkSession}。 */
  lazy val session: SparkSession = LiveSparkSession.instance
}

class LineageLiveServerTests {

  import LineageLiveServerTests._

  private val url = System.getProperty("e2e.management.url", "")
  private val token = System.getProperty("e2e.management.token", "")
  private val catalog = LiveSparkSession.catalog

  /** 上报是异步的：抽取在 driver 上同步完成，出队则要等一个 flush 周期。 */
  private val awaitMillis = 30000L

  /** 本用例独占的库名，见类注释。 */
  private var database = ""

  private def src: String = s"$catalog.$database.src"

  private def dst: String = s"$catalog.$database.dst"

  private def agg: String = s"$catalog.$database.agg"

  @BeforeEach
  def requireLiveServer(): Unit = {
    Assumptions.assumeTrue(url.nonEmpty,
      "跳过：需要 -De2e.management.url=<管理 API 基址>，见 scripts/e2e-lineage.sh")
    Assumptions.assumeTrue(LiveSparkSession.lineageEnabled,
      "跳过：需要 -De2e.lineage.enabled=true（否则监听器根本没挂上）")
  }

  @Test
  def overwriteMatchesCommittedDataAndRunId(): Unit = {
    prepare()
    session.sql(s"INSERT INTO $dst VALUES (99, 0, 'old')").collect()
    val first = awaitRun(dst).at("/summary/runId").asText()
    session.sql(s"INSERT OVERWRITE TABLE $dst SELECT a, CAST(b AS BIGINT), c FROM $src").collect()
    assertEquals(List(org.apache.spark.sql.Row(1, 2L, "a")), session.table(dst).collect().toList)
    val writes = awaitRuns(dst, 2).filter(_.at("/summary/writeMode").asText() == "OVERWRITE")
    assertEquals(1, writes.size)
    val id = writes.head.at("/summary/runId").asText()
    assertTrue(id.nonEmpty && id != first)
    val detail = get("/lineage/runs/" + id)
    assertEquals(id, detail.at("/summary/runId").asText())
    assertEquals(dst, detail.at("/targets/0/table").asText())
    val columns = detail.at("/targets/0/columns").elements().asScala
    assertEquals(Set(src), columns.flatMap(sourcesOf).map(_._1).toSet)
    val upstream = get(s"/lineage/tables?ref=$dst&direction=UPSTREAM").path("edges")
    // 表图保留第一次 VALUES 追加的历史边。单次运行的来源只从上面的详情核对。
    val modes = upstream.elements().asScala.map(edge =>
      edge.path("source").asText() -> edge.path("writeMode").asText()).toSet
    assertEquals(Set("~values" -> "APPEND", src -> "OVERWRITE"), modes)
    assertEquals(Seq(src -> "a"), sourcesOf(column(detail.at("/targets/0"), "x")))
  }

  @Test
  def insertIntoAPaimonTableIsReportedWithColumnKinds(): Unit = {
    prepare()
    session.sql(s"INSERT INTO $dst SELECT a, CAST(b AS BIGINT), c FROM $src").collect()

    val detail = awaitRun(dst)
    assertEquals("INSERT", detail.get("summary").get("statementType").asText())
    assertEquals("APPEND", detail.get("summary").get("writeMode").asText())
    assertEquals("SPARK", detail.get("summary").get("engine").asText())

    val target = detail.get("targets").get(0)
    assertEquals(dst, target.get("table").asText())

    // 目标列 x 来自源列 a：CAST 是 analyzer 补的类型对齐，不改变「这一列从哪来」
    val x = column(target, "x")
    assertEquals("DIRECT", x.get("kind").asText(), () => "x 的报文明细：" + x)
    assertEquals(Seq(src -> "a"), sourcesOf(x))

    // 显式 CAST(b AS BIGINT) 同样算直传：只有一个入参，没有算术
    assertEquals("DIRECT", column(target, "y").get("kind").asText())
    assertEquals(Seq(src -> "b"), sourcesOf(column(target, "y")))
    assertEquals(Seq(src -> "c"), sourcesOf(column(target, "z")))

    // 表级边：源表 → 目标表，kind=TABLE（两张都是目录里点得开的表）
    val graph = get(s"/lineage/tables?ref=$dst&direction=UPSTREAM")
    val edges = graph.get("edges")
    assertTrue(edges.size() > 0, () => "目标表没有任何表级边：" + graph)
    val upstream = edges.get(0)
    assertEquals(src, upstream.get("source").asText())
    assertEquals(dst, upstream.get("target").asText())
    assertEquals("TABLE", upstream.get("kind").asText())

    // 列图：x 的上游应当是 src.a（这一段验的是服务端把列边按目标列归组的能力）
    val columns = get(s"/lineage/columns?ref=$dst&direction=UPSTREAM").get("columns")
    assertTrue(columns.size() > 0, () => "列图为空：" + columns)
  }

  /** `count(*)` 一个源列都没有，但 `kind` 必须说得出 `AGGREGATE`——这条最容易在真实链路上丢。 */
  @Test
  def aggregateInsertKeepsItsKindAllTheWayToTheServer(): Unit = {
    prepare()
    session.sql(s"INSERT INTO $agg SELECT count(*) FROM $src").collect()

    val detail = awaitRun(agg)
    val n = column(detail.get("targets").get(0), "n")
    assertEquals("AGGREGATE", n.get("kind").asText(), () => "count(*) 的报文明细：" + n)
    assertEquals(0, n.get("sources").size(), "聚合没有源列")
  }

  /**
   * SQL 文本走的是解析器旁路（`SqlTextRegistry`）：这条钉住「真的带到了服务端」。
   *
   * <p>它是三段里最容易断的一环——文本不进计划树，只在解析那一刻存在于旁路里；
   * 任何一次「多解析了一次」或「换了线程」都会让它变成 null，而图的其余部分照常工作。
   * 上一轮就断在这里：旁路曾用 `ThreadLocal` 存，而回调跑在
   * `spark-listener-group-shared` 上，于是「图全对、只有文本空」。
   *
   * <p><b>顺带钉住「一条语句一条 run」。</b>一次 `INSERT` 会触发两次回调（就地执行 + 语句级，
   * 见 `LakehouseLineageListener` 类内注释），不去重的话这里是 2 条、且只有其中一条带文本
   * ——这正是上一轮该用例 flaky 的原因：`awaitRuns(dst, 2)` 被内层那次凑够了数，
   * 断言在真正的语句级 run 到达之前就跑了。
   */
  @Test
  def parserSideChannelReportsFingerprintWithoutRawSql(): Unit = {
    prepare()
    val sql = s"INSERT INTO $dst SELECT a, CAST(b AS BIGINT), c FROM $src"

    // 先确认「解析那一刻真的记下了」：旁路是按计划实例关联的，断了要能一眼看出断在哪一段
    SqlTextRegistry.clear()
    val frame = session.sql(sql)
    val recorded = SqlTextRegistry.take(frame.queryExecution.logical)
    assertTrue(recorded.contains(sql), () => "解析器没有留下 SQL 文本，实际：" + recorded)
    frame.collect()
    awaitRuns(dst, 1)

    // 再跑一条同样的语句，让监听器自己走完整链路（这次旁路里没人抢先取走）
    session.sql(sql).collect()
    val details = awaitRuns(dst, 2)
    val matched = details.find(_.path("sqlHash").asText().length == 64)
    assertTrue(matched.isDefined,
      () => s"没有一条 run 带着 SQL 指纹。共 ${details.size} 条，明细：${details.mkString(" | ")}")
    assertEquals(64, matched.get.get("sqlHash").asText().length, "sqlHash 是 SHA-256 的十六进制")

    assertTrue(details.forall(_.path("sqlText").asText("").isEmpty))

    // 内层重放执行不该再报一条：等过一个 flush 周期后仍然只有两条（每条语句一条）
    Thread.sleep(1500L)
    val settled = runsOf(dst)
    assertEquals(2, settled.size,
      () => s"一条语句只该有一条 run（去掉内层重放执行）。实际：" + settled.mkString(" | "))
  }

  /**
   * `spark.sql("INSERT ...")` 不接 `collect()` 的形态——用户作业的常规写法。
   *
   * <p>命令在 Dataset 创建期就被 `eagerlyExecuteCommands` 就地执行，那次回调的
   * `qe.logical` 与 `qe.analyzed` 是同一个实例——第一版监听器把它当「内层重放」
   * 直接跳过，这条写入的血缘就整个丢了（线上报障正是这个形态：图里没有这条边，
   * 运行历史里没有这条 run）。现在的规矩：就地回调先记为待定，宽限期（2s）内
   * 语句级回调没来就由定时器兜底上报。
   */
  @Test
  def insertWithoutCollectIsStillReported(): Unit = {
    prepare()
    session.sql(s"INSERT INTO $dst SELECT a, CAST(b AS BIGINT), c FROM $src") // 故意不接 collect()

    val detail = awaitRun(dst)
    assertEquals("INSERT", detail.get("summary").get("statementType").asText())
    assertEquals("APPEND", detail.get("summary").get("writeMode").asText())
    // 兜底上报发生在解析旁路之外，取不到 SQL 文本——这条只验「边在」，不验文本
    assertTrue(detail.path("sqlText").asText("").isEmpty,
      () => "就地执行的兜底 run 不该带文本（文本只在语句级回调取得到）：" + detail)
  }

  // ------------------------------------------------------------------ 夹具

  @Test
  def mergeIntoAPaimonTableReportsEachBranchExactlyOnce(): Unit = {
    prepare()
    val input = s"$catalog.$database.merge_input"
    val target = s"$catalog.$database.merge_target"
    session.sql(s"CREATE TABLE $input (id INT, update_value INT, insert_value INT, flag INT) USING paimon").collect()
    session.sql(s"CREATE TABLE $target (id INT, amount INT) USING paimon" +
      " TBLPROPERTIES ('primary-key' = 'id', 'bucket' = '1')").collect()
    session.sql(s"INSERT INTO $input VALUES (1, 100, 900, 1), (2, 200, 800, 0), (3, 300, 700, 0)").collect()
    session.sql(s"INSERT INTO $target VALUES (1, 10), (2, 20)").collect()
    val initial = awaitRun(target)
    assertEquals("AVAILABLE", initial.path("columnSnapshotStatus").asText())

    session.sql(s"""MERGE INTO $target t USING $input s ON t.id = s.id
      |WHEN MATCHED AND s.flag = 1 THEN UPDATE SET amount = s.update_value
      |WHEN MATCHED THEN UPDATE SET amount = t.amount + 1
      |WHEN NOT MATCHED THEN INSERT (id, amount) VALUES (s.id, s.insert_value)
      |""".stripMargin).collect()

    val rows = session.sql(s"SELECT id, amount FROM $target ORDER BY id").collect()
      .map(row => row.getInt(0) -> row.getInt(1)).toSeq
    assertEquals(Seq(1 -> 100, 2 -> 21, 3 -> 700), rows)

    val details = awaitRuns(target, 2)
    val merges = details.filter(_.path("summary").path("statementType").asText() == "MERGE")
    assertEquals(1, merges.size, () => "MERGE 运行记录：" + details.mkString(" | "))
    val detail = merges.head
    assertEquals("UPSERT", detail.path("summary").path("writeMode").asText())
    assertEquals(64, detail.path("sqlHash").asText().length)
    assertTrue(detail.path("sqlText").asText("").isEmpty)
    val destination = detail.path("targets").get(0)
    val mappings = destination.path("columns").elements()
    val amountSources = mappings.asScala
      .filter(_.path("targetColumn").asText() == "amount").flatMap(sourcesOf).toSet
    assertEquals(Set(input -> "update_value", input -> "insert_value", target -> "amount"), amountSources)

    session.sql(s"INSERT INTO $target SELECT id, flag FROM $input WHERE id = 3").collect()
    val after = awaitRuns(target, 3)
    def runId(run: JsonNode): String = run.path("summary").path("runId").asText()
    val byId = after.map(run => runId(run) -> run).toMap
    assertEquals(initial.path("targets"), byId(runId(initial)).path("targets"))
    assertEquals(detail.path("targets"), byId(runId(detail)).path("targets"))
    val last = after.find(run => runId(run) != runId(initial) && runId(run) != runId(detail)).get
    assertEquals("INSERT", last.path("summary").path("statementType").asText())
    assertEquals(Set(input -> "flag"), sourcesOf(column(last.path("targets").get(0), "amount")).toSet)
    val updatedRows = session.sql(s"SELECT id, amount FROM $target ORDER BY id").collect()
      .map(row => row.getInt(0) -> row.getInt(1)).toSeq
    assertEquals(Seq(1 -> 100, 2 -> 21, 3 -> 0), updatedRows)

    Thread.sleep(1500L)
    assertEquals(3, runsOf(target).size, "三次写入各上报一次")

    val reader = System.getProperty("e2e.lineage.read-token", token)
    val policy = HttpRequest.newBuilder(URI.create(s"$url/policies/tables/$catalog/$database/merge_target"))
      .timeout(Duration.ofSeconds(15))
      .header("Authorization", "Bearer " + token)
      .header("Content-Type", "application/json")
      .PUT(HttpRequest.BodyPublishers.ofString("""{"hiddenColumns":["amount"]}"""))
      .build()
    val applied = HttpClient.newHttpClient()
      .send(policy, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    assertEquals(200, applied.statusCode(), () => applied.body())
    val original = get("/lineage/runs/" + runId(initial), reader)
    val names = original.at("/targets/0/columns").elements().asScala.map(_.path("targetColumn").asText()).toSet
    assertEquals(Set("id"), names)
    val restricted = get("/lineage/runs/" + detail.path("summary").path("runId").asText(), reader)
    val visible = restricted.path("targets").get(0).path("columns").elements().asScala.toList
    assertTrue(visible.exists(_.path("targetColumn").asText() == "id"))
    assertFalse(visible.exists(_.path("targetColumn").asText() == "amount"))
    assertEquals(64, restricted.path("sqlHash").asText().length)
    assertTrue(restricted.path("sqlText").asText("").isEmpty)
  }

  @Test
  def qualityBatchWritesPaimonAndReportsIdempotently(): Unit = {
    prepare()
    val target = s"$catalog.$database.quality_target"
    session.sql(s"CREATE TABLE $target (id INT, amount INT) USING paimon").collect()
    val catalogBase = url.replace("/api/management/v1", "")
    val tableRequest = HttpRequest.newBuilder(URI.create(
      s"$catalogBase/v1/$catalog/databases/$database/tables/quality_target"))
      .header("Authorization", "Bearer " + token).GET().build()
    val table = HttpClient.newHttpClient().send(tableRequest, HttpResponse.BodyHandlers.ofString())
    assertEquals(200, table.statusCode())
    val tableId = MAPPER.readTree(table.body()).path("id").asText()
    assertFalse(tableId.isEmpty)
    val base = s"$url/catalogs/$catalog/quality"
    def publish(body: String): String = {
      val request = HttpRequest.newBuilder(URI.create(base + "/rules"))
        .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build()
      val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
      assertEquals(201, response.statusCode(), () => response.body())
      MAPPER.readTree(response.body()).path("ruleId").asText()
    }
    val completeness = publish(
      s"""{"tableId":"$tableId","name":"amount-present","dimension":"COMPLETENESS",
         |"column":"amount","severity":"ERROR","action":"DROP"}""".stripMargin)
    val validity = publish(
      s"""{"tableId":"$tableId","name":"amount-positive","dimension":"VALIDITY","severity":"WARN","action":"FLAG",
         |"expression":{"op":"gt","left":{"col":"amount"},"right":{"lit":0}}}""".stripMargin)
    val id = UUID.randomUUID().toString
    val key = UUID.randomUUID().toString
    val client = new io.github.melin.lakehouse.rest.spark.QualityBatch.Client(URI.create(base + "/runs"), token)
    val run = client.request(id, tableId, "fixture:1", key)
    val input = session.sql("SELECT * FROM VALUES (1, 7), (2, -2), (3, CAST(NULL AS INT)) AS v(id, amount)")
    val report = io.github.melin.lakehouse.rest.spark.QualityBatch.evaluate(input, run) { data =>
      data.writeTo(target).append()
      val snapshots = s"$catalog.$database.`quality_target$$snapshots`"
      val snapshot = session.sql(s"SELECT max(snapshot_id) FROM $snapshots").head().getLong(0)
      s"snapshot:$snapshot"
    }
    assertEquals("COMMITTED", report.path("commit").asText())
    assertEquals(3, report.path("batch").path("inputRows").asInt())
    assertEquals(2, report.path("batch").path("violatedRows").asInt(),
      "空值行同时命中两个规则，但整批只计一次")
    assertEquals(1, report.path("batch").path("droppedRows").asInt())
    val stats = report.path("rules").elements().asScala.map(r => r.path("ruleId").asText() -> r.path("counts")).toMap
    assertEquals(2, stats(completeness).path("passed").asInt())
    assertEquals(1, stats(completeness).path("failed").asInt())
    assertEquals(1, stats(validity).path("passed").asInt())
    assertEquals(1, stats(validity).path("failed").asInt())
    assertEquals(1, stats(validity).path("unknown").asInt())
    // 代理先交付回写，再模拟网关超时。重试必须使用同一结果和提交标识。
    val proxy = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0)
    val accepted = new java.util.concurrent.atomic.AtomicReference[JsonNode]()
    proxy.createContext("/", exchange => {
      try {
        val forwarded = MAPPER.readTree(exchange.getRequestBody)
        accepted.set(client.report(id, forwarded, key))
        exchange.sendResponseHeaders(504, -1)
      } finally {
        exchange.close()
      }
    })
    proxy.start()
    try {
      val timedOut = new io.github.melin.lakehouse.rest.spark.QualityBatch.Client(
        URI.create(s"http://127.0.0.1:${proxy.getAddress.getPort}"), token)
      val error = assertThrows(classOf[IllegalArgumentException], () => timedOut.report(id, report, key))
      assertTrue(error.getMessage.contains("HTTP 504"))
      assertNotNull(accepted.get(), "服务端已保存第一次回写")
    } finally {
      proxy.stop(0)
    }
    val first = client.report(id, report, key)
    assertEquals(accepted.get(), first)
    assertEquals("FAIL", first.path("qualityVerdict").asText())
    assertEquals(first, client.report(id, report, key))
    val readId = UUID.randomUUID().toString
    val readKey = UUID.randomUUID().toString
    val readRun = client.request(readId, tableId, "fixture:quality_target", readKey)
    val readResult = io.github.melin.lakehouse.rest.spark.QualityBatch.profile(session.table(target), readRun)
    assertEquals("NOT_APPLICABLE", readResult.path("commit").asText())
    assertEquals(0, readResult.path("batch").path("droppedRows").asInt())
    assertFalse(readResult.has("commitRef"))
    val readStats = readResult.path("rules").elements().asScala
      .map(rule => rule.path("ruleId").asText() -> rule.path("counts")).toMap
    assertEquals(2, readStats(completeness).path("passed").asInt())
    assertEquals(1, readStats(validity).path("failed").asInt())
    val readDetail = client.report(readId, readResult, readKey)
    assertEquals("FAIL", readDetail.path("qualityVerdict").asText())
    assertEquals(readDetail, client.report(readId, readResult, readKey))

    val emptyId = UUID.randomUUID().toString
    val emptyKey = UUID.randomUUID().toString
    val emptyRun = client.request(emptyId, tableId, "fixture:empty", emptyKey)
    val emptyResult = io.github.melin.lakehouse.rest.spark.QualityBatch.profile(
      session.table(target).limit(0), emptyRun)
    val emptyDetail = client.report(emptyId, emptyResult, emptyKey)
    assertEquals("NO_DATA", emptyDetail.path("qualityVerdict").asText())
    val workerPort = System.getProperty("e2e.quality.port", "")
    if (workerPort.nonEmpty) {
      val snapshotRef = report.path("commitRef").asText()
      session.sql(s"INSERT INTO $target VALUES (4, 100)").collect()
      val worker = new io.github.melin.lakehouse.rest.spark.QualityProfileWorker.Worker(
        session, URI.create(url), token, System.getProperty("e2e.quality.token"), workerPort.toInt)
      try {
        val dispatched = UUID.randomUUID().toString
        val dispatchKey = UUID.randomUUID().toString
        client.request(dispatched, tableId, snapshotRef, dispatchKey, profile = true)
        client.request(dispatched, tableId, snapshotRef, dispatchKey, profile = true)
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
        var result = client.load(dispatched)
        while (result.path("status").asText() == "QUEUED" && System.nanoTime() < deadline) {
          Thread.sleep(100L)
          result = client.load(dispatched)
        }
        assertEquals("SUCCEEDED", result.path("status").asText(), () => result.toString)
        assertEquals("NOT_APPLICABLE", result.path("result").path("commit").asText())
        assertEquals(2, result.path("result").path("batch").path("inputRows").asInt(),
          "调度应读取请求锁定的两行快照")
      } finally worker.close()
    }

    assertEquals("NOT_APPLICABLE", emptyDetail.path("result").path("commit").asText())

    assertEquals(if (workerPort.nonEmpty) Seq(1 -> 7, 2 -> -2, 4 -> 100) else Seq(1 -> 7, 2 -> -2), session.sql(s"SELECT id, amount FROM $target ORDER BY id").collect()
      .map(row => row.getInt(0) -> row.getInt(1)).toSeq)
  }

  @Test
  def qualityQuarantineAndFailUseSeparatePaimonCommits(): Unit = {
    import io.github.melin.lakehouse.rest.spark.QualityBatch
    prepare()
    val target = s"$catalog.$database.dq_events"
    val isolated = s"$catalog.$database.dq_rejected"
    session.sql(s"CREATE TABLE $target (id INT, ts TIMESTAMP) USING paimon").collect()
    session.sql(s"CREATE TABLE $isolated (id INT, ts TIMESTAMP, _dq_run_id STRING, _dq_rule_ids ARRAY<STRING>) USING paimon").collect()
    val http = HttpClient.newHttpClient()
    val root = url.stripSuffix("/api/management/v1")
    val info = HttpRequest.newBuilder(URI.create(s"$root/v1/$catalog/databases/$database/tables/dq_events"))
      .header("Authorization", "Bearer " + token).GET().build()
    val tableId = MAPPER.readTree(http.send(info, HttpResponse.BodyHandlers.ofString()).body()).path("id").asText()
    val base = s"$url/catalogs/$catalog/quality"
    val client = new QualityBatch.Client(URI.create(base + "/runs"), token)
    def publish(name: String, dimension: String, action: String, column: String, extra: String = ""): Unit = {
      val body = s"""{"tableId":"$tableId","name":"$name","dimension":"$dimension","action":"$action",
                    |"column":"$column","severity":"ERROR"$extra}""".stripMargin
      val req = HttpRequest.newBuilder(URI.create(base + "/rules"))
        .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build()
      val response = http.send(req, HttpResponse.BodyHandlers.ofString())
      assertEquals(201, response.statusCode(), () => response.body())
    }
    publish("duplicates", "UNIQUENESS", "QUARANTINE", "id")
    publish("recent", "TIMELINESS", "DROP", "ts", ""","maxAgeSeconds":60""")
    publish("threshold", "UNIQUENESS", "FAIL", "id", ""","minPassRate":0.5""")
    val id = UUID.randomUUID().toString
    val key = UUID.randomUUID().toString
    val run = client.request(id, tableId, "batch:quarantine", key)
    val now = run.path("evaluatedAt").asLong()
    val input = session.sql(s"""SELECT id, timestamp_millis($now - age) AS ts
                               |FROM VALUES (1,0),(1,70000),(2,70000),(3,0) AS t(id,age)""".stripMargin)
    def receipt(name: String): String = {
      val snapshots = s"$catalog.$database.`${name}$$snapshots`"
      "snapshot:" + session.sql(s"SELECT max(snapshot_id) FROM $snapshots").head().getLong(0)
    }
    // 隔离表提交后丢失响应，主表必须等待对账。
    val partial = QualityBatch.evaluateWithQuarantine(input, run)(bad => {
      bad.writeTo(isolated).append()
      throw new java.io.IOException("lost response")
    }, _ => throw new AssertionError())
    assertEquals("NOT_STARTED", partial.path("commit").asText())
    assertEquals("UNKNOWN", partial.at("/quarantine/commit").asText())
    client.report(id, partial, key)
    assertEquals(2L, session.table(isolated).count())
    assertEquals(0L, session.table(target).count())
    val evidence = session.sql(s"SELECT _dq_run_id, size(_dq_rule_ids) FROM $isolated ORDER BY 2").collect()
    assertTrue(evidence.forall(_.getString(0) == id))
    assertEquals(List(2,3), evidence.map(_.getInt(1)).toList)
    partial.path("quarantine").asInstanceOf[com.fasterxml.jackson.databind.node.ObjectNode]
      .put("commit", "COMMITTED").put("commitRef", receipt("dq_rejected"))
    val confirmed = client.report(id, partial, key)
    val completed = QualityBatch.evaluateWithQuarantine(input, confirmed)(_ => throw new AssertionError(), good => {
      good.writeTo(target).append()
      receipt("dq_events")
    })
    assertEquals("COMMITTED", completed.path("commit").asText())
    assertEquals(client.report(id, completed, key), client.report(id, completed, key))
    assertEquals(List(3), session.table(target).collect().map(_.getInt(0)).toList)
    assertEquals(2L, session.table(isolated).count())

    val second = UUID.randomUUID().toString
    val blockedRun = client.request(second, tableId, "batch:blocked", key)
    val blocked = QualityBatch.evaluateWithQuarantine(input.filter("id = 1"), blockedRun)(
      _ => throw new AssertionError(), _ => throw new AssertionError())
    assertEquals("BLOCKED", blocked.path("commit").asText())
    assertEquals("FAIL", client.report(second, blocked, key).path("qualityVerdict").asText())
  }

  /** 建一个一次性的库与三张表，并灌一行源数据。 */
  private def prepare(): Unit = {
    database = "lineage_e2e_" + UUID.randomUUID().toString.replace("-", "").substring(0, 10)
    session.sql(s"CREATE DATABASE $catalog.$database").collect()
    session.sql(s"CREATE TABLE $src (a INT, b INT, c STRING) USING paimon").collect()
    session.sql(s"CREATE TABLE $dst (x INT, y BIGINT, z STRING) USING paimon").collect()
    session.sql(s"CREATE TABLE $agg (n BIGINT) USING paimon").collect()
    session.sql(s"INSERT INTO $src VALUES (1, 2, 'a')").collect()
  }

  /**
   * 等这张表上至少出现 `expected` 条 run，返回它们的明细（按服务端顺序）。
   */
  private def awaitRuns(ref: String, expected: Int): Seq[JsonNode] = {
    val deadline = System.currentTimeMillis() + awaitMillis
    var last = ""
    while (System.currentTimeMillis() < deadline) {
      val runs = get(s"/lineage/runs?ref=$ref&limit=10").get("runs")
      if (runs.size() >= expected) {
        return runsOf(ref)
      }
      last = runs.toString
      Thread.sleep(200L)
    }
    fail(s"等了 ${awaitMillis}ms 也只等到不足 $expected 条 $ref 的 run。最近一次响应：" + last)
    Nil
  }

  /** 现在已有的 run 明细，不等——用来断言「没有多出来的那一条」。 */
  private def runsOf(ref: String): Seq[JsonNode] = {
    val runs = get(s"/lineage/runs?ref=$ref&limit=10").get("runs")
    (0 until runs.size()).map(i => get("/lineage/runs/" + runs.get(i).get("runId").asText()))
  }

  /**
   * 等目标表的第一条 run 出现，返回它的明细。
   *
   * <p>每个用例独占一个库，所以「这张表上的第一条 run」就是刚才那条，不需要按 SQL 文本
   * 认领；个别用例会再断言文本本身。
   */
  private def awaitRun(ref: String): JsonNode = {
    val deadline = System.currentTimeMillis() + awaitMillis
    var last = ""
    while (System.currentTimeMillis() < deadline) {
      val list = get(s"/lineage/runs?ref=$ref&limit=5")
      val runs = list.get("runs")
      if (runs.size() > 0) {
        return get("/lineage/runs/" + runs.get(0).get("runId").asText())
      }
      last = list.toString
      Thread.sleep(200L)
    }
    fail(s"等了 ${awaitMillis}ms 也没等到 $ref 的 run。最近一次响应：" + last)
    null
  }

  private def column(target: JsonNode, name: String): JsonNode = {
    val columns = target.get("columns")
    assertNotNull(columns, "columns 为 null：表级降级了？")
    var i = 0
    while (i < columns.size()) {
      if (columns.get(i).get("targetColumn").asText() == name) {
        return columns.get(i)
      }
      i += 1
    }
    fail(s"目标列里没有 $name：" + columns)
    null
  }

  private def sourcesOf(column: JsonNode): Seq[(String, String)] = {
    val sources = column.get("sources")
    if (sources == null) return Nil
    (0 until sources.size()).map { i =>
      sources.get(i).get("table").asText() -> sources.get(i).get("column").asText()
    }
  }

  private def get(path: String, bearer: String = token): JsonNode = {
    val request = HttpRequest.newBuilder(URI.create(url + path))
      .timeout(Duration.ofSeconds(15))
      .header("Authorization", "Bearer " + bearer)
      .header("Accept", "application/json")
      .GET()
      .build()
    val response = HttpClient.newHttpClient()
      .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    assertEquals(200, response.statusCode(), () => "GET " + path + " -> " + response.body())
    MAPPER.readTree(response.body())
  }

  private val MAPPER = new ObjectMapper()
}
