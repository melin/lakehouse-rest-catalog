package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import com.fasterxml.jackson.databind.node.ObjectNode
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import java.util.UUID
import org.junit.jupiter.api.{BeforeEach, Test}
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Assumptions.assumeTrue
import scala.collection.JavaConverters._

/** 通过真实目录发布规则，从独占的源表读取固定批次。仅在独占表上用最新版本对账。 */
class MultiFormatQualityLiveTests {
  private val http = HttpClient.newHttpClient()
  private val json = new ObjectMapper()
  private val db = "dq_" + UUID.randomUUID().toString.replace("-", "").take(12)

  @BeforeEach
  def requireServer(): Unit = {
    assumeTrue(sys.props.get("e2e.quality.live").contains("true"))
    require(LiveSparkSession.isAvailable && LiveSparkSession.lanceEnabled)
  }

  @Test def iceberg(): Unit = {
    LiveSparkSession.ensureIcebergCatalog()
    verify(LiveSparkSession.icebergCatalog)
  }

  @Test def lance(): Unit = {
    LiveSparkSession.lanceEnsureCatalog()
    verify(LiveSparkSession.lanceCatalog)
  }

  private def rest(path: String, body: String = "", status: Int = 200, method: String = "POST"): JsonNode = {
    val request = HttpRequest.newBuilder(URI.create(LiveSparkSession.catalogUrl + path))
      .header("Authorization", "Bearer " + LiveSparkSession.token)
      .header("Content-Type", "application/json").timeout(Duration.ofSeconds(30))
    if (method == "DELETE") request.DELETE()
    else if (body.nonEmpty) request.method(method, HttpRequest.BodyPublishers.ofString(body))
    val response = http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    assertEquals(status, response.statusCode(), () => path + " " + response.body().take(300))
    json.readTree(response.body())
  }

