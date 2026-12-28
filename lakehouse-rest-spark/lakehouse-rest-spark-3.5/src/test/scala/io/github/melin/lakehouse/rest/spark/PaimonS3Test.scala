// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.spark

import io.github.melin.lakehouse.rest.spark.LiveSparkSession.catalog
import org.apache.spark.sql.SparkSession

@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "LAKEHOUSE_S3_TEST_TOKEN", matches = ".+")
class PaimonS3Test {

  private def token: String = sys.env("LAKEHOUSE_S3_TEST_TOKEN")

  @org.junit.jupiter.api.Test
  def test(): Unit = {
    val warehouse = java.nio.file.Files.createTempDirectory("paimon-rest-warehouse")
    val spark = SparkSession.builder()
      .master("local[1]")
      .appName("lakehouse-rest-spark")
      .config("spark.ui.enabled", "false")
      .config("spark.driver.host", "127.0.0.1")
      .config("spark.driver.bindAddress", "127.0.0.1")
      .config("spark.sql.shuffle.partitions", "1")
      .config("spark.sql.shuffle.partitions", "1")
      .config("spark.sql.warehouse.dir", warehouse.toString)
      .config("spark.sql.extensions", LiveSparkSession.extensions)
      // Paimon 自己的扩展：建表/读写等 Paimon SQL 由它落地
      .config("spark.sql.catalog." + catalog, "org.apache.paimon.spark.SparkCatalog")
      .config("spark.sql.catalog." + catalog + ".metastore", "rest")
      .config("spark.sql.catalog." + catalog + ".uri", "http://127.0.0.1:8080")
      // warehouse 传的是 catalog 的 prefix：服务端 GET /v1/config 会用仓库名换回 prefix，
      // 客户端后续路径都以它开头。这里两侧同名
      .config("spark.sql.catalog." + catalog + ".warehouse", catalog)
      .config("spark.sql.catalog." + catalog + ".data-token.enabled", "true")
      .config("spark.sql.catalog." + catalog + ".token.provider", "bear")
      .config("spark.sql.catalog." + catalog + ".token", token)

      .config("spark.lakehouse.rest.lineage.enabled", "true")
      .config("spark.lakehouse.rest.policy.enforced", "true")

      .config("spark.lakehouse.rest.management.url", "http://127.0.0.1:8080/api/management/v1")
      .config("spark.lakehouse.rest.token", token)
      .getOrCreate()

    try {
      spark.catalog.setCurrentCatalog(catalog)
      //spark.sql("SELECT current_catalog()").show()
      //spark.sql("CREATE DATABASE IF NOT EXISTS demo")
      // spark.sql("SHOW TABLES IN demo").show()

      // spark.sql("show PRINCIPAL ROLES").show(false)

      // spark.sql("DROP TABLE if exists demo.paimon_sample2")
      val paimonCreateTableDdl =
        """
          |create table if not exists demo.paimon_sample2 (
          |    k int,
          |    v string,
          |    pt string
          |) USING paimon
          |PARTITIONED BY (pt)
          |tblproperties (
          |    'primary-key' = 'k, pt'
          |)
          |""".stripMargin
      // query paimon table
      // spark.sql(paimonCreateTableDdl)


      val paimonCreateTableDdl3 =
        """
          |create table if not exists demo.paimon_sample4 (
          |    k int,
          |    v string,
          |    pt string
          |) USING paimon
          |PARTITIONED BY (pt)
          |tblproperties (
          |    'primary-key' = 'k, pt'
          |)
          |""".stripMargin
      //spark.sql(paimonCreateTableDdl3)

      // spark.sql("show create table demo.paimon_sample2").show(false)

      val insertSql = "insert into table demo.paimon_sample2 values(1, 'xx', '20240813')"
      //spark.sql(insertSql)

      val insertSql1 = "insert into table demo.paimon_sample2 values(1, 'yy', '20240813')"
      //spark.sql(insertSql1)

      val insertSql2 = "insert into table demo.paimon_sample4 select * from demo.paimon_sample2"
      //spark.sql(insertSql2)

      spark.sql("explain select * from demo.paimon_sample2").show(false)
      spark.sql("select * from demo.paimon_sample2").show(false)
    } finally {
      spark.stop()
    }
  }
}
