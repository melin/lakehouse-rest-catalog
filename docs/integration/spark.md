# Spark 会话与多目录接入

[接入指南](README.md) · [文档首页](../README.md)

按 Spark 与 Scala 二进制版本选择连接器，在第一次创建 SparkSession 时同时加载需要的扩展。

## 依赖选择

| Spark | Paimon 2.1.0 | Iceberg 1.11.0 | Lance 0.8.0 |
| --- | --- | --- | --- |
| 3.5.9 | paimon-spark-3.5_2.12 | iceberg-spark-runtime-3.5_2.12 | lance-spark-bundle-3.5_2.12 |
| 4.1.2 | paimon-spark-4.1_2.13 | iceberg-spark-runtime-4.1_2.13 | lance-spark-bundle-4.1_2.13 |

治理场景另装同一 Spark 版本的 lakehouse-rest-spark 模块、公共模块及其运行时依赖。按 [3.5 POM](../../lakehouse-rest-spark/lakehouse-rest-spark-3.5/pom.xml) 或 [4.1 POM](../../lakehouse-rest-spark/lakehouse-rest-spark-4.1/pom.xml) 配齐类路径。驱动和执行端都要能读到对应依赖。

## 组合配置

下面以受管 Paimon 与 Iceberg 会话为例。合并两篇格式指南的 spark.sql.catalog 配置，整个文件中只保留一次 spark.sql.extensions。启动前由受控部署流程填入短期令牌和可达的地址。

~~~properties
spark.sql.extensions=io.github.melin.lakehouse.rest.spark.ManagementSparkExtensions,org.apache.paimon.spark.extensions.PaimonSparkSessionExtensions,org.apache.iceberg.spark.extensions.IcebergSparkSessionExtensions
spark.lakehouse.rest.management.url=http://127.0.0.1:8080/api/management/v1
spark.lakehouse.rest.token=<TOKEN>
spark.lakehouse.rest.policy.enforced=true
spark.lakehouse.rest.policy.fail-open=false
spark.lakehouse.rest.lineage.enabled=true
~~~

接入 Lance 时追加 org.lance.spark.extensions.LanceSparkSessionExtensions 及 [Lance 配置](lance.md)。有行列策略的表需由管理员控制会话启动参数，并限制独立存储访问。不要把原生连接器的基础读写示例当作策略已生效的证明。

## 启动方式

已在服务端启用血缘时，配置中的 lineage.enabled 才能形成完整上报链路。将合并后的属性保存到受限文件。以下示例要求 SPARK_HOME 指向匹配的 Spark 发行包，CATALOG_JARS 为逗号分隔的本地 JAR 路径，SPARK_CONF_FILE 指向上面的属性文件。使用本机 FILE 仓库时选用本地模式。

~~~bash
"$SPARK_HOME/bin/spark-sql" --master 'local[2]' \
  --jars "${CATALOG_JARS:?}" --properties-file "${SPARK_CONF_FILE:?}"
~~~

## 验证读写和跨格式关系

完成[Paimon](paimon.md)与[Iceberg](iceberg.md)的示例表创建后，在同一会话读取两张表。使用独立目标表避免重复写入。

~~~sql
CREATE TABLE iceberg_catalog.shop.copied (id INT, amount INT) USING iceberg;
INSERT INTO iceberg_catalog.shop.copied
SELECT id, amount FROM paimon_catalog.shop.orders;
SELECT * FROM iceberg_catalog.shop.copied ORDER BY id;
~~~

预期两行金额为 20、30。再检查血缘运行中 source、target 与金额列映射。若改扩展后行为没变，重启整个会话。自动化复验需先按[实表报告](../frs/p1-warehouse-acceptance.md)准备本地依赖缓存。

~~~bash
export SPARK_LOCAL_IP=127.0.0.1
PORT=35443 bash scripts/e2e-warehouse.sh
PORT=35436 bash scripts/e2e-lineage.sh
~~~

## 核对依据

规范 · [spark-connector](../../openspec/specs/spark-connector/spec.md)、[spark-sql](../../openspec/specs/spark-sql/spec.md)、[data-policy](../../openspec/specs/data-policy/spec.md)

实现与测试 · [ManagementSparkExtensions.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)、[LiveSparkSession.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LiveSparkSession.scala)、[WarehouseLiveTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/WarehouseLiveTests.scala)

[文档索引](README.md) · 下一篇 [Flink SQL 接入](flink.md)
