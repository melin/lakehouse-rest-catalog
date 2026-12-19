# Spark目录接入 Specification

## Purpose

Spark目录接入的适用范围包括Paimon 实表读写、Iceberg 实表读写、Lance 实表读写。

## Requirements

### Requirement: Paimon 实表读写

系统 SHALL 支持 Spark 通过 REST 目录创建和读写 Paimon 表。

#### Scenario: Spark 3.5 与 4.1 通过 REST 创建并写入 Paimon 表

- **WHEN** Spark 3.5 与 4.1 通过 REST 创建并写入 Paimon 表
- **THEN** 可回读分区表数据并核对主键元数据。

#### Scenario: 独立服务建库并在新会话重读仓库

- **WHEN** 独立服务建库并在新会话重读仓库
- **THEN** 新会话读到先前写入的行。

### Requirement: Iceberg 实表读写

系统 SHALL 支持 Spark 通过 Iceberg REST 目录提交并读取快照。

#### Scenario: Spark 3.5 与 4.1 在 REST 命名空间建表并插入数据

- **WHEN** Spark 3.5 与 4.1 在 REST 命名空间建表并插入数据
- **THEN** 能读取写入结果并检查快照和分区变换。

### Requirement: Lance 实表读写

系统 SHALL 由 Lance 客户端执行数据写入与维护。

#### Scenario: Spark 3.5 与 4.1 连接运行中的 Lance 目录

- **WHEN** Spark 3.5 与 4.1 连接运行中的 Lance 目录
- **THEN** 能建表读写并执行维护语句，缺失命名空间时报错。

#### Scenario: 对 Lance 执行未支持操作并重读已有数据

- **WHEN** 对 Lance 执行未支持操作并重读已有数据
- **THEN** 不支持的操作明确失败且不修改数据。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0085)
- [PaimonTableDdlTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PaimonTableDdlTests.scala)
- [TableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)
- [IcebergTableDdlTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/IcebergTableDdlTests.scala)
- [IcebergTableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)
- [LanceCatalogLiveTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LanceCatalogLiveTests.scala)
- [LanceTableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