  private def verify(catalog: String): Unit = {
    val spark = LiveSparkSession.instance
    val iceberg = catalog == LiveSparkSession.icebergCatalog
    val using = if (iceberg) " USING iceberg" else ""
    val ns = s"$catalog.$db"
    val source = s"$ns.events"
    val target = s"$ns.accepted"
    val quarantine = s"$ns.rejected"
    spark.sql(s"CREATE NAMESPACE $ns").collect()
    for (table <- Seq(source, target, quarantine)) {
      val extra = if (table == quarantine) ", _dq_run_id STRING, _dq_rule_ids ARRAY<STRING>" else ""
      spark.sql(s"CREATE TABLE $table (id BIGINT, ts TIMESTAMP$extra)$using").collect()
    }

    def version(table: String): Long = {
      val name = table.split("[.]").last
      if (iceberg) rest(s"/v1/$catalog/namespaces/$db/tables/$name").at("/metadata/current-snapshot-id").asLong(-1)
      else rest(s"/lance/v1/table/$catalog%24$db%24$name/describe?load_detailed_metadata=true", "{}")
        .path("version").asLong(-1)
    }
    def receipt(table: String): String = {
      val v = version(table)
      assertTrue(v > 0, s"$table missing committed version")
      (if (iceberg) "snapshot:" else "version:") + v
    }
    val tableId = rest(s"/api/console/v1/tables/lookup?prefix=$catalog&database=$db&table=accepted").path("id").asText()
    assertTrue(tableId.nonEmpty)
    val base = s"/api/management/v1/catalogs/$catalog/quality"
    def publish(name: String, dimension: String, action: String, column: String, extra: String = ""): String = {
      val body = s"""{"tableId":"$tableId","name":"$name","dimension":"$dimension","action":"$action",
                    |"column":"$column","severity":"ERROR"$extra}""".stripMargin
      rest(base + "/rules", body, 201).get("ruleId").asText()
    }
    val unique = publish("duplicates", "UNIQUENESS", "QUARANTINE", "id")
    val recent = publish("recent", "TIMELINESS", "DROP", "ts", ""","maxAgeSeconds":60""")
    val threshold = publish("threshold", "UNIQUENESS", "FAIL", "id", ""","minPassRate":0.5""")
    val client = new QualityBatch.Client(URI.create(LiveSparkSession.catalogUrl + base + "/runs"), LiveSparkSession.token)
    val id = UUID.randomUUID().toString
    val key = UUID.randomUUID().toString
    val run = client.request(id, tableId, "batch:" + db, key)
    val now = run.path("evaluatedAt").asLong()
    // 恰好 50% 通过。覆盖时间窗口两端、过期一毫秒、未来一毫秒及 NULL。
    spark.sql(s"""INSERT INTO $source SELECT CAST(k AS BIGINT), timestamp_millis($now - age)
                 |FROM VALUES (1,0),(1,60001),(2,60000),(3,-1),(4,0),(NULL,NULL) AS t(k,age)""".stripMargin).collect()
    val frozen = receipt(source)
    def input = {
      assertEquals(frozen, receipt(source))
      spark.table(source)
    }
    val before = version(target)
    val partial = QualityBatch.evaluateWithQuarantine(input, run)(bad => {
      bad.writeTo(quarantine).append()
      throw new java.io.IOException("lost quarantine response")
    }, _ => throw new AssertionError("主表必须等待隔离表确认"))
    assertEquals("NOT_STARTED", partial.path("commit").asText())
    assertEquals("UNKNOWN", partial.at("/quarantine/commit").asText())
    val pending = client.report(id, partial, key)
    assertEquals("FAIL", pending.path("qualityVerdict").asText())
    val counts = pending.at("/result/rules").elements().asScala.map(r =>
      r.get("ruleId").asText() -> r.get("counts")).toMap
    assertEquals(Set(unique, recent, threshold), counts.keySet)
    counts.values.foreach { c =>
      assertEquals(List(3L, 2L, 1L), List("passed", "failed", "unknown").map(k => c.get(k).asLong()))
    }
    val totals = pending.at("/result/batch")
    assertEquals(List(6L, 4L, 3L, 1L),
      List("inputRows", "violatedRows", "quarantinedRows", "droppedRows").map(k => totals.get(k).asLong()))
    assertEquals(before, version(target))
    assertEquals(0L, spark.table(target).count())
    val rows = spark.table(quarantine).collect().toList
    assertEquals(3, rows.size)
    assertTrue(rows.forall(_.getString(2) == id))
    assertEquals(2, rows.count(r => !r.isNullAt(0) && r.getLong(0) == 1L))
    assertEquals(1, rows.count(_.isNullAt(0)))
    rows.foreach { r =>
      val stale = r.isNullAt(1) || r.getTimestamp(1).getTime < now - 60000
      assertEquals(if (stale) Set(unique, threshold, recent) else Set(unique, threshold), r.getSeq[String](3).toSet)
    }
    val qRef = receipt(quarantine)
    def confirm(node: JsonNode, ref: String): Unit = {
      node.asInstanceOf[ObjectNode].put("commit", "COMMITTED").put("commitRef", ref)
    }
    confirm(partial.path("quarantine"), qRef)
    client.report(id, partial, key)
    val resumed = QualityBatch.evaluateWithQuarantine(input, client.load(id))(
      _ => throw new AssertionError("不得重写已确认的隔离表"), good => {
        good.writeTo(target).append()
        throw new java.io.IOException("lost primary response")
      })
    assertEquals("UNKNOWN", resumed.path("commit").asText())
    client.report(id, resumed, key)
    val mainRef = receipt(target)
    assertEquals(List(2L, 4L), spark.sql(s"SELECT id FROM $target ORDER BY id").collect().map(_.getLong(0)).toList)
    confirm(resumed, mainRef)
    val done = client.report(id, resumed, key)
    assertEquals(done, client.report(id, resumed, key))
    assertEquals(mainRef, done.at("/result/commitRef").asText())
    assertEquals(qRef, done.at("/result/quarantine/commitRef").asText())

    val second = UUID.randomUUID().toString
    val secondKey = UUID.randomUUID().toString
    val blockedRun = client.request(second, tableId, frozen + ":duplicates", secondKey)
    val blocked = QualityBatch.evaluateWithQuarantine(input.filter("id = 1"), blockedRun)(
      _ => throw new AssertionError("阻断时不能写隔离表"), _ => throw new AssertionError("阻断时不能写主表"))
    assertEquals("BLOCKED", blocked.path("commit").asText())
    assertEquals("FAIL", client.report(second, blocked, secondKey).path("qualityVerdict").asText())
    assertEquals(done, client.load(id))
    assertEquals(qRef, receipt(quarantine))
    assertEquals(mainRef, receipt(target))
    assertEquals(3L, spark.table(quarantine).count())
    assertEquals(2L, spark.table(target).count())

    // 锁定原来的两行，再提交第三行。巡检只能看到旧版本，且不能产生额外提交。
    spark.sql(s"INSERT INTO $target VALUES (5, timestamp_millis($now))").collect()
    val newer = receipt(target)
    assertNotEquals(mainRef, newer)
    assertEquals(3L, spark.table(target).count())
    val worker = new QualityProfileWorker.Worker(spark, URI.create(LiveSparkSession.managementUrl),
      LiveSparkSession.token, sys.props("e2e.quality.token"), sys.props("e2e.quality.port").toInt)
    try {
      def inspect(ref: String): JsonNode = {
        val runId = UUID.randomUUID().toString
        val callback = UUID.randomUUID().toString
        client.request(runId, tableId, ref, callback, profile = true)
        val deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos
        var detail = client.load(runId)
        while (detail.path("status").asText() == "QUEUED" && System.nanoTime() < deadline) {
          Thread.sleep(150L)
          detail = client.load(runId)
        }
        assertEquals(ref, detail.path("inputRef").asText())
        assertEquals("NOT_APPLICABLE", detail.at("/result/commit").asText(), () => detail.toString)
        detail
      }
      val original = inspect(mainRef)
      assertEquals("SUCCEEDED", original.path("status").asText(), () => original.toString)
      assertEquals(2L, original.at("/result/batch/inputRows").asLong())
      assertEquals(3L, inspect(newer).at("/result/batch/inputRows").asLong())
      val invalid = (if (iceberg) "snapshot:" else "version:") + Long.MaxValue
      assertEquals("ERROR", inspect(invalid).path("status").asText(), "失效版本不得回退到最新数据")
      val path = s"$base/schedules/$tableId"
      val initial = rest(path)
      assertTrue(initial.path("schedulerEnabled").asBoolean() && initial.path("dispatchConfigured").asBoolean())
      val paused = """{"enabled":false,"intervalMinutes":60}"""
      rest(path, paused, method = "PUT")
      val etag = rest(path).at("/schedule/etag").asText()
      assertTrue(etag.nonEmpty)
      rest(path, paused, 409, "PUT")
      def history = rest(s"$base/runs?tableId=$tableId").path("items").elements().asScala.toList
      val before = history.map(_.path("runId").asText()).toSet
      rest(path, s"""{"enabled":true,"intervalMinutes":525600,"etag":"$etag"}""", method = "PUT")
      try {
        val deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos
        def scheduled = history.filterNot(r => before.contains(r.path("runId").asText()))
        var added = scheduled
        while (added.forall(_.path("status").asText() == "QUEUED") && System.nanoTime() < deadline) {
          Thread.sleep(500L)
          added = scheduled
        }
        assertEquals(1, added.size, () => added.toString)
        val detail = client.load(added.head.path("runId").asText())
        assertEquals(newer, detail.path("inputRef").asText())
        assertEquals(3L, detail.at("/result/batch/inputRows").asLong(), () => detail.toString)
        rest(s"$path?etag=$etag", status = 409, method = "DELETE")
      } finally {
        val active = rest(path).at("/schedule/etag").asText()
        rest(s"$path?etag=$active", method = "DELETE")
        assertFalse(rest(path).hasNonNull("schedule"))
      }
      assertEquals(newer, receipt(target))
      assertEquals(qRef, receipt(quarantine))
    } finally worker.close()
  }
}
