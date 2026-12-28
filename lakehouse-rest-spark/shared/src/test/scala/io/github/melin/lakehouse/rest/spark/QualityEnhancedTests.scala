// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import io.github.melin.lakehouse.rest.spark.support.SharedTestSession
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Test

class QualityEnhancedTests {
  private val json = new ObjectMapper()
  private lazy val session = SharedTestSession.session.newSession()
  @Test def pinnedSample(): Unit = {
    val plan = run("0.5").deepCopy[com.fasterxml.jackson.databind.node.ObjectNode]()
    plan.putObject("sampling").put("limit", 3).put("seed", 42L).put("evidence", true)
    val report = QualityBatch.profile(batch, plan)
    assertEquals(report, QualityBatch.profile(batch.repartition(2), plan))
    assertEquals(0.5, report.at("/sample/coverage").asDouble())
    assertEquals(3, report.get("failures").size())
    assertFalse(report.toString.contains("2026-"))
    assertTrue(QualityBatch.profile(batch.limit(0), plan).at("/sample/coverage").isMissingNode)
  }

  @Test def frozenComparison(): Unit = {
    val data = session.sql("SELECT * FROM VALUES ('a',9,10), ('b',8,10), ('z',NULL,NULL), ('z',1,NULL) AS t(k,v,w)")
    val plan = json.readTree("""{"status":"QUEUED","rules":[
      {"ruleId":"a","version":1,"definition":{"action":"FLAG","dimension":"CONSISTENCY","column":"v",
        "predicate":{"otherColumn":"w","tolerance":1}}},
      {"ruleId":"b","version":1,"definition":{"action":"FLAG","dimension":"ACCURACY","column":"v",
        "predicate":{"keyColumn":"k","version":"v1","dictionary":{"a":10,"b":10},"tolerance":1}}}]}""")
    val report = QualityBatch.evaluate(data, plan)(rows => { assertEquals(4L, rows.count()); "ok" })
    for (i <- 0 to 1) {
      val counts = report.at(s"/rules/$i/counts")
      assertEquals(List(1, 1, 2), List("passed", "failed", "unknown").map(k => counts.get(k).asInt()))
    }
    assertEquals(0L, QualityBatch.profile(data.limit(0), plan).at("/batch/inputRows").asLong(-1))
  }

  private def batch = session.sql("""
    SELECT * FROM VALUES
      (1, TIMESTAMP '2026-01-01 00:00:00Z'),
      (1, TIMESTAMP '2025-12-31 23:59:00Z'),
      (2, TIMESTAMP '2025-12-31 23:58:59Z'),
      (3, TIMESTAMP '2026-01-01 00:00:01Z'),
      (4, TIMESTAMP '2026-01-01 00:00:00Z'),
      (CAST(NULL AS INT), CAST(NULL AS TIMESTAMP))
    AS t(id, ts)
  """)

  private def run(rate: String): JsonNode = json.readTree(
    s"""{"runId":"batch-1","status":"QUEUED","evaluatedAt":1767225600000,"rules":[
       |{"ruleId":"a","version":1,"definition":{"dimension":"UNIQUENESS","column":"id","action":"QUARANTINE"}},
       |{"ruleId":"b","version":1,"definition":{"dimension":"TIMELINESS","column":"ts","maxAgeSeconds":60,"action":"DROP"}},
       |{"ruleId":"c","version":1,"definition":{"dimension":"UNIQUENESS","column":"id","action":"FAIL","minPassRate":$rate}}
       |]}""".stripMargin)

  @Test def checkpointAndMissingReceipt(): Unit = {
    val dir = java.nio.file.Files.createTempDirectory("quality-replay")
    val source = dir.resolve("input")
    session.range(3).write.parquet(source.toString)
    val checkpoint = dir.resolve("checkpoint")
    val keys = new java.util.concurrent.CopyOnWriteArrayList[String]()
    def start(): Unit = {
      val stream = session.readStream.schema(session.range(3).schema).parquet(source.toString)
      val query = stream.writeStream.option("checkpointLocation", checkpoint.toString)
        .trigger(org.apache.spark.sql.streaming.Trigger.AvailableNow())
        .foreachBatch { (frame: org.apache.spark.sql.DataFrame, number: Long) =>
          val offsets = java.nio.file.Files.readString(checkpoint.resolve("offsets").resolve(number.toString))
          val b = QualityStream.Batch("orders", "epoch", "target", number, offsets)
          assertEquals(3L, frame.count())
          keys.add(b.id)
          ()
        }.start()
      assertTrue(query.awaitTermination(60000))
    }
    start()
    start()
    assertEquals(1, keys.size())
    val request = json.readTree("""{"status":"QUEUED","rules":[]}""")
    var writes = 0
    val sink = new QualityStream.Sink {
      def targetId = "target"
      def receipt(key: String) = None
      def append(key: String, rows: org.apache.spark.sql.DataFrame): Unit = {
        writes += 1
        throw new java.io.IOException("no receipt")
      }
    }
    def attempt() = QualityStream.execute(batch, request, dir, "only", "bad", sink, None, result => {
      request.asInstanceOf[com.fasterxml.jackson.databind.node.ObjectNode].set[JsonNode]("result", result)
      request
    })
    assertThrows(classOf[IllegalArgumentException], () => attempt())
    assertThrows(classOf[IllegalStateException], () => attempt())
    assertEquals(1, writes)
  }

