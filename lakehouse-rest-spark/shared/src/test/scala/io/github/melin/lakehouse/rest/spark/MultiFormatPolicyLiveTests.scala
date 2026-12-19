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
    val builder = HttpRequest.newBuilder(URI.create(LiveSparkSession.catalogUrl + path))
      .timeout(Duration.ofSeconds(30))
      .header("Authorization", "Bearer " + LiveSparkSession.token)
      .header("Content-Type", "application/json")
    if (method == "GET") builder.header("X-Iceberg-Access-Delegation", "vended-credentials")
    val response = http.send(builder.method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
      HttpResponse.BodyHandlers.ofString())
    assertEquals(expected, response.statusCode(), s"$method $path")
    response.body()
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
    // FRS-0014 约定 Iceberg 和 Lance 的目录映射。Paimon 别名单独复验。
    val checkAlias = catalog != LiveSparkSession.catalog || sys.props.get("e2e.policy.paimon-alias").contains("true")
    val alias = "alt_" + table
    if (checkAlias) {
      val aliased = reader.sql(s"SELECT * FROM $alias ORDER BY id")
      assertEquals(all.columns.toList, aliased.columns.toList)
      assertEquals(rows, aliased.collect().toList)
      refused(s"SELECT secret FROM $alias", "hidden")
    }
    refused(s"SELECT a.id FROM $table a JOIN $table b ON a.secret=b.secret", "secret")
    val view = "hidden_" + db
    // Spark 允许延迟解析视图定义，因此要执行查询才能判定。
    reader.sql(s"CREATE TEMP VIEW $view AS SELECT secret FROM $table").collect()
    try {
      refused(s"SELECT * FROM $view", "secret")
    } finally {
      reader.catalog.dropTempView(view)
    }
    if (checkAlias) {
      val option = if (catalog == LiveSparkSession.lanceCatalog) "parent" else "warehouse"
      val key = s"spark.sql.catalog.alt_$catalog.$option"
      reader.conf.set(key, "unrelated")
      refused(s"SELECT id FROM $alias", "Untrusted catalog setting")
      reader.conf.set(key, catalog)
    }
    admin.sql(s"REVOKE SELECT ON TABLE $db.orders IN CATALOG $catalog FROM USER e2e_limited").collect()
    refused(s"SELECT id FROM $table", "cannot resolve data policies")
    if (checkAlias) refused(s"SELECT id FROM $alias", "cannot resolve data policies")
  }
}
