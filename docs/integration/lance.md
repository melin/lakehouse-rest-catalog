# 原生 Lance Namespace 接入

[接入指南](README.md) · [文档首页](../README.md)

用 Lance Spark 连接器声明位置、创建真实数据集，再对照目录描述与版本。该链路独立于 Paimon 表内的 Lance 文件。

## 配置

先创建 LANCE 类型的 lance_catalog，按[Spark 版本表](spark.md)选择 bundle 0.8.0。驱动和执行器需支持其原生库。以下放在 properties 文件中，保留分隔符字面量。

~~~properties
spark.sql.extensions=org.lance.spark.extensions.LanceSparkSessionExtensions
spark.sql.catalog.lance_catalog=org.lance.spark.LanceNamespaceSparkCatalog
spark.sql.catalog.lance_catalog.impl=rest
spark.sql.catalog.lance_catalog.uri=http://127.0.0.1:8080/lance
spark.sql.catalog.lance_catalog.delimiter=$
spark.sql.catalog.lance_catalog.parent=lance_catalog
spark.sql.catalog.lance_catalog.single_level_ns=false
spark.sql.catalog.lance_catalog.header.Authorization=Bearer <TOKEN>
~~~

## 建表与核对

~~~sql
CREATE NAMESPACE lance_catalog.shop;
CREATE TABLE lance_catalog.shop.labels (id BIGINT, name STRING);
INSERT INTO lance_catalog.shop.labels VALUES (1,'a'), (2,'b');
SELECT id, name FROM lance_catalog.shop.labels ORDER BY id;
~~~

预期两行。表 ID 为 lance_catalog$shop$labels。除了核对返回行，检查描述中的 location、schema、version，并通过数据集重新打开验证。仅有 declare 记录不能证明数据文件已提交。

## 常见失败

- 找不到命名空间时检查 parent 和 single_level_ns。URI 只写到 /lance，连接器会追加 /v1。
- 只有路径模式时检查 impl。请求头由 header.Authorization 提供，普通 describe 不返回密钥。
- 批量创建表版本仍返回 406。Spark DROP TABLE 在已测组合中注销目录记录并保留原生数据集。不要据此推断所有删除接口都支持物理清理。存储票据到期需按[刷新验收](../frs/p0-credential-refresh.md)显式重取。

运行 `PORT=35452 bash scripts/e2e-lance-spark.sh` 复验，详见[Lance 专题](../spark-lance-rest-e2e.md)。

## 核对依据

规范 · [lance](../../openspec/specs/lance/spec.md)

实现与测试 · [LanceNamespaceController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceNamespaceController.java)、[LanceVersionController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceVersionController.java)、[LanceCatalogLiveTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LanceCatalogLiveTests.scala)

[文档索引](README.md) · 下一篇 [文件仓库与对象存储](object-storage.md)
