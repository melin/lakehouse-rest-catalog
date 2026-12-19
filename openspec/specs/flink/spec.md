# Flink目录接入 Specification

## Purpose

Flink目录接入的适用范围包括Flink 连接 Paimon、Flink 连接 Iceberg。使用 Flink 1.20 和 2.3 分别连接运行中的服务，核对主键更新、跨批次读取以及服务端保存的表元数据。

## Requirements

### Requirement: Flink 连接 Paimon

系统 SHALL 通过 Paimon REST metastore 保留 Flink 主键表语义。

#### Scenario: Flink 1.20 和 2.3 使用 REST metastore 写入相同主键

- **WHEN** Flink 1.20 和 2.3 使用 REST metastore 写入相同主键
- **THEN** 查询返回更新后的行，服务端保存主键信息。

### Requirement: Flink 连接 Iceberg

系统 SHALL 通过 Iceberg REST 目录向 Flink 提供跨批次可见的表。

#### Scenario: Flink 1.20 和 2.3 使用 Iceberg REST 目录连续写入

- **WHEN** Flink 1.20 和 2.3 使用 Iceberg REST 目录连续写入
- **THEN** 可见第二批数据并在服务端查询对应元数据。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0088)
- [PaimonFlinkSqlTests.java](../../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/PaimonFlinkSqlTests.java)
- [LakehouseRestFlinkCatalogs.java](../../../lakehouse-rest-flink/shared/src/main/java/io/github/melin/lakehouse/rest/flink/LakehouseRestFlinkCatalogs.java)
- [IcebergFlinkSqlTests.java](../../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/IcebergFlinkSqlTests.java)
