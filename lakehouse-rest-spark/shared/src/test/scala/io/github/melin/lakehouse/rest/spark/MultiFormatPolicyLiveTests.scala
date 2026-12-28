// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import java.util.UUID

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.{BeforeEach, Test}
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Assumptions.assumeTrue

/** 仅由隔离的本地 H2 验收脚本开启。三种连接器实际写入数据，策略通过管理面发布。 */
class MultiFormatPolicyLiveTests {
  private val http = HttpClient.newHttpClient()
  private val db = "policy_" + UUID.randomUUID().toString.replace("-", "").take(10)
  private val json = new ObjectMapper()

  @BeforeEach
  def requireLocalServer(): Unit = {
    assumeTrue(sys.props.get("e2e.policy.enabled").contains("true"))
    require(LiveSparkSession.isAvailable && LiveSparkSession.lanceEnabled)
  }

  private def request(path: String, method: String, expected: Int, body: String = ""): String = {
    val response = send(path, method, body)
    assertEquals(expected, response.statusCode(), s"$method $path")
    response.body()
  }

  private def send(path: String, method: String, body: String): HttpResponse[String] = {
    val builder = HttpRequest.newBuilder(URI.create(LiveSparkSession.catalogUrl + path))
      .timeout(Duration.ofSeconds(30))
      .header("Authorization", "Bearer " + LiveSparkSession.token)
      .header("Content-Type", "application/json")
    if (path.endsWith("/quality/runs")) builder.header("X-Quality-Run-Token", UUID.randomUUID().toString)
    if (method == "GET") builder.header("X-Iceberg-Access-Delegation", "vended-credentials")
    http.send(builder.method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
      HttpResponse.BodyHandlers.ofString())
  }

  // 所有调用都到达屏障后再发请求，不依赖线程调度先后或固定延时。
  private def race(actions: (() => Int)*): List[Int] = {
    val pool = java.util.concurrent.Executors.newFixedThreadPool(actions.size)
    val gate = new java.util.concurrent.CyclicBarrier(actions.size)
    try {
      val tasks = actions.toList.map(action => pool.submit(new java.util.concurrent.Callable[Int] {
        override def call(): Int = {
          gate.await(30, java.util.concurrent.TimeUnit.SECONDS)
          action()
        }
      }))
      tasks.map(_.get(90, java.util.concurrent.TimeUnit.SECONDS))
    } finally pool.shutdownNow()
  }

  @Test def paimon(): Unit = {
    verify(LiveSparkSession.catalog, " USING paimon")
  }

  @Test def iceberg(): Unit = {
    LiveSparkSession.ensureIcebergCatalog()
    verify(LiveSparkSession.icebergCatalog, " USING iceberg")
  }

  @Test def lance(): Unit = {
    LiveSparkSession.lanceEnsureCatalog()
    verify(LiveSparkSession.lanceCatalog, "")
  }

