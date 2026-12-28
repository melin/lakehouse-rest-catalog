// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import org.apache.spark.sql.{Column, DataFrame}
import org.apache.spark.sql.functions._
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.types.{TimestampNTZType, TimestampType}
import org.apache.spark.storage.StorageLevel

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import scala.collection.JavaConverters._
import scala.util.control.NonFatal

/** 受管批次入口。输入由调用方按申请时的 inputRef 固定，目标 writer 返回实际提交引用。 */
object QualityBatch {
  private val json = new ObjectMapper()

  final class Client(base: URI, catalogToken: String) {
    private val http = HttpClient.newHttpClient()

    def request(runId: String, tableId: String, inputRef: String, runToken: String, profile: Boolean = false,
                sampling: Option[JsonNode] = None): JsonNode = {
      val body = json.createObjectNode().put("runId", runId).put("tableId", tableId).put("inputRef", inputRef)
      if (profile) body.put("profile", true)
      sampling.foreach(plan => body.set[JsonNode]("sampling", plan))
      send("", "POST", body, runToken, 202)
    }

    def load(runId: String): JsonNode = {
      val request = HttpRequest.newBuilder(URI.create(base.toString.stripSuffix("/") + "/" + runId))
        .timeout(Duration.ofSeconds(30)).header("Authorization", s"Bearer $catalogToken").GET().build()
      val response = http.send(request, HttpResponse.BodyHandlers.ofString())
      require(response.statusCode() == 200, s"Quality run read failed with HTTP ${response.statusCode()}")
      json.readTree(response.body())
    }

    // 重试只调用本方法，保留原先的结果与提交引用。
    def report(runId: String, result: JsonNode, runToken: String): JsonNode =
      send(s"/$runId/result", "PUT", result, runToken, 200)

    private def send(path: String, method: String, body: JsonNode, token: String, expected: Int): JsonNode = {
      val request = HttpRequest.newBuilder(URI.create(base.toString.stripSuffix("/") + path))
        .timeout(Duration.ofSeconds(30))
        .header("Authorization", s"Bearer $catalogToken")
        .header("X-Quality-Run-Token", token)
        .header("Content-Type", "application/json")
        .method(method, HttpRequest.BodyPublishers.ofString(body.toString)).build()
      val response = http.send(request, HttpResponse.BodyHandlers.ofString())
      require(response.statusCode() == expected, s"Quality run $method failed with HTTP ${response.statusCode()}")
      json.readTree(response.body())
    }
  }

  def evaluate(input: DataFrame, run: JsonNode)(append: DataFrame => String): JsonNode = {
    assess(input, run, Some(append), None)
  }

  /** 只读巡检报告规则命中，保留目标表与输入数据。 */
  def profile(input: DataFrame, run: JsonNode): JsonNode = {
    val plan = run.path("sampling")
    if (!plan.isObject) return assess(input, run, None, None)
    val limit = plan.path("limit").asInt()
    val seed = plan.path("seed").asLong()
    require(limit > 0 && limit <= 10000)
    val population = input.count()
    val key = to_json(struct(input.columns.toSeq.map(attribute): _*), Map("timeZone" -> "UTC"))
    val selected = input.orderBy(xxhash64(lit(seed), key), key).limit(limit)
    val result = assess(selected, run, None, None).asInstanceOf[com.fasterxml.jackson.databind.node.ObjectNode]
    val size = result.at("/batch/inputRows").asLong()
    val stats = result.putObject("sample").put("population", population).put("sampled", size)
      .put("algorithm", "XXHASH64_V1").put("seed", seed)
    if (population > 0) stats.put("coverage", size.toDouble / population)
    result
  }

  /** 隔离目标由受信任的作业绑定，控制面规则不能指定任意数据写入位置。 */
  def evaluateWithQuarantine(input: DataFrame, run: JsonNode)
                            (isolate: DataFrame => String, append: DataFrame => String): JsonNode =
    assess(input, run, Some(append), Some(isolate))

