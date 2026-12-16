# 多格式目录 Specification

## Purpose

按目录格式路由请求，约束注册、重命名和物理数据的关系。覆盖 Paimon、Iceberg 的重命名和 Lance 的声明、注册与注销。各协议分别验收，避免将某一格式的操作推广到其他格式。

## Requirements

### Requirement: 协议与目录匹配

系统 SHALL 按 Catalog 的格式选择协议，并拒绝格式不匹配的请求。

#### Scenario: 对 Paimon 目录请求 Iceberg 表接口

- **WHEN** 对 Paimon 目录请求 Iceberg 表接口
- **THEN** 返回格式不匹配错误，目录中的表保持原状。

### Requirement: 重命名保留位置

系统 SHALL 在 Paimon 和 Iceberg 表重命名时保留原数据位置。

#### Scenario: 对已有表执行目录内重命名

- **WHEN** 对已有表执行目录内重命名
- **THEN** 通过新名称读取到原位置，旧名称不再指向这张表。

### Requirement: Lance 注册生命周期

系统 SHALL 区分声明、注册和注销操作。

#### Scenario: 调用注册接口时目标路径没有现存数据集

- **WHEN** 调用注册接口时目标路径没有现存数据集
- **THEN** 注册失败。

#### Scenario: 注销已注册的 Lance 数据集

- **WHEN** 注销已注册的 Lance 数据集
- **THEN** 移除注册并保留底层数据。

## 依据

- [技术文档](../../../docs/catalog-api-endpoints.md)
- 实现 · [ManagementCatalogService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ManagementCatalogService.java)、[TableService](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)、[IcebergTableService](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)、[LanceTableService](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- 回归 · [ManagementApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java)、[PaimonRestCatalogApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)、[IcebergRestCatalogApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)、[LanceRestCatalogApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java)