  private def verify(catalog: String, usingClause: String): Unit = {
    val admin = LiveSparkSession.instance
    val table = s"$catalog.$db.orders"
    admin.sql(s"CREATE NAMESPACE $catalog.$db").collect()
    admin.sql(s"CREATE TABLE $table (id BIGINT, region STRING, phone STRING, secret STRING)$usingClause").collect()
    admin.sql(s"INSERT INTO $table VALUES (1,'CN','13800000001','a'),(2,'US','13900000002','b'),(3,'CN','13700000003','c')").collect()
    admin.sql(s"GRANT SELECT ON TABLE $db.orders IN CATALOG $catalog TO USER e2e_limited").collect()
    admin.sql(s"GRANT DESCRIBE ON TABLE $db.orders IN CATALOG $catalog TO USER e2e_limited").collect()
    if (catalog == LiveSparkSession.catalog) {
      admin.sql(s"GRANT DESCRIBE ON DATABASE default IN CATALOG $catalog TO USER e2e_limited").collect()
      admin.sql(s"GRANT DESCRIBE ON DATABASE $db IN CATALOG $catalog TO USER e2e_limited").collect()
    }
    val reader = LiveSparkSession.sessionAs("limited")
    reader.conf.set(PaimonRestManagement.TOKEN, "limited")
    // FILE 仓库由引擎直接读取。取票与表 SELECT 是两项权限，受保护表不向引擎发票。
    if (catalog == LiveSparkSession.catalog) {
      reader.conf.set(s"spark.sql.catalog.$catalog.data-token.enabled", "false")
    }
    assertEquals(3L, reader.table(table).count())

    // 先验证同一身份确实能取票，Iceberg 还会在这里预热凭据缓存。
    val iceberg = catalog == LiveSparkSession.icebergCatalog
    val path = if (iceberg) s"/v1/$catalog/namespaces/$db/tables/orders"
      else s"/lance/v1/table/$catalog$$$db$$orders/describe"
    if (iceberg) {
      assertTrue(json.readTree(request(path + "/credentials", "GET", 200)).path("credentials").size() > 0)
      assertTrue(json.readTree(request(path, "GET", 200)).path("storage-credentials").size() > 0)
    } else if (catalog == LiveSparkSession.lanceCatalog) {
      val options = json.readTree(request(path + "?vend_credentials=true", "POST", 200, "{}"))
      assertTrue(options.path("storage_options").hasNonNull("expires_at_millis"))
    }

    request(s"/api/management/v1/policies/tables/$catalog/$db/orders", "PUT", 200,
      """{"rowFilter":{"op":"eq","left":{"col":"region"},"right":{"lit":"CN"}},
        |"masks":[{"column":"phone","mask":{"fn":"show_first_n","args":[4]}},
        |{"column":"region","mask":{"fn":"replace_with_null"}}],"hiddenColumns":["secret"]}""".stripMargin)
    // 用有取票权限的管理员检查，避免把普通用户缺少授权的 403 当作策略生效。
    if (iceberg) {
      val metadata = json.readTree(request(path, "GET", 200))
      assertTrue(metadata.has("metadata"))
      assertFalse(metadata.hasNonNull("storage-credentials") || metadata.hasNonNull("credentials"))
      assertTrue(request(path + "/credentials", "GET", 403).contains("protected table"))
    } else if (catalog == LiveSparkSession.lanceCatalog) {
      val metadata = json.readTree(request(path, "POST", 200, "{}"))
      assertEquals(0, metadata.path("storage_options").size())
      assertTrue(request(path + "?vend_credentials=true", "POST", 403, "{}").contains("protected table"))
    }

    reader.conf.set("spark.lakehouse.rest.policy.enforced", "false")
    reader.conf.set("spark.lakehouse.rest.policy.fail-open", "true")
    val all = reader.sql(s"SELECT * FROM $table ORDER BY id")
    assertEquals(List("id", "region", "phone"), all.columns.toList)
    val rows = all.collect().toList
    assertEquals(List(1L, 3L), rows.map(_.getLong(0)))
    assertTrue(rows.forall(_.isNullAt(1)))
    assertEquals(List("1380nnnnnnn", "1370nnnnnnn"), rows.map(_.getString(2)))
    def scalar(sql: String): Long = reader.sql(sql).head().getLong(0)
    assertEquals(0L, scalar(s"SELECT count(*) FROM $table WHERE phone = '13800000001'"))
    assertEquals(2L, scalar(s"WITH x AS (SELECT id FROM $table) SELECT count(*) FROM x a JOIN $table b ON a.id=b.id"))
    assertEquals(2L, scalar(s"SELECT 0 + (SELECT count(*) FROM $table)"))
    assertEquals(0L, scalar(s"SELECT count(*) FROM $table WHERE id IN (SELECT id FROM $table WHERE phone='13800000001')"))
    def refused(sql: String, reason: String): Unit = {
      val ex = assertThrows(classOf[Exception], () => { reader.sql(sql).collect(); () })
      assertTrue(Iterator.iterate[Throwable](ex)(_.getCause).takeWhile(_ != null)
        .exists(t => Option(t.getMessage).exists(_.contains(reason))), ex.toString)
    }
    refused(s"SELECT secret FROM $table", "hidden")
    assertEquals(List("id", "region", "phone"), reader.table(table).columns.toList)
    refused(s"SELECT id FROM $table WHERE secret = 'a'", "secret")
    refused(s"SELECT max(secret) FROM $table", "secret")
    refused(s"CACHE TABLE $table", "CACHE TABLE")
    val alias = "alt_" + table
    val aliased = reader.sql(s"SELECT * FROM $alias ORDER BY id")
    assertEquals(all.columns.toList, aliased.columns.toList)
    assertEquals(rows, aliased.collect().toList)
    refused(s"SELECT secret FROM $alias", "hidden")
    refused(s"SELECT a.id FROM $table a JOIN $table b ON a.secret=b.secret", "secret")
    val view = "hidden_" + db
    // Spark 允许延迟解析视图定义，因此要执行查询才能判定。
    reader.sql(s"CREATE TEMP VIEW $view AS SELECT secret FROM $table").collect()
    try {
      refused(s"SELECT * FROM $view", "secret")
    } finally {
      reader.catalog.dropTempView(view)
    }
    val option = if (catalog == LiveSparkSession.lanceCatalog) "parent" else "warehouse"
    val key = s"spark.sql.catalog.alt_$catalog.$option"
    reader.conf.set(key, "unrelated")
    try {
      refused(s"SELECT id FROM $alias", "Untrusted catalog setting")
    } finally {
      reader.conf.set(key, catalog)
    }
    admin.sql(s"REVOKE SELECT ON TABLE $db.orders IN CATALOG $catalog FROM USER e2e_limited").collect()
    refused(s"SELECT id FROM $table", "cannot resolve data policies")
    refused(s"SELECT id FROM $alias", "cannot resolve data policies")
    evolution(catalog, usingClause, refused)
  }