  private def condition(input: DataFrame, definition: JsonNode, run: JsonNode): Column = {
    val name = definition.path("column").asText()
    val value = attribute(name)
    definition.path("dimension").asText() match {
      case "CONSISTENCY" | "ACCURACY" =>
        require(definition.path("action").asText() == "FLAG")
        val spec = definition.path("predicate")
        require(spec.path("tolerance").isIntegralNumber && spec.path("tolerance").asLong() >= 0)
        val expected = if (definition.path("dimension").asText() == "CONSISTENCY") {
          attribute(spec.path("otherColumn").asText())
        } else {
          val entries = spec.path("dictionary").fields().asScala.toVector
          require(entries.nonEmpty && entries.size <= 100 && entries.forall(_.getValue.isIntegralNumber)
            && spec.path("version").asText("").trim.nonEmpty, "Reference unavailable")
          val dictionary = map_from_arrays(array(entries.map(e => lit(e.getKey)): _*),
            array(entries.map(e => lit(e.getValue.asLong())): _*))
          element_at(dictionary, attribute(spec.path("keyColumn").asText()))
        }
        abs(value.cast("decimal(20,0)") - expected.cast("decimal(20,0)")) <= lit(spec.path("tolerance").asLong())
      case "UNIQUENESS" =>
        require(input.columns.contains(name), "Missing uniqueness key")
        // 整组重复键均违规，不依赖分区内的行顺序。空键单列为 UNKNOWN。
        when(value.isNotNull, count(lit(1)).over(Window.partitionBy(value)) === 1L)
      case "TIMELINESS" =>
        val seconds = definition.path("maxAgeSeconds").asLong()
        require(seconds > 0 && seconds <= 315360000L && run.path("evaluatedAt").isIntegralNumber)
        val end = java.time.Instant.ofEpochMilli(run.get("evaluatedAt").asLong())
        val start = end.minusSeconds(seconds)
        input.schema(name).dataType match {
          case TimestampType => value.between(java.sql.Timestamp.from(start), java.sql.Timestamp.from(end))
          case TimestampNTZType =>
            def utc(ts: java.time.Instant) = java.time.LocalDateTime.ofInstant(ts, java.time.ZoneOffset.UTC)
            value.between(utc(start), utc(end))
          case _ => throw new IllegalArgumentException("TIMELINESS requires a timestamp column")
        }
      case "COMPLETENESS" | "VALIDITY" => predicate(definition.path("predicate"), input.columns.toSet)
      case other => throw new IllegalArgumentException(s"Unsupported quality dimension: $other")
    }
  }

