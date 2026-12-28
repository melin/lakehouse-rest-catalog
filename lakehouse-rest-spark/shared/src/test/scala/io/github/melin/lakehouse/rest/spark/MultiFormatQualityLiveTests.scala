// SPDX-License-Identifier: Apache-2.0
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

  @Test def paimon(): Unit = verify(LiveSparkSession.catalog)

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
    val paimon = catalog == LiveSparkSession.catalog
    val using = if (iceberg) " USING iceberg" else if (paimon) " USING paimon" else ""
    val prefix = if (iceberg || paimon) "snapshot:" else "version:"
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
      if (paimon) {
        val snapshots = s"$ns.`${name}$$snapshots`"
        spark.sql(s"SELECT coalesce(max(snapshot_id), 0) FROM $snapshots").head().getLong(0)
      } else if (iceberg) rest(s"/v1/$catalog/namespaces/$db/tables/$name").at("/metadata/current-snapshot-id").asLong(-1)
      else rest(s"/lance/v1/table/$catalog%24$db%24$name/describe?load_detailed_metadata=true", "{}")
        .path("version").asLong(-1)
    }
    def receipt(table: String): String = {
      val v = version(table)
      assertTrue(v > 0, s"$table missing committed version")
      prefix + v
    }
    val tableId = if (paimon) rest(s"/v1/$catalog/databases/$db/tables/accepted").path("id").asText()
      else rest(s"/api/console/v1/tables/lookup?prefix=$catalog&database=$db&table=accepted").path("id").asText()
    assertTrue(tableId.nonEmpty)
    val base = s"/api/management/v1/catalogs/$catalog/quality"
    def publish(name: String, dimension: String, action: String, column: String, extra: String = ""): String = {
      val body = s"""{"tableId":"$tableId","name":"$name","dimension":"$dimension","action":"$action",
                    |"column":"$column","severity":"ERROR"$extra}""".stripMargin
      rest(base + "/rules", body, 201).get("ruleId").asText()
    }
    // id=4 仅命中 FLAG，仍写入主表。NULL 与隔离规则重叠，不能重复计算违规行。
    val flag = rest(base + "/rules", s"""{"tableId":"$tableId","name":"small","dimension":"VALIDITY",
       |"action":"FLAG","severity":"WARN","expression":{"op":"gte","left":{"lit":3},"right":{"col":"id"}}}""".stripMargin,
       201).path("ruleId").asText()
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
    def commits(table: String): Long = {
      if (iceberg) rest(s"/v1/$catalog/namespaces/$db/tables/" + table.split("[.]").last)
        .at("/metadata/snapshots").size().toLong
      else version(table)
    }
    val initialCounts = (commits(target), commits(quarantine))
    def checkCommits(main: Int, bad: Int): Unit = {
      assertEquals(initialCounts._1 + main, commits(target))
      assertEquals(initialCounts._2 + bad, commits(quarantine))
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
    assertEquals(Set(unique, recent, threshold, flag), counts.keySet)
    assertEquals(List(4L, 1L, 1L), List("passed", "failed", "unknown").map(k => counts(flag).get(k).asLong()))
    (counts - flag).values.foreach { c =>
      assertEquals(List(3L, 2L, 1L), List("passed", "failed", "unknown").map(k => c.get(k).asLong()))
    }
    val totals = pending.at("/result/batch")
    assertEquals(List(6L, 5L, 3L, 1L),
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
      val ids = Set(unique, threshold) ++ (if (stale) Set(recent) else Set.empty[String])
      assertEquals(if (r.isNullAt(0)) ids + flag else ids, r.getSeq[String](3).toSet)
    }
    val qRef = receipt(quarantine)
    checkCommits(0, 1)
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
    val unknown = client.report(id, resumed, key)
    assertEquals("UNKNOWN", unknown.at("/result/commit").asText())
    assertEquals(qRef, unknown.at("/result/quarantine/commitRef").asText())
    checkCommits(1, 1)
    val mainRef = receipt(target)
    assertEquals(List(2L, 4L), spark.sql(s"SELECT id FROM $target ORDER BY id").collect().map(_.getLong(0)).toList)
    confirm(resumed, mainRef)
    // 服务端已经接受对账结果，代理在响应返回前报超时。只重放结果，不能再执行写入。
    val proxy = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0)
    val saved = new java.util.concurrent.atomic.AtomicReference[JsonNode]()
    proxy.createContext("/", exchange => {
      try {
        saved.set(client.report(id, json.readTree(exchange.getRequestBody), key))
        exchange.sendResponseHeaders(504, -1)
      } finally exchange.close()
    })
    proxy.start()
    try {
      val gateway = new QualityBatch.Client(URI.create("http://127.0.0.1:" + proxy.getAddress.getPort), LiveSparkSession.token)
      val timeout = assertThrows(classOf[IllegalArgumentException], () => gateway.report(id, resumed, key))
      assertTrue(timeout.getMessage.contains("HTTP 504"))
      assertNotNull(saved.get())
    } finally proxy.stop(0)
    val done = client.report(id, resumed, key)
    assertEquals(saved.get(), done)
    checkCommits(1, 1)
    assertEquals(done, client.report(id, resumed, key))
    assertEquals(mainRef, done.at("/result/commitRef").asText())
    assertEquals(qRef, done.at("/result/quarantine/commitRef").asText())

    val emptyId = UUID.randomUUID().toString
    val emptyKey = UUID.randomUUID().toString
    val emptyRun = client.request(emptyId, tableId, frozen + ":empty", emptyKey)
    val empty = client.report(emptyId, QualityBatch.profile(input.limit(0), emptyRun), emptyKey)
    assertEquals("NO_DATA", empty.path("qualityVerdict").asText())
    assertEquals(0L, empty.at("/result/batch/inputRows").asLong(-1))
    assertEquals(4, empty.at("/result/rules").size())
    empty.at("/result/rules").elements().asScala.foreach { row =>
      for (field <- Seq("passed", "failed", "unknown", "notApplicable")) {
        assertEquals(0L, row.path("counts").path(field).asLong(-1))
      }
    }
    val second = UUID.randomUUID().toString
    val secondKey = UUID.randomUUID().toString
    val blockedRun = client.request(second, tableId, frozen + ":duplicates", secondKey)
    val blocked = QualityBatch.evaluateWithQuarantine(input.filter("id = 1"), blockedRun)(
      _ => throw new AssertionError("阻断时不能写隔离表"), _ => throw new AssertionError("阻断时不能写主表"))
    assertEquals("BLOCKED", blocked.path("commit").asText())
    assertEquals("FAIL", client.report(second, blocked, secondKey).path("qualityVerdict").asText())
    assertEquals(done, client.load(id))
    checkCommits(1, 1)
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
      def inspect(ref: String, sample: Boolean = false): JsonNode = {
        val runId = UUID.randomUUID().toString
        val callback = UUID.randomUUID().toString
        val plan = if (sample) Some(new com.fasterxml.jackson.databind.ObjectMapper().readTree(
          """{"limit":1,"seed":71,"evidence":true}""")) else None
        client.request(runId, tableId, ref, callback, profile = true, sampling = plan)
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
      val wrong = if (prefix == "version:") "snapshot:1" else "version:1"
      for (bad <- List(wrong, prefix + "9223372036854775808", prefix + "0")) {
        val error = assertThrows(classOf[IllegalArgumentException], () =>
          client.request(UUID.randomUUID().toString, tableId, bad, UUID.randomUUID().toString, profile = true))
        assertTrue(error.getMessage.contains("HTTP 400"), error.toString)
      }
      val original = inspect(mainRef)
      assertEquals("SUCCEEDED", original.path("status").asText(), () => original.toString)
      assertEquals(2L, original.at("/result/batch/inputRows").asLong())
      assertEquals(3L, inspect(newer).at("/result/batch/inputRows").asLong())
      val sampled = inspect(mainRef, sample = true)
      assertEquals(0.5, sampled.at("/result/sample/coverage").asDouble())
      assertFalse(sampled.at("/result/failures").isArray)
      assertEquals(1, rest(base + "/runs/" + sampled.path("runId").asText() + "/samples").size())
      assertEquals(sampled.get("result"), inspect(mainRef, sample = true).get("result"))
      val invalid = prefix + Long.MaxValue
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
        assertEquals("SUCCEEDED", detail.path("status").asText(), () => detail.toString)
        assertEquals(newer, detail.path("inputRef").asText())
        assertEquals(3L, detail.at("/result/batch/inputRows").asLong(), () => detail.toString)
        rest(s"$path?etag=$etag", status = 409, method = "DELETE")
      } finally {
        val active = rest(path).at("/schedule/etag").asText()
        rest(s"$path?etag=$active", method = "DELETE")
        assertFalse(rest(path).hasNonNull("schedule"))
      }
      checkCommits(2, 1)
      println(s"FRS4 $catalog run=$id main=$mainRef quarantine=$qRef newer=$newer scheduled=3")
      assertEquals(newer, receipt(target))
      assertEquals(qRef, receipt(quarantine))
    } finally worker.close()

    // 独占测试表。先固化写入回执，再模拟写端响应丢失。没有回执时绝不用最新版本猜测。
    val ledger = java.nio.file.Files.createTempDirectory("quality-stream")
    class TestSink(val targetId: String, table: String) extends QualityStream.Sink {
      override def receipt(key: String): Option[String] = {
        val proof = ledger.resolve(key + ".ref")
        if (java.nio.file.Files.exists(proof)) Some(java.nio.file.Files.readString(proof)) else None
      }
      override def append(key: String, frame: org.apache.spark.sql.DataFrame): Unit = {
        frame.writeTo(table).append()
        java.nio.file.Files.writeString(ledger.resolve(key + ".ref"), prefix + version(table),
          java.nio.file.StandardOpenOption.CREATE_NEW)
        throw new java.io.IOException("lost acknowledgement")
      }
    }
    // 以实表固定输入生成单个文件微批。相同检查点的失败批次必须从同一偏移继续。
    val landing = ledger.resolve("landing")
    val checkpoint = ledger.resolve("checkpoint")
    val streamTime = new java.sql.Timestamp(System.currentTimeMillis())
    input.withColumn("ts", org.apache.spark.sql.functions.lit(streamTime)).coalesce(1)
      .write.parquet(landing.toString)
    val staged = spark.read.parquet(landing.toString)
    val streamToken = UUID.randomUUID().toString
    def replay(b: QualityStream.Batch, frame: org.apache.spark.sql.DataFrame = staged) =
      QualityStream.process(frame, b, ledger, client, streamToken,
        new TestSink(tableId, target), Some(new TestSink(quarantine, quarantine)))
    def microBatch() = QualityStream.Batch("orders", db, tableId, 0L,
      frozen + ":" + java.nio.file.Files.readString(checkpoint.resolve("offsets/0")))
    def start(missingColumn: Boolean): Unit = {
      val query = spark.readStream.schema(staged.schema).parquet(landing.toString).writeStream
        .option("checkpointLocation", checkpoint.toString)
        .trigger(org.apache.spark.sql.streaming.Trigger.AvailableNow())
        .foreachBatch { (frame: org.apache.spark.sql.DataFrame, number: Long) =>
          assertEquals(0L, number)
          replay(microBatch(), if (missingColumn) frame.drop("ts") else frame)
          ()
        }.start()
      try assertTrue(query.awaitTermination(90000))
      finally if (query.isActive) query.stop()
    }
    def expectStop(missingColumn: Boolean): Unit = {
      assertThrows(classOf[org.apache.spark.sql.streaming.StreamingQueryException], () => start(missingColumn))
      assertFalse(java.nio.file.Files.exists(checkpoint.resolve("commits/0")))
    }
    expectStop(missingColumn = true)
    val batch = microBatch()
    assertEquals("QUEUED", client.load(batch.id).path("status").asText())
    checkCommits(2, 1)
    expectStop(missingColumn = false)
    assertEquals("UNKNOWN", client.load(batch.id).at("/result/quarantine/commit").asText())
    checkCommits(2, 2)
    expectStop(missingColumn = false)
    assertEquals("UNKNOWN", client.load(batch.id).at("/result/commit").asText())
    checkCommits(3, 2)
    start(missingColumn = false)
    assertTrue(java.nio.file.Files.exists(checkpoint.resolve("commits/0")))
    val recovered = client.load(batch.id)
    assertEquals("COMMITTED", recovered.at("/result/commit").asText())
    assertEquals("COMMITTED", recovered.at("/result/quarantine/commit").asText())
    assertEquals(4, recovered.at("/result/rules").size())
    assertEquals(6L, recovered.at("/result/batch/inputRows").asLong())
    assertEquals(recovered, replay(batch))
    assertThrows(classOf[IllegalArgumentException], () => replay(batch.copy(offsets = frozen + "-different")))
    assertEquals(6L, spark.table(quarantine).count())
    assertEquals(3L + 6L - recovered.at("/result/batch/droppedRows").asLong() - 3L, spark.table(target).count())
    checkCommits(3, 2)
    println(s"FRS-0128 $catalog batch=${batch.id} main=${receipt(target)} isolation=${receipt(quarantine)}")

  }
}
