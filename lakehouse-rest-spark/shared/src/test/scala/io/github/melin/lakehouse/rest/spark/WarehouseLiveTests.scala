// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import com.fasterxml.jackson.databind.{JsonNode, ObjectMapper}
import org.apache.spark.sql.Row
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.file.{Files, Paths}
import java.time.Duration
import scala.collection.JavaConverters._

/** 写入和重读必须由不同 JVM 执行，避免 Spark 缓存掩盖服务端没有物化元数据的问题。 */
@EnabledIfSystemProperty(named = "e2e.warehouse.phase", matches = "write|read")
class WarehouseLiveTests {
  private val mapper = new ObjectMapper()
  private val client = HttpClient.newHttpClient()
  private val db = System.getProperty("e2e.warehouse.database")
  private val paimon = LiveSparkSession.catalog
  private val iceberg = LiveSparkSession.icebergCatalog
  private val orders = s"$paimon.$db.orders"
  private val daily = s"$iceberg.$db.daily"
  private def sql(query: String) = LiveSparkSession.instance.sql(query).collect().toList

  private def get(path: String): JsonNode = {
    val request = HttpRequest.newBuilder(URI.create(LiveSparkSession.catalogUrl + path))
      .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + LiveSparkSession.token).build()
    val response = client.send(request, HttpResponse.BodyHandlers.ofString())
    assertEquals(200, response.statusCode(), () => path + " " + response.body().take(300))
    mapper.readTree(response.body())
  }

  @Test
  def reopenManagedTables(): Unit = {
    require(db != null && db.matches("frs_[a-z0-9_]+"))
    val write = System.getProperty("e2e.warehouse.phase") == "write"
    assertEquals(!write, java.lang.Boolean.getBoolean("e2e.native.first"))
    if (write) {
      LiveSparkSession.ensureIcebergCatalog()
      sql(s"CREATE DATABASE $paimon.$db")
      sql(s"CREATE NAMESPACE $iceberg.$db")
      sql(s"CREATE TABLE $orders (id INT, amount INT, dt STRING) USING paimon PARTITIONED BY (dt) " +
        "TBLPROPERTIES ('primary-key'='id,dt', 'bucket'='1')")
      sql(s"INSERT INTO $orders VALUES (1,10,'2025-01-01')")
      sql(s"INSERT INTO $orders VALUES (1,20,'2025-01-01'), (2,30,'2025-01-02')")
      sql(s"CREATE TABLE $daily (id INT, amount INT, ts TIMESTAMP) USING iceberg PARTITIONED BY (days(ts))")
      for (id <- 1 to 2) {
        sql(s"INSERT INTO $daily SELECT id, amount, CAST(dt AS TIMESTAMP) FROM $orders WHERE id=$id")
      }
    }
    // 管理语句与普通引擎语句在同一会话交替执行。只在 Paimon 目录授权。
    val role = db + "_role"
    if (write) {
      sql(s"CREATE PRINCIPAL ROLE $role")
      sql(s"GRANT CREATEDATABASE ON CATALOG $paimon TO ROLE $role")
    }
    def grants(catalog: String) = sql(s"SHOW PERMISSIONS IN CATALOG $catalog").filter(_.getString(1) == "role:" + role)
    assertEquals(List(paimon), grants(paimon).map(_.getString(0)))
    assertTrue(grants(iceberg).isEmpty)
    assertEquals(List(Row(1, 20, "2025-01-01"), Row(2, 30, "2025-01-02")),
      sql(s"SELECT * FROM $orders ORDER BY id"))
    assertEquals(List(Row(1, 20), Row(2, 30)), sql(s"SELECT id, amount FROM $daily ORDER BY id"))
    if (!write) {
      verifyMaterialization()
      verifySnapshots()
      verifyLineage()
    }
  }

  private def verifyMaterialization(): Unit = {
    val table = get(s"/v1/$paimon/databases/$db/tables/orders")
    assertEquals(List("id", "dt"), table.at("/schema/primaryKeys").elements().asScala.map(_.asText()).toList)
    assertEquals("dt", table.at("/schema/partitionKeys/0").asText())
    val path = Paths.get(URI.create(table.path("path").asText()))
    val latest = Files.readString(path.resolve("snapshot/LATEST")).trim.toLong
    assertTrue(latest >= 2)
    val pointer = mapper.readTree(Files.readAllBytes(path.resolve(s"snapshot/snapshot-$latest")))
    assertEquals(latest, pointer.path("id").asLong())
    assertTrue(Files.isRegularFile(path.resolve("schema/schema-" + pointer.path("schemaId").asLong())))
    val files = Files.walk(path)
    try assertTrue(files.iterator().asScala.exists(p => p.toString.contains("bucket-") &&
      Files.isRegularFile(p) && Files.size(p) > 0)) finally files.close()
  }

  private def verifySnapshots(): Unit = {
    val md = get(s"/v1/$iceberg/namespaces/$db/tables/daily").path("metadata")
    assertEquals("day", md.at("/partition-specs/0/fields/0/transform").asText())
    val snapshots = md.path("snapshots").elements().asScala.toList.sortBy(_.path("sequence-number").asLong())
    assertEquals(2, snapshots.size)
    val api = "/api/console/v1/tables"
    val key = get(s"$api/lookup?prefix=$iceberg&database=$db&table=daily").path("id").asText()
    assertTrue(key.nonEmpty)
    val plugin = LiveSparkSession.instance.sessionState.catalogManager.catalog(iceberg)
      .asInstanceOf[org.apache.spark.sql.connector.catalog.TableCatalog]
    val ident = org.apache.spark.sql.connector.catalog.Identifier.of(Array(db), "daily")
    val table = plugin.loadTable(ident).asInstanceOf[org.apache.iceberg.spark.source.SparkTable].table()
    // 切回第一版，防止服务端忽略 snapshotId 或复用最新快照。
    for (idx <- List(0, 1, 0)) {
      val snap = snapshots(idx)
      val id = snap.path("snapshot-id").asText()
      val actual = get(s"$api/$key/snapshot-files?snapshotId=$id&page=1&pageSize=50")
      val files = actual.path("items").elements().asScala.toList
      val manifest = table.newScan().useSnapshot(id.toLong).planFiles()
      val expected = try {
        manifest.iterator().asScala.map { task =>
          val file = task.file()
          (file.path().toString.split("/").last, file.fileSizeInBytes(), file.recordCount())
        }.toList.sorted
      } finally manifest.close()
      assertEquals(idx + 1, expected.size)
      assertEquals(expected, files.map(f => (f.path("name").asText(), f.path("bytes").asLong(), f.path("records").asLong())).sorted)
      assertEquals(expected.size, actual.at("/meta/total").asInt())
      assertEquals(expected.map(_._3).sum, snap.at("/summary/total-records").asLong())
      assertEquals(expected.map(_._2).sum, snap.at("/summary/total-files-size").asLong())
      assertEquals(expected.size, snap.at("/summary/total-data-files").asInt())
    }
  }

  private def verifyLineage(): Unit = {
    val api = "/api/management/v1/lineage/runs"
    val runs = get(s"$api?ref=$daily&limit=10").path("runs").elements().asScala.toList
    assertEquals(2, runs.size)
    for (run <- runs) {
      val detail = get(api + "/" + run.path("runId").asText())
      assertEquals(daily, detail.at("/targets/0/table").asText())
      val columns = detail.at("/targets/0/columns").elements().asScala.toList
      val edges = columns.flatMap(c => c.path("sources").elements().asScala.map(s =>
        (c.path("targetColumn").asText(), s.path("table").asText(), s.path("column").asText())))
      assertEquals(Set(("id", orders, "id"), ("amount", orders, "amount"), ("ts", orders, "dt")), edges.toSet)
    }
  }
}
