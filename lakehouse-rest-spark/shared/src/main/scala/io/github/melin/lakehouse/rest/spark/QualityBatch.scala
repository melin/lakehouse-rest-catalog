package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import org.apache.spark.sql.{Column, DataFrame}
import org.apache.spark.sql.functions._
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

    def request(runId: String, tableId: String, inputRef: String, runToken: String, profile: Boolean = false): JsonNode = {
      val body = json.createObjectNode().put("runId", runId).put("tableId", tableId).put("inputRef", inputRef)
      if (profile) body.put("profile", true)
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
    assess(input, run, Some(append))
  }

  /** 只读巡检报告规则命中，保留目标表与输入数据。 */
  def profile(input: DataFrame, run: JsonNode): JsonNode =
    assess(input, run, None)

  private def assess(input: DataFrame, run: JsonNode, append: Option[DataFrame => String]): JsonNode = {
    require(run.path("status").asText() == "QUEUED", "Only an unexecuted run can be assessed")
    val schemaNames = input.columns.toSeq
    val rules = run.path("rules").elements().asScala.toVector
    // 临时列名与用户列无关，投影回原 schema 后才交给表格式 writer。
    val suffix = java.util.UUID.randomUUID().toString.replace("-", "")
    val names = rules.indices.map(i => s"__dq_${suffix}_$i")
    val projected = input.select((schemaNames.map(attribute) ++ rules.zip(names).map { case (rule, name) =>
      predicate(rule.path("definition").path("predicate"), schemaNames.toSet).as(name)
    }): _*)
    val marked = if (append.isDefined) projected.persist(StorageLevel.MEMORY_AND_DISK) else projected
    val result = json.createObjectNode()
    val rows = result.putArray("rules")
    try {
      val flags = names.map(attribute)
      val violations = flags.map(value => !coalesce(value, lit(false)))
      val anyViolation = violations.foldLeft(lit(false))(_ || _)
      val dropViolation = rules.zip(violations).collect {
        case (rule, violation) if rule.path("definition").path("action").asText() == "DROP" => violation
      }.foldLeft(lit(false))(_ || _)
      val aggregates = Seq(count(lit(1)), count(when(anyViolation, 1)),
        count(when(if (append.isDefined) dropViolation else lit(false), 1))) ++ flags.flatMap { value =>
        Seq(count(when(value, 1)), count(when(!value, 1)), count(when(value.isNull, 1)))
      }
      val counts = marked.agg(aggregates.head, aggregates.tail: _*).head()
      result.putObject("batch").put("inputRows", counts.getLong(0))
        .put("violatedRows", counts.getLong(1)).put("droppedRows", counts.getLong(2))
      rules.zipWithIndex.foreach { case (rule, index) =>
        val entry = rows.addObject().put("ruleId", rule.path("ruleId").asText())
          .put("ruleVersion", rule.path("version").asInt())
        entry.putObject("counts").put("passed", counts.getLong(3 * index + 3))
          .put("failed", counts.getLong(3 * index + 4))
          .put("unknown", counts.getLong(3 * index + 5)).put("notApplicable", 0)
      }
      result.put("execution", "SUCCEEDED")
      append match {
        case None => result.put("commit", "NOT_APPLICABLE")
        case Some(write) =>
          val output = marked.filter(!dropViolation).select(schemaNames.map(attribute): _*)
          try {
            val commit = write(output)
            require(commit != null && commit.nonEmpty, "Target must return a commit reference")
            result.put("commit", "COMMITTED").put("commitRef", commit)
          } catch {
            // Writer 异常时可能已经提交，调用方可对账并补报，不能盲目重写。
            case NonFatal(_) => result.put("commit", "UNKNOWN")
          }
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
      case "ge" => child("left") >= child("right")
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
