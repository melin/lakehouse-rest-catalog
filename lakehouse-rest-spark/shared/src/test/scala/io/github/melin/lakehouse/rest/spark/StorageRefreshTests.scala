// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import java.io.InputStream
import java.net.URI
import java.util.Arrays
import scala.io.Source

import software.amazon.awssdk.auth.credentials.{AwsSessionCredentials, StaticCredentialsProvider}
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.connector.catalog.{Identifier, TableCatalog}
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.lance.namespace.LanceNamespace
import org.lance.namespace.model.DescribeTableRequest

/** 由 scripts/test-storage-refresh.py 提供隔离的 REST、STS 和对象存储。 */
@EnabledIfSystemProperty(named = "lakehouse.refresh.port", matches = "[0-9]+")
class StorageRefreshTests {
  private val base = "http://127.0.0.1:" + System.getProperty("lakehouse.refresh.port")
  private val endpoint = System.getProperty("lakehouse.refresh.store")
  private val id = Identifier.of(Array("db"), "orders")

  private def catalog(name: String, cls: String, settings: (String, String)*): TableCatalog = {
    val spark = StorageRefreshTests.session
    val prefix = "spark.sql.catalog." + name
    spark.conf.set(prefix, cls)
    val defaults = if (name == "la") Seq.empty else Seq("uri" -> base, "warehouse" -> name, "token" -> "root")
    (defaults ++ settings).foreach {
      case (k, v) => spark.conf.set(prefix + "." + k, v)
    }
    spark.sessionState.catalogManager.catalog(name).asInstanceOf[TableCatalog]
  }

  private def expiry(kind: String, name: String): Long = {
    val source = Source.fromURL(base + "/report/" + kind + "/" + name)
    try source.mkString.trim.toLong finally source.close()
  }

  @org.junit.jupiter.api.AfterEach
  def completed(): Unit = {
    val source = Source.fromURL(base + "/completed/" + StorageRefreshTests.session.version)
    try assertEquals("1", source.mkString) finally source.close()
  }

  private def read(stream: InputStream): Unit = {
    try assertEquals("refresh-ok", new String(stream.readAllBytes(), "UTF-8"))
    finally stream.close()
  }

  private def crossExpiry(name: String)(probe: => Unit): Unit = {
    probe
    val first = if (name == "ic") expiry("calls", "delegated") else expiry("reads", name)
    assertTrue(first - System.currentTimeMillis() <= 12000L)
    assertTrue(first > System.currentTimeMillis())
    assertTrue(expiry("reads", name) >= first)
    Thread.sleep(math.max(0L, first - System.currentTimeMillis() - 4000L))
    probe
    val refreshed = expiry("reads", name)
    assertTrue(System.currentTimeMillis() < first, "首票到期前必须完成临期读取")
    assertTrue(refreshed > first, "临期读取必须使用新票")
    Thread.sleep(math.max(0L, first - System.currentTimeMillis() + 500L))
    probe
    val second = expiry("reads", name)
    assertTrue(second > first)
    assertEquals(second, expiry("calls", name))
    println(s"FRS-0077 ${StorageRefreshTests.session.version} $name read $first -> $refreshed -> $second")
  }

  @Test def paimon(): Unit = {
    val plugin = catalog("pa", "org.apache.paimon.spark.SparkCatalog",
      "metastore" -> "rest", "data-token.enabled" -> "true", "token.provider" -> "bear")
    val table = plugin.loadTable(id).asInstanceOf[org.apache.paimon.spark.SparkTable].table
    val io = table.fileIO()
    val path = new org.apache.paimon.fs.Path(table.asInstanceOf[org.apache.paimon.table.FileStoreTable].location().toString + "/probe")
    crossExpiry("pa") { read(io.newInputStream(path)) }
  }

