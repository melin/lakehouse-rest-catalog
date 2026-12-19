# Iceberg REST 与快照

[接入指南](README.md) · [文档首页](../README.md)

先显式登记 ICEBERG 类型目录，再用两次提交验证按天分区和历史快照的可读性。

## 配置

按[Spark 版本表](spark.md)安装 runtime。以下为原生连接配置，目录前缀使用 iceberg_catalog。共享服务上的 URI 到服务根路径即可。

~~~properties
spark.sql.extensions=org.apache.iceberg.spark.extensions.IcebergSparkSessionExtensions
spark.sql.catalog.iceberg_catalog=org.apache.iceberg.spark.SparkCatalog
spark.sql.catalog.iceberg_catalog.type=rest
spark.sql.catalog.iceberg_catalog.uri=http://127.0.0.1:8080
spark.sql.catalog.iceberg_catalog.warehouse=iceberg_catalog
spark.sql.catalog.iceberg_catalog.rest.auth.type=oauth2
spark.sql.catalog.iceberg_catalog.token=<TOKEN>
spark.sql.catalog.iceberg_catalog.scope=PRINCIPAL_ROLE:ALL
spark.sql.catalog.iceberg_catalog.cache-enabled=false
~~~

## 两次提交

~~~sql
CREATE NAMESPACE iceberg_catalog.shop;
CREATE TABLE iceberg_catalog.shop.daily (id INT, amount INT, ts TIMESTAMP)
USING iceberg PARTITIONED BY (days(ts));
INSERT INTO iceberg_catalog.shop.daily VALUES (1,20,TIMESTAMP '2025-01-01 12:00:00');
INSERT INTO iceberg_catalog.shop.daily VALUES (2,30,TIMESTAMP '2025-01-02 12:00:00');
SELECT COUNT(*), SUM(amount) FROM iceberg_catalog.shop.daily;
~~~

最新结果为 2、50。通过 /v1/iceberg_catalog/namespaces/shop/tables/daily 读取元数据，按提交顺序确认两个快照。在控制台输入第一版快照 ID，显式选择全部分区后核对仅第一行，再切回最新验证两行。长整型 ID 应原样保存，禁止经过 JavaScript Number 舍入。已清理的快照应返回 404。

若服务报告目录为 PAIMON，检查是否曾在登记前握手。不要覆盖原目录，选择新前缀重新登记。带 .files 的四段名存在解析限制，文件核对可采用[实表报告](../frs/p1-warehouse-acceptance.md)中的原生扫描方式。

## 核对依据

规范 · [iceberg](../../openspec/specs/iceberg/spec.md)、[preview](../../openspec/specs/preview/spec.md)

实现与测试 · [IcebergPreviewTable.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTable.java)、[IcebergPreviewTableTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableTests.java)、[WarehouseLiveTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/WarehouseLiveTests.scala)

[文档索引](README.md) · 下一篇 [原生 Lance Namespace 接入](lance.md)