  /** 先发布再改列，验证当前策略和新质量运行均不能套用旧字段。 */
  private def evolution(catalog: String, usingClause: String, refused: (String, String) => Unit): Unit = {
    val spark = LiveSparkSession.instance
    val target = s"$catalog.$db.evolving"
    spark.sql(s"CREATE TABLE $target (id BIGINT, phone STRING)$usingClause").collect()
    spark.sql(s"INSERT INTO $target VALUES (1,'13800000001')").collect()
    spark.sql(s"GRANT SELECT ON TABLE $db.evolving IN CATALOG $catalog TO USER e2e_limited").collect()
    spark.sql(s"GRANT DESCRIBE ON TABLE $db.evolving IN CATALOG $catalog TO USER e2e_limited").collect()
    val lookup = if (catalog == LiveSparkSession.catalog) s"/v1/$catalog/databases/$db/tables/evolving"
      else s"/api/console/v1/tables/lookup?prefix=$catalog&database=$db&table=evolving"
    val id = json.readTree(request(lookup, "GET", 200)).get("id").asText()
    val api = "/api/management/v1"
    val resolve = s"$api/policies/resolve?catalog=$catalog&tables=$db.evolving"
    val policy = s"$api/policies/tables/$catalog/$db/evolving"
    val quality = s"$api/catalogs/$catalog/quality"
    val preview = s"/api/console/v1/tables/$id/preview"
    val lineage = s"$api/lineage/runs"
    val runId = UUID.randomUUID().toString
    // 明确上报一条常量列映射，与 Spark 自动采集的其他运行分开断言。
    def capture(runId: String): Unit = {
      request(lineage, "POST", 200, s"""{"runs":[{"runId":"$runId","engine":"SPARK","engineVersion":"${spark.version}","statementType":"INSERT",
      |"writeMode":"APPEND","mode":"BATCH","sqlHash":"$runId","sources":[],
      |"targets":[{"table":"$target","columns":[{"targetColumn":"phone","kind":"DIRECT","sources":[]}]}]}]}""".stripMargin)
    }
    capture(runId)
    def columnCount(): Int = json.readTree(request(s"$lineage/$runId", "GET", 200))
      .at("/targets/0/columns").size()
    assertEquals(1, columnCount())
    def definition(column: String, version: String = ""): String =
      s"""{${version}"tableId":"$id","name":"phone-required","dimension":"COMPLETENESS",
        |"column":"$column","severity":"WARN","action":"FLAG"}""".stripMargin
    val ruleId = json.readTree(request(quality + "/rules", "POST", 201, definition("phone"))).get("ruleId").asText()
    def start(status: Int): Unit = {
      val run = s"""{"runId":"${UUID.randomUUID()}","tableId":"$id","inputRef":"batch:$db"}"""
      val response = request(quality + "/runs", "POST", status, run)
      if (status == 409) assertTrue(response.contains("field identity"), response)
    }
    val initial = """{"hiddenColumns":["phone"]}"""
    def publish(body: String): Int = send(policy, "PUT", body).statusCode()
    assertEquals(List(200, 409), race(() => publish(initial), () => publish(initial)).sorted)
    val original = json.readTree(request(preview, "POST", 200, "{}")).get("snapshotId").asLong()
    assertTrue(original > 0)
    // 两个 Spark 版本共用一个服务，目录级绑定不能影响下一次演进的前置断言。
    val tagKey = "evolution." + db
    val tag = s"""{"catalog":"$catalog","database":"$db","table":"evolving","column":"phone",
                 |"tagKey":"$tagKey","tagValue":"private"}""".stripMargin
    request(api + "/column-tags", "PUT", 200, tag)
    assertTrue(request(resolve, "GET", 200).contains("phone"))
    start(202)
    val lance = catalog == LiveSparkSession.lanceCatalog
    val location = if (lance) json.readTree(request(s"/lance/v1/table/$catalog$$$db$$evolving/describe",
      "POST", 200, "{}")).get("location").asText() else ""
    def addOnce(name: String): Int = {
      if (lance) {
        val dataset = org.lance.Dataset.open(location)
        try dataset.addColumns(java.util.Collections.singletonList(
          org.apache.arrow.vector.types.pojo.Field.nullable(name, org.apache.arrow.vector.types.pojo.ArrowType.Utf8.INSTANCE)))
        finally dataset.close()
      } else spark.newSession().sql(s"ALTER TABLE $target ADD COLUMNS ($name STRING)").collect()
      200
    }
    // 原生客户端拥有冲突处理权。仅对明确未提交的并发冲突重开会话或数据集重试一次。
    def add(name: String): Int = try addOnce(name) catch {
      case _: org.apache.iceberg.exceptions.CommitFailedException if catalog == LiveSparkSession.icebergCatalog =>
        spark.catalog.refreshTable(target)
        addOnce(name)
      case e: RuntimeException if lance && Option(e.getMessage).exists(_.contains("Retryable commit conflict")) =>
        addOnce(name)
    }
    // 两个独立的 DDL 与两个相同 baseVersion 的发布竞争，最终检查两列及唯一获胜的策略。
    val first = """{"baseVersion":1,"hiddenColumns":["phone"]}"""
    val second = """{"baseVersion":1,"hiddenColumns":["phone","id"]}"""
    val results = race(() => add("note_a"), () => add("note_b"), () => publish(first), () => publish(second))
    assertEquals(List(200, 200), results.take(2))
    assertEquals(List(200, 409), results.drop(2).sorted)
    val winner = json.readTree(request(policy, "GET", 200))
    assertEquals(2, winner.get("version").asInt())
    assertEquals(if (results(2) == 200) 1 else 2, winner.get("hiddenColumns").size())
    spark.catalog.refreshTable(target)
    val fields = spark.table(target).schema.fieldNames.toSet
    assertTrue(Set("note_a", "note_b").subsetOf(fields), fields.toString)
    println(s"SCHEMA_RACE spark=${spark.version} catalog=$catalog add=note_a,note_b publish=${results.drop(2).sorted.mkString(",")}")
    request(resolve, "GET", 200)
    start(202)
    def rename(): Int = {
      if (lance) {
        val dataset = org.lance.Dataset.open(location)
        try dataset.alterColumns(java.util.Collections.singletonList(
          new org.lance.schema.ColumnAlteration.Builder("phone").rename("mobile").build()))
        finally dataset.close()
      } else spark.sql(s"ALTER TABLE $target RENAME COLUMN phone TO mobile").collect()
      200
    }
    val competing = race(() => rename(), () => publish("""{"baseVersion":2,"hiddenColumns":["phone"]}"""))
    assertTrue(Set(200, 400, 409).contains(competing(1)), competing.toString)
    val baseVersion = if (competing(1) == 200) 3 else 2
    assertEquals(baseVersion, json.readTree(request(policy, "GET", 200)).get("version").asInt())
    add("phone")
    assertEquals(id, json.readTree(request(lookup, "GET", 200)).get("id").asText())
    assertTrue(request(resolve, "GET", 409).contains("field identity"))
    refused(s"SELECT * FROM $target", "cannot resolve data policies")
    request(preview, "POST", 409, "{}")
    start(409)
    request(policy, "PUT", 200, s"""{"baseVersion":$baseVersion,"hiddenColumns":["mobile"]}""")
    request(quality + "/rules/" + ruleId, "PUT", 200,
      definition("mobile", """"baseVersion":1,"""))
    start(202)
    // 新 phone 已经不在隐藏列中，旧运行仍不可指向它。
    assertEquals(0, columnCount())
    val fresh = UUID.randomUUID().toString
    capture(fresh)
    assertEquals(1, json.readTree(request(s"$lineage/$fresh", "GET", 200)).at("/targets/0/columns").size())
    assertEquals(0, columnCount())
    val rows = request(preview, "POST", 200, "{}")
    assertEquals(1, json.readTree(rows).get("rows").size(), rows)
    assertTrue(rows.contains("phone"), rows)
    assertFalse(rows.contains("13800000001"), rows)
    assertTrue(request(resolve, "GET", 200).contains("mobile"))
    val historical = request(preview, "POST", 409, s"""{"snapshotId":$original}""")
    assertTrue(historical.contains("Historical schema"), historical)
    // 显式隐藏策略已重新发布，单独验证旧标签不会套用到同名新列。
    request(api + "/tag-mask-bindings", "PUT", 200,
      s"""{"catalog":"$catalog","tagKey":"$tagKey","mask":{"fn":"hash","args":["MD5"]}}""")
    assertTrue(request(resolve, "GET", 409).contains("field identity"))
    request(api + "/column-tags", "PUT", 200, tag.replace("{", """{"entityVersion":0,"""))
    assertTrue(request(resolve, "GET", 200).contains("phone"))
  }
}
