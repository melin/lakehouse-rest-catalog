# Paimon REST 与主键更新

[接入指南](README.md) · [文档首页](../README.md)

用同一个主键重复写入，检查第二次提交能否覆盖旧值，并在新会话中重读。

## 配置

先登记 PAIMON 类型的 paimon_catalog。按[Spark 版本表](spark.md)安装连接器。以下是本机隔离环境的原生读写配置。受管会话还需合并治理扩展。仅在对应存储配置使用下发时依赖 data-token。

~~~properties
spark.sql.extensions=org.apache.paimon.spark.extensions.PaimonSparkSessionExtensions
spark.sql.catalog.paimon_catalog=org.apache.paimon.spark.SparkCatalog
spark.sql.catalog.paimon_catalog.metastore=rest
spark.sql.catalog.paimon_catalog.uri=http://127.0.0.1:8080
spark.sql.catalog.paimon_catalog.warehouse=paimon_catalog
spark.sql.catalog.paimon_catalog.token.provider=bear
spark.sql.catalog.paimon_catalog.token=<TOKEN>
spark.sql.catalog.paimon_catalog.data-token.enabled=true
~~~

## 执行与核对

~~~sql
CREATE DATABASE paimon_catalog.shop;
CREATE TABLE paimon_catalog.shop.orders (id INT, amount INT, dt STRING)
USING paimon PARTITIONED BY (dt)
TBLPROPERTIES ('primary-key'='id,dt', 'bucket'='1');
INSERT INTO paimon_catalog.shop.orders VALUES (1,10,'2025-01-01');
INSERT INTO paimon_catalog.shop.orders VALUES (1,20,'2025-01-01'), (2,30,'2025-01-02');
SELECT * FROM paimon_catalog.shop.orders ORDER BY id;
~~~

重启 Spark 会话并再次执行 SELECT。预期 id=1 只有一条金额 20，id=2 金额 30。REST 可读取 /v1/paimon_catalog/databases/shop/tables/orders 检查联合主键与分区。

如果 REST 能查表但新进程读不到 schema，检查服务端和引擎能否访问相同仓库根目录。长作业需区分[主体续期](authentication.md)与[对象存储取票](object-storage.md)。进一步参考[Paimon 接入专题](../spark-paimon-rest-e2e.md)。

## 核对依据

规范 · [paimon](../../openspec/specs/paimon/spec.md)、[spark-connector](../../openspec/specs/spark-connector/spec.md)

实现与测试 · [WarehouseLiveTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/WarehouseLiveTests.scala)、[PaimonPreviewTable.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewTable.java)

[文档索引](README.md) · 下一篇 [Iceberg REST 与快照](iceberg.md)