  @Test def overlappingFlagAndDropCountOneViolation(): Unit = {
    val request = json.readTree(
      """{"runId":"overlap","status":"QUEUED","rules":[
        |{"ruleId":"a","version":1,"definition":{"dimension":"VALIDITY","action":"FLAG",
        |"predicate":{"op":"gte","left":{"col":"id"},"right":{"lit":2}}}},
        |{"ruleId":"b","version":1,"definition":{"dimension":"VALIDITY","action":"DROP",
        |"predicate":{"op":"gt","left":{"col":"id"},"right":{"lit":1}}}}]}""".stripMargin)
    val input = session.sql("SELECT * FROM VALUES (1), (2) AS t(id)")
    val report = QualityBatch.evaluate(input, request) { rows =>
      assertEquals(List(2), rows.collect().map(_.getInt(0)).toList)
      "snapshot:1"
    }
    assertEquals(1L, report.at("/batch/violatedRows").asLong())
    assertEquals(1L, report.at("/batch/droppedRows").asLong())
    for (idx <- 0 to 1) {
      assertEquals(1L, report.at(s"/rules/$idx/counts/failed").asLong())
      assertEquals(1L, report.at(s"/rules/$idx/counts/passed").asLong())
    }
  }

  @Test def thresholdAndProfileNeverWrite(): Unit = {
    var calls = 0
    val report = QualityBatch.evaluateWithQuarantine(batch, run("0.500000001"))(
      _ => { calls += 1; "q" }, _ => { calls += 1; "main" })
    assertEquals("BLOCKED", report.path("commit").asText())
    assertEquals(0, calls)
    assertEquals(5L, report.at("/batch/violatedRows").asLong())
    val profile = QualityBatch.profile(batch, run("1"))
    assertEquals("NOT_APPLICABLE", profile.path("commit").asText())
    for (out <- List(profile, report)) {
      assertEquals(0L, out.at("/batch/droppedRows").asLong())
      assertEquals(0L, out.at("/batch/quarantinedRows").asLong())
      for (i <- 0 to 2) {
        val counts = out.path("rules").get(i).path("counts")
        assertEquals(3L, counts.path("passed").asLong())
        assertEquals(2L, counts.path("failed").asLong())
        assertEquals(1L, counts.path("unknown").asLong())
      }
    }
    val empty = QualityBatch.evaluateWithQuarantine(batch.limit(0), run("1"))(
      _ => throw new AssertionError(), _ => "empty")
    assertEquals("COMMITTED", empty.path("commit").asText())
  }

  @Test def routeOnceAndReconcile(): Unit = {
    val input = batch
    val request = run("0.5")
    assertThrows(classOf[IllegalArgumentException], () => {
      QualityBatch.evaluate(input, request)(_ => "main"); ()
    })
    val result = QualityBatch.evaluateWithQuarantine(input, request)(isolated => {
      assertEquals(3L, isolated.count())
      val row = isolated.filter("id IS NULL").head()
      assertEquals("batch-1", row.getString(2))
      assertEquals(Seq("a", "b", "c"), row.getSeq[String](3))
      "quarantine:1"
    }, good => {
      assertEquals(List("id", "ts"), good.columns.toList)
      assertEquals(List(4), good.collect().map(_.getInt(0)).toList)
      "main:1"
    })
    assertEquals("COMMITTED", result.path("commit").asText())
    assertEquals("quarantine:1", result.at("/quarantine/commitRef").asText())
    assertEquals(2L, result.at("/batch/droppedRows").asLong())
    assertEquals(3L, result.at("/batch/quarantinedRows").asLong())
    val partial = QualityBatch.evaluateWithQuarantine(input, request)(
      _ => throw new java.io.IOException(), _ => throw new AssertionError())
    assertEquals("UNKNOWN", partial.at("/quarantine/commit").asText())
    assertEquals("NOT_STARTED", partial.path("commit").asText())
    val confirmed = json.readTree(request.toString).asInstanceOf[com.fasterxml.jackson.databind.node.ObjectNode]
    confirmed.put("status", "SUCCEEDED")
    confirmed.set[JsonNode]("result", json.readTree(partial.toString))
    confirmed.at("/result/quarantine").asInstanceOf[com.fasterxml.jackson.databind.node.ObjectNode]
      .put("commit", "COMMITTED").put("commitRef", "quarantine:1")
    val resumed = QualityBatch.evaluateWithQuarantine(input, confirmed)(
      _ => throw new AssertionError(), _ => "main:1")
    assertEquals("COMMITTED", resumed.path("commit").asText())
  }
}
