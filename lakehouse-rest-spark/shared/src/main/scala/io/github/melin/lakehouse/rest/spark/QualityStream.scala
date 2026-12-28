// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import org.apache.spark.sql.DataFrame

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{FileAlreadyExistsException, Files, Path}
import java.security.MessageDigest
import java.util.UUID

/** 用于 foreachBatch 的受管入口。检查点目录须支持持久、跨进程排他的 CREATE_NEW。 */
object QualityStream {
  private val json = new ObjectMapper()

  final case class Batch(pipeline: String, generation: String, tableId: String, number: Long, offsets: String) {
    require(Seq(pipeline, generation, tableId, offsets).forall(v => v != null && v.trim.nonEmpty) && number >= 0)
    private val identity = json.writeValueAsBytes(Array(pipeline, generation, tableId, number.toString))
    val id: String = UUID.nameUUIDFromBytes(identity).toString
    // 相同批次不同偏移必须命中同一运行并在服务端冲突，不能生成一个新运行。
    val inputRef: String = "stream:" + MessageDigest.getInstance("SHA-256")
      .digest(offsets.getBytes(UTF_8)).map(b => f"${b & 255}%02x").mkString
  }

  /** 实现必须从目标的持久提交记录查证该键，不允许拿最新版本代替。 */
  trait Sink {
    def targetId: String
    def receipt(key: String): Option[String]
    def append(key: String, rows: DataFrame): Unit
  }

  /** 空的领取文件仅表示曾经尝试，不是提交凭证。驱动异常退出后无凭证必须人工核对。 */
  private def once(directory: Path, key: String, sink: Sink, rows: DataFrame): String = {
    def proof(): Option[String] = sink.receipt(key).filter(ref => ref.trim.nonEmpty && ref.length <= 255)
    proof().getOrElse {
      val claimed = try {
        Files.createFile(directory.resolve(key))
        true
      } catch {
        case _: FileAlreadyExistsException => false
      }
      if (claimed) sink.append(key, rows)
      proof().getOrElse(throw new IllegalStateException("Missing durable commit evidence"))
    }
  }

  def process(input: DataFrame, batch: Batch, ledger: Path, client: QualityBatch.Client,
              runToken: String, main: Sink, isolation: Option[Sink]): JsonNode = {
    require(main.targetId == batch.tableId && isolation.forall(s => s.targetId != main.targetId &&
      s.targetId.trim.nonEmpty), "Unexpected quality sink")
    val ref = batch.inputRef + ":" + UUID.nameUUIDFromBytes(isolation.map(_.targetId).getOrElse("").getBytes(UTF_8))
    val run = client.request(batch.id, batch.tableId, ref, runToken)
    require(run.path("inputRef").asText() == ref && run.path("tableId").asText() == batch.tableId)
    val directory = Files.createDirectories(ledger.resolve(batch.id))
    val mainKey = batch.id + "-main"
    val isolationKey = batch.id + "-isolation"
    execute(input, run, directory, mainKey, isolationKey, main, isolation,
      result => client.report(batch.id, result, runToken))
  }

  private[spark] def execute(input: DataFrame, run: JsonNode, directory: Path, mainKey: String,
                             isolationKey: String, main: Sink, isolation: Option[Sink],
                             report: JsonNode => JsonNode): JsonNode = {
    var current = run
    if (current.path("result").isObject) {
      val previous = current.path("result").deepCopy[com.fasterxml.jackson.databind.node.ObjectNode]()
      val secondary = previous.path("quarantine")
      val pendingIsolation = secondary.path("commit").asText() == "UNKNOWN"
      if (pendingIsolation || previous.path("commit").asText() == "UNKNOWN") {
        val receipt = if (pendingIsolation) isolation.flatMap(_.receipt(isolationKey)) else main.receipt(mainKey)
        val proof = receipt.filter(r => r.trim.nonEmpty && r.length <= 255)
          .getOrElse(throw new IllegalStateException("Commit unknown; manual reconciliation required"))
        val target = if (pendingIsolation) secondary.asInstanceOf[com.fasterxml.jackson.databind.node.ObjectNode] else previous
        target.put("commit", "COMMITTED").put("commitRef", proof)
        current = report(previous)
      }
      current.path("result").path("commit").asText() match {
        case "COMMITTED" => return current
        case "NOT_STARTED" if current.at("/result/quarantine/commit").asText() == "COMMITTED" =>
        case _ => throw new IllegalStateException("Quality batch cannot advance the checkpoint")
      }
    }
    val append = (rows: DataFrame) => once(directory, mainKey, main, rows)
    val result = isolation match {
      case Some(sink) => QualityBatch.evaluateWithQuarantine(input, current)(
        rows => once(directory, isolationKey, sink, rows), append)
      case None => QualityBatch.evaluate(input, current)(append)
    }
    val saved = report(result)
    require(saved.at("/result/commit").asText() == "COMMITTED",
      "Quality batch blocked or awaiting reconciliation")
    saved
  }
}
