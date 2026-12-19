# 表详情 Specification

## Purpose

表详情的适用范围包括表详情与操作保护、表文件和数据访问。区分 Paimon、Iceberg 与 Lance 的详情入口，并明确受保护表的直接文件访问限制。

## Requirements

### Requirement: 表详情与操作保护

系统 SHALL 根据表类型展示可用信息并在危险操作前请求确认。

#### Scenario: 切换不同格式的表详情

- **WHEN** 切换不同格式的表详情
- **THEN** 按格式提供对应的详情视图和操作入口。

#### Scenario: 逐类检查结构、分区、快照、配置与危险操作二次确认

- **WHEN** 逐类检查结构、分区、快照、配置与危险操作二次确认
- **THEN** 仅展示适用操作，取消确认时不执行危险操作。

### Requirement: 表文件和数据访问

系统 SHALL 将表文件访问限制在表位置及保护策略允许的范围内。Paimon 和 Iceberg 支持按快照列出引用的数据文件名、字节数与物理记录数，不返回存储地址。

#### Scenario: 读取表文件或下载受保护表数据

- **WHEN** 读取表文件或下载受保护表数据
- **THEN** 文件浏览限制在表范围，受保护表禁止直接下载。

#### Scenario: 核对指定快照的文件及数据访问配置显示

- **WHEN** 核对指定快照的文件及数据访问配置显示
- **THEN** 文件列表对应指定快照，受保护数据不能直接下载。

## 依据

- [第五批扫描、预览与控制台验收](../../../docs/frs/p1-scan-console-acceptance.md#frs-0097)
- [verify-console.py](../../../scripts/verify-console.py)
- [TableView.vue](../../../lakehouse-rest-console/src/views/TableView.vue)
- [IcebergTableView.vue](../../../lakehouse-rest-console/src/views/IcebergTableView.vue)
- [LanceTableView.vue](../../../lakehouse-rest-console/src/views/LanceTableView.vue)
- [CatalogFileEndpointTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogFileEndpointTests.java)
- [DataPolicyApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)
- [CatalogFileService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)
