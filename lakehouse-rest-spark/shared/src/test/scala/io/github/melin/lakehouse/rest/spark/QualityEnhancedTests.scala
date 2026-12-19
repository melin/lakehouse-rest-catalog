package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import io.github.melin.lakehouse.rest.spark.support.SharedTestSession
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Test

class QualityEnhancedTests {
  private val json = new ObjectMapper()
  private lazy val session = SharedTestSession.session.newSession()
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