  private def assess(input: DataFrame, run: JsonNode, append: Option[DataFrame => String],
                     isolate: Option[DataFrame => String]): JsonNode = {
    val previous = run.path("result")
    val priorIsolation = previous.path("quarantine").path("commit").asText()
    val resume = isolate.isDefined && previous.path("commit").asText() == "NOT_STARTED" &&
      Set("COMMITTED", "NOT_STARTED")(priorIsolation)
    require(run.path("status").asText() == "QUEUED" || resume, "Run already executed or requires reconciliation")
    val schemaNames = input.columns.toSeq
    val rules = run.path("rules").elements().asScala.toVector
    val actions = rules.map(_.path("definition").path("action").asText())
    require(actions.forall(Set("FLAG", "DROP", "FAIL", "QUARANTINE")), "Unsupported quality action")
    if (append.isDefined && actions.contains("QUARANTINE")) {
      require(isolate.isDefined && run.path("runId").asText().nonEmpty, "An explicit quarantine writer is required")
      require(!schemaNames.exists(n => Set("_dq_rule_ids", "_dq_run_id")(n.toLowerCase(java.util.Locale.ROOT))),
        "Reserved quarantine metadata column")
    }
    val suffix = java.util.UUID.randomUUID().toString.replace("-", "")
    val names = rules.indices.map(i => s"__dq_${suffix}_$i")
    val projected = input.select((schemaNames.map(attribute) ++ rules.zip(names).map { case (rule, name) =>
      condition(input, rule.path("definition"), run).as(name)
    }): _*)
    val marked = if (append.isDefined) projected.persist(StorageLevel.MEMORY_AND_DISK) else projected
    val result = json.createObjectNode()
    val rows = result.putArray("rules")
    try {
      val flags = names.map(attribute)
      if (append.isEmpty && run.at("/sampling/evidence").asBoolean(false)) {
        // 仅上报失败规则个数，禁止上报原始字段或行标识。
        val failures = result.putArray("failures")
        val total = flags.foldLeft(lit(0))((n, flag) => n + when(!flag, 1).otherwise(0))
        marked.select(total).limit(20).collect().foreach(row => failures.add(row.getInt(0)))
      }
      val violations = flags.map(value => !coalesce(value, lit(false)))
      def matches(action: String): Column = actions.zip(violations).collect {
        case (a, violation) if a == action => violation
      }.foldLeft(lit(false))(_ || _)
      val quarantine = matches("QUARANTINE")
      val drop = matches("DROP") && !quarantine
      val aggregates = Seq(count(lit(1)), count(when(violations.foldLeft(lit(false))(_ || _), 1)),
        count(when(drop, 1)), count(when(quarantine, 1))) ++ flags.flatMap { value =>
        Seq(count(when(value, 1)), count(when(!value, 1)), count(when(value.isNull, 1)))
      }
      val counts = marked.agg(aggregates.head, aggregates.tail: _*).head()
      var blocked = false
      rules.zipWithIndex.foreach { case (rule, index) =>
        val entry = rows.addObject().put("ruleId", rule.path("ruleId").asText())
          .put("ruleVersion", rule.path("version").asInt())
        val passed = counts.getLong(3 * index + 4)
        entry.putObject("counts").put("passed", passed).put("failed", counts.getLong(3 * index + 5))
          .put("unknown", counts.getLong(3 * index + 6)).put("notApplicable", 0)
        if (actions(index) == "FAIL") {
          val rate = rule.path("definition").path("minPassRate")
          val threshold = if (rate.isNumber) rate.decimalValue() else java.math.BigDecimal.ONE
          blocked ||= java.math.BigDecimal.valueOf(passed)
            .compareTo(threshold.multiply(java.math.BigDecimal.valueOf(counts.getLong(0)))) < 0
        }
      }
      val writing = append.isDefined && !blocked
      val isolated = if (writing) counts.getLong(3) else 0L
      result.putObject("batch").put("inputRows", counts.getLong(0)).put("violatedRows", counts.getLong(1))
        .put("droppedRows", if (writing) counts.getLong(2) else 0L).put("quarantinedRows", isolated)
      result.put("execution", "SUCCEEDED")
      if (append.isEmpty) result.put("commit", "NOT_APPLICABLE")
      else if (blocked) result.put("commit", "BLOCKED")
      else {
        def commit(target: com.fasterxml.jackson.databind.node.ObjectNode, write: => String): Boolean = {
          try {
            val ref = write
            require(ref != null && ref.trim.nonEmpty && ref.length <= 255)
            target.put("commit", "COMMITTED").put("commitRef", ref)
            true
          } catch {
            case NonFatal(_) =>
              target.put("commit", "UNKNOWN")
              false
          }
        }
        result.put("commit", "NOT_STARTED")
        if (resume) {
          // 经 HTTP 返回的较小计数会解码为 IntNode，本地聚合为 LongNode。统一数字表示再比较。
          val current = json.readTree(result.toString)
          val saved = json.readTree(previous.toString)
          require(isolated > 0 && saved.path("rules") == current.path("rules")
            && saved.path("batch") == current.path("batch"), "Reconciliation must use the same frozen input and counters")
          if (priorIsolation == "COMMITTED") result.set[JsonNode]("quarantine", previous.get("quarantine"))
        }
        val ready = (resume && priorIsolation == "COMMITTED") || isolated == 0 || {
          val hits = rules.zip(violations).map { case (rule, violation) =>
            when(violation, lit(rule.path("ruleId").asText()))
          }
          val evidence = marked.filter(quarantine).select((schemaNames.map(attribute) ++ Seq(
            lit(run.path("runId").asText()).as("_dq_run_id"),
            filter(array(hits: _*), (id: Column) => id.isNotNull).as("_dq_rule_ids"))): _*)
          commit(result.putObject("quarantine"), isolate.get(evidence))
        }
        if (ready) commit(result, append.get(marked.filter(!quarantine && !drop).select(schemaNames.map(attribute): _*)))
      }
    } finally {
      if (append.isDefined) marked.unpersist()
    }
    result
  }

  private def attribute(name: String): Column = col("`" + name.replace("`", "``") + "`")

  private def predicate(node: JsonNode, columns: Set[String]): Column = {
    def child(key: String): Column = predicate(node.path(key), columns)
    if (node.has("col")) {
      val name = node.path("col").asText()
      require(columns.contains(name), s"Quality predicate references a missing column: $name")
      attribute(name)
    } else if (node.has("lit")) {
      lit(literal(node.path("lit")))
    } else node.path("op").asText() match {
      case "eq" => child("left") === child("right")
      case "neq" => child("left") =!= child("right")
      case "lt" => child("left") < child("right")
      case "le" => child("left") <= child("right")
      case "gt" => child("left") > child("right")
      case "gte" | "ge" => child("left") >= child("right")
      case "and" => child("left") && child("right")
      case "or" => child("left") || child("right")
      case "not" => !child("operand")
      case "is_null" => child("operand").isNull
      case "is_not_null" => child("operand").isNotNull
      case "like" => child("left").like(node.path("right").path("lit").asText())
      case "in" => child("operand").isin(node.path("values").elements().asScala
        .map(value => literal(value.path("lit"))).toSeq: _*)
      case other => throw new IllegalArgumentException(s"Unsupported quality predicate operator: $other")
    }
  }

  private def literal(node: JsonNode): Any = {
    if (node.isNull) null
    else if (node.isBoolean) node.asBoolean()
    else if (node.isNumber) node.numberValue()
    else if (node.isTextual) node.asText()
    else throw new IllegalArgumentException("Unsupported quality predicate literal")
  }
}