  @Test def iceberg(): Unit = {
    val plugin = catalog("ic", "org.apache.iceberg.spark.SparkCatalog",
      "type" -> "rest", "rest.auth.type" -> "oauth2",
      "header.X-Iceberg-Access-Delegation" -> "vended-credentials",
      "io-impl" -> "org.apache.iceberg.aws.s3.S3FileIO", "client.region" -> "us-east-1",
      "s3.endpoint" -> endpoint, "s3.path-style-access" -> "true")
    val table = plugin.loadTable(id).asInstanceOf[org.apache.iceberg.spark.source.SparkTable].table()
    assertTrue(expiry("calls", "delegated") > System.currentTimeMillis())
    val io = table.io()
    try {
      crossExpiry("ic") { read(io.newInputFile(table.location() + "/probe").newStream()) }
      val count = expiry("calls", "refresh_count")
      assertTrue(count >= 1 && count <= 10, s"unexpected refresh count $count")
      println(s"FRS-0077 Iceberg refresh requests $count")
    } finally io.close()
  }

  @Test def lance(): Unit = {
    val spark = StorageRefreshTests.session
    val plugin = catalog("la", "org.lance.spark.LanceNamespaceSparkCatalog",
      "impl" -> "rest", "uri" -> (base + "/lance"), "delimiter" -> "$", "parent" -> "la",
      "single_level_ns" -> "false", "header.Authorization" -> "Bearer root")
      .asInstanceOf[org.lance.spark.LanceNamespaceSparkCatalog]
    val listed = plugin.listTables(Array("db")).map(_.name())
    assertEquals(1, listed.length)
    assertEquals("la$db$orders", listed.head)
    val parts = Arrays.asList(listed.head.split("\\$"): _*)
    val ns = LanceNamespace.connect(plugin.getNamespaceImpl, plugin.getNamespaceProperties, null)
    def describe(vend: Boolean) = ns.describeTable(new DescribeTableRequest()
      .id(parts).vendCredentials(vend))
    def probe(result: org.lance.namespace.model.DescribeTableResponse): Unit = {
      val options = result.getStorageOptions
      val creds = AwsSessionCredentials.create(options.get("aws_access_key_id"),
        options.get("aws_secret_access_key"), options.get("aws_session_token"))
      val client = S3Client.builder().region(Region.US_EAST_1).endpointOverride(URI.create(endpoint))
        .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(creds)).build()
      val location = URI.create(result.getLocation)
      try read(client.getObject(GetObjectRequest.builder().bucket(location.getHost)
        .key(location.getPath.stripPrefix("/") + "/probe").build()))
      finally client.close()
      assertEquals(options.get("expires_at_millis").toLong, expiry("reads", "la"))
    }
    val plain = describe(false).getStorageOptions
    assertTrue(plain == null || Seq("aws_access_key_id", "aws_secret_access_key",
      "aws_session_token", "expires_at_millis").forall(k => !plain.containsKey(k)))
    val initial = describe(true)
    probe(initial)
    val first = initial.getStorageOptions
    val until = first.get("expires_at_millis").toLong
    assertEquals(until, expiry("calls", "la"))
    assertTrue(until > System.currentTimeMillis())
    Thread.sleep(math.max(0L, until - System.currentTimeMillis() + 500L))
    val renewed = describe(true)
    probe(renewed)
    val second = renewed.getStorageOptions
    assertTrue(second.get("expires_at_millis").toLong > until)
    assertFalse(first.get("aws_session_token") == second.get("aws_session_token"))
    println(s"FRS-0077 ${spark.version} Lance explicit renewal $until -> ${expiry("calls", "la")}")
  }
}

object StorageRefreshTests {
  lazy val session: SparkSession = SparkSession.builder().master("local[1]")
    .appName("storage-refresh").config("spark.ui.enabled", "false")
    .config("spark.driver.host", "127.0.0.1").config("spark.driver.bindAddress", "127.0.0.1")
    .config("spark.sql.extensions", "org.apache.paimon.spark.extensions.PaimonSparkSessionExtensions")
    .config("spark.sql.warehouse.dir", java.nio.file.Files.createTempDirectory("refresh").toUri.toString)
    .getOrCreate()
}
