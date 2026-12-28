// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.ObjectMapper
import com.sun.net.httpserver.HttpServer
import org.apache.spark.sql.SparkSession

import java.net.{InetSocketAddress, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.concurrent.{ArrayBlockingQueue, ConcurrentHashMap, CountDownLatch, ThreadPoolExecutor, TimeUnit}
import scala.util.control.NonFatal

/** 受信任的 Spark 进程。HTTP 只接收目录签发的固定版本巡检。 */
object QualityProfileWorker {
  private val json = new ObjectMapper()
  private val log = org.slf4j.LoggerFactory.getLogger(getClass)

  final class Worker(spark: SparkSession, management: URI, apiToken: String, dispatchToken: String, port: Int)
      extends AutoCloseable {
    require(dispatchToken.length >= 32 && apiToken.nonEmpty, "Quality worker credentials are required")
    private val http = HttpClient.newHttpClient()
    private val active = ConcurrentHashMap.newKeySet[String]()
    private val pool = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue[Runnable](16))
    private val server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16)
    server.createContext("/profile", exchange => {
      var status = 400
      try {
        val auth = Option(exchange.getRequestHeaders.getFirst("Authorization")).getOrElse("")
        if (!MessageDigest.isEqual(auth.getBytes(UTF_8), s"Bearer $dispatchToken".getBytes(UTF_8))) {
          status = 403
        } else if (exchange.getRequestMethod != "POST") {
          status = 405
        } else {
          val bytes = exchange.getRequestBody.readNBytes(1024 * 1024 + 1)
          require(bytes.length <= 1024 * 1024, "Quality dispatch payload too large")
          val body = json.readTree(bytes)
          val run = body.path("run")
          val id = java.util.UUID.fromString(run.path("runId").asText()).toString
          val input = run.path("inputRef").asText()
          val format = body.path("format").asText()
          val prefix = format match {
            case "PAIMON" | "ICEBERG" => "snapshot:"
            case "LANCE" => "version:"
            case _ => throw new IllegalArgumentException("Unsupported quality profile format")
          }
          require(input.matches(prefix + "[1-9][0-9]{0,18}"), "Invalid fixed version")
          val version = input.stripPrefix(prefix).toLong
          val catalog = body.path("catalog").asText()
          val database = body.path("database").asText()
          val table = body.path("table").asText()
          require(Seq(catalog, database, table).forall(_.nonEmpty), "Invalid table reference")
          val callback = Option(exchange.getRequestHeaders.getFirst("X-Quality-Run-Token")).getOrElse("")
          require(callback.length >= 32 && callback.length <= 256, "Invalid run token")
          if (active.add(id)) {
            try {
              pool.execute(() => {
                try {
                  val client = new QualityBatch.Client(management.resolve(
                    management.toString.stripSuffix("/") + "/catalogs/" +
                      java.net.URLEncoder.encode(catalog, UTF_8) + "/quality/runs"), apiToken)
                  val latest = client.load(id)
                  if (latest.path("status").asText() == "QUEUED") {
                    require(latest.path("tableId") == run.path("tableId") && latest.path("inputRef") == run.path("inputRef"),
                      "Quality dispatch does not match the persisted run")
                    val ref = Seq(catalog, database, table).map(quoted).mkString(".")
                    val report = try {
                      def requireTableIdentity(): Unit = {
                        val root = management.toString.stripSuffix("/").stripSuffix("/api/management/v1")
                        val path = if (format == "PAIMON")
                          s"/v1/${encoded(catalog)}/databases/${encoded(database)}/tables/${encoded(table)}"
                        else s"/api/console/v1/tables/lookup?prefix=${encoded(catalog)}&database=${encoded(database)}&table=${encoded(table)}"
                        val request = HttpRequest.newBuilder(URI.create(root + path)).timeout(Duration.ofSeconds(10))
                          .header("Authorization", s"Bearer $apiToken").GET().build()
                        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
                        require(response.statusCode() == 200 &&
                          json.readTree(response.body()).path("id") == latest.path("tableId"),
                          "Quality profile table identity changed")
                      }
                      requireTableIdentity()
                      // VERSION AS OF 要求连接器显式实现版本加载，避免未知读取选项被静默忽略。
                      val data = if (format == "PAIMON") spark.read.option("scan.snapshot-id", version).table(ref)
                        else spark.sql(s"SELECT * FROM $ref VERSION AS OF $version")
                      val stats = QualityBatch.profile(data, latest)
                      requireTableIdentity()
                      stats
                    } catch {
                      case NonFatal(error) =>
                        log.warn(s"Quality run $id failed: ${error.getClass.getSimpleName}")
                        val failure = json.createObjectNode().put("execution", "ERROR").put("commit", "NOT_APPLICABLE")
                        failure.putArray("rules")
                        failure
                    }
                    client.report(id, report, callback)
                  }
                } catch {
                  case NonFatal(error) => log.warn(s"Quality run $id could not report: ${error.getClass.getSimpleName}")
                } finally active.remove(id)
              })
              status = 202
            } catch {
              case _: java.util.concurrent.RejectedExecutionException =>
                active.remove(id)
                status = 503
            }
          } else status = 202
        }
      } catch {
        case NonFatal(_) => status = 400
      } finally {
        exchange.sendResponseHeaders(status, -1)
        exchange.close()
      }
    })
    server.start()

    override def close(): Unit = {
      server.stop(0)
      pool.shutdownNow()
    }
  }

  private def encoded(value: String): String =
    java.net.URLEncoder.encode(value, UTF_8).replace("+", "%20")

  private def quoted(value: String): String = "`" + value.replace("`", "``") + "`"

  def main(args: Array[String]): Unit = {
    val spark = SparkSession.builder().appName("lakehouse-quality-profile").getOrCreate()
    val worker = new Worker(spark, URI.create(sys.env("LAKEHOUSE_QUALITY_MANAGEMENT_URL")),
      sys.env("LAKEHOUSE_QUALITY_API_TOKEN"), sys.env("LAKEHOUSE_QUALITY_DISPATCH_TOKEN"),
      sys.env.getOrElse("LAKEHOUSE_QUALITY_PORT", "18082").toInt)
    sys.addShutdownHook(worker.close())
    new CountDownLatch(1).await()
  }
}
