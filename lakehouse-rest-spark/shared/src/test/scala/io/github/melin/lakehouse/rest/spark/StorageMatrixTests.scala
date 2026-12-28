// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import io.github.melin.lakehouse.rest.spark.support.SharedTestSession
import org.apache.hadoop.fs.FileSystem
import org.apache.hadoop.util.ReflectionUtils
import org.apache.iceberg.hadoop.HadoopFileIO
import org.apache.paimon.catalog.CatalogContext
import org.apache.paimon.fs.{FileIO, Path}
import org.apache.paimon.options.Options
import org.apache.spark.sql.connector.catalog.CatalogPlugin
import org.junit.jupiter.api.Assertions._
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty

/** 只装载实现和配置，不初始化远端文件系统，不请求云端。 */
@EnabledIfSystemProperty(named = "storage.matrix", matches = "true")
class StorageMatrixTests {
  private def check(scheme: String, impl: String, keys: Map[String, String]): Unit = {
    val spark = SharedTestSession.session
    assertEquals(System.getProperty("expected.spark.version"), spark.version)
    val conf = spark.sessionState.newHadoopConfWithOptions(keys + (s"fs.$scheme.impl" -> impl))
    val options = new Options()
    keys.foreach { case (key, value) =>
      assertEquals(value, conf.get(key))
      options.setString(key, value)
    }
    val root = scheme + "://matrix-123456/warehouse"
    val context = CatalogContext.create(options, conf)
    // OBS 的自动发现会先向桶发 HEAD。仅验显式配置的 Hadoop 适配器，不触网。
    val paimon = if (scheme == "obs") {
      val io = new org.apache.paimon.fs.hadoop.HadoopFileIO(new Path(root))
      io.configure(context)
      keys.foreach { case (key, value) => assertEquals(value, io.hadoopConf().get(key)) }
      io
    } else FileIO.get(new Path(root), context)
    val iceberg = new HadoopFileIO(conf)
    val cls = FileSystem.getFileSystemClass(scheme, iceberg.getConf)
    assertEquals(impl, cls.getName)
    val fs = ReflectionUtils.newInstance(cls, iceberg.getConf)
    assertEquals(scheme, fs.getScheme)
    keys.foreach { case (key, value) => assertEquals(value, fs.getConf.get(key)) }
    val lance = Class.forName("org.lance.spark.LanceNamespaceSparkCatalog")
    assertTrue(lance.getDeclaredConstructor().newInstance().isInstanceOf[CatalogPlugin])
    println(s"FRS-0169 Spark ${spark.version} Hadoop ${org.apache.hadoop.util.VersionInfo.getVersion} " +
      s"$scheme Paimon=${paimon.getClass.getName} Iceberg=${cls.getName} Lance=${lance.getName}")
    assertTrue(paimon.getClass.getName.contains(if (scheme == "cosn") "COSNPluginFileIO" else "HadoopFileIO"))
    paimon.close()
    iceberg.close()
  }

  @Test def hdfs(): Unit = check("hdfs", "org.apache.hadoop.hdfs.DistributedFileSystem", Map.empty)

  @Test def cosn(): Unit = check("cosn", "org.apache.hadoop.fs.cosn.CosNFileSystem", Map(
    "fs.cosn.userinfo.secretId" -> "matrix-id", "fs.cosn.userinfo.secretKey" -> "matrix-secret",
    "fs.cosn.bucket.region" -> "ap-guangzhou", "fs.cosn.useHttps" -> "true"))

  @Test def obs(): Unit = check("obs", "org.apache.hadoop.fs.obs.OBSFileSystem", Map(
    "fs.obs.access.key" -> "matrix-id", "fs.obs.secret.key" -> "matrix-secret",
    "fs.obs.endpoint" -> "obs.example.invalid"))
}
