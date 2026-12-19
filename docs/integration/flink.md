# Flink SQL 接入

[接入指南](README.md) · [文档首页](../README.md)

在 Flink SQL Client 中分别创建两个 Catalog，验证 Paimon 与 Iceberg 连接器发现和表读取。

## 连接器

[1.20.1](../../lakehouse-rest-flink/lakehouse-rest-flink-1.20/pom.xml) 选用 paimon-flink-1.20 与 iceberg-flink-runtime-1.20。[2.3.0](../../lakehouse-rest-flink/lakehouse-rest-flink-2.3/pom.xml) 实测使用 Paimon 2.1.0 的 paimon-flink-2.2 与 Iceberg 1.12.0 的 iceberg-flink-runtime-2.3。按版本放入 Flink lib，避免混装工厂。使用 Paimon oauth2 时 provider 也放在 lib，仅用作业参数 -j 可能无法发现。

## 批模式验证

先按[管理接入](rest-api.md)建立目录。以下使用本机地址，远程集群要替换成 JobManager 与 TaskManager 可访问的地址。用短期测试令牌替换占位符。

~~~sql
SET 'execution.runtime-mode' = 'batch';
CREATE CATALOG pm WITH (
  'type'='paimon', 'metastore'='rest',
  'uri'='http://127.0.0.1:8080', 'warehouse'='paimon_catalog',
  'token.provider'='bear', 'token'='<TOKEN>', 'data-token.enabled'='true'
);
CREATE CATALOG ice WITH (
  'type'='iceberg', 'catalog-type'='rest',
  'uri'='http://127.0.0.1:8080', 'warehouse'='iceberg_catalog',
  'rest.auth.type'='oauth2', 'token'='<TOKEN>',
  'scope'='PRINCIPAL_ROLE:ALL', 'cache-enabled'='false'
);
CREATE DATABASE pm.flink_demo;
CREATE DATABASE ice.flink_demo;
CREATE TABLE pm.flink_demo.orders (id INT, amount INT, PRIMARY KEY (id) NOT ENFORCED) WITH ('bucket'='1');
CREATE TABLE ice.flink_demo.orders (id INT, amount INT);
INSERT INTO pm.flink_demo.orders VALUES (1, 20), (2, 30);
INSERT INTO ice.flink_demo.orders VALUES (1, 20), (2, 30);
SELECT COUNT(*), SUM(amount) FROM pm.flink_demo.orders;
SELECT COUNT(*), SUM(amount) FROM ice.flink_demo.orders;
~~~

等待两次写入作业结束后再查询，各表应返回 2 和 50。遇到工厂找不到先检查 lib 与进程是否重启。遇到 NoSuchMethodError 先检查运行时和连接器分支。复验运行 `PORT=35429 bash scripts/e2e-flink-sql.sh`。详见[Flink 专题](../flink-rest-catalog.md)。

## 核对依据

规范 · [flink](../../openspec/specs/flink/spec.md)、[engine-auth](../../openspec/specs/engine-auth/spec.md)

实现与测试 · [LakehouseRestFlinkCatalogs.java](../../lakehouse-rest-flink/shared/src/main/java/io/github/melin/lakehouse/rest/flink/LakehouseRestFlinkCatalogs.java)、[PaimonFlinkSqlTests.java](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/PaimonFlinkSqlTests.java)、[IcebergFlinkSqlTests.java](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/IcebergFlinkSqlTests.java)

[文档索引](README.md) · 下一篇 [Paimon REST 与主键更新](paimon.md)
