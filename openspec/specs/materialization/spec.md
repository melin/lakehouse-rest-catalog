# 托管表物化 Specification

## Purpose

托管表物化的适用范围包括托管表物化。仅讨论 Paimon 托管表的仓库文件、快照指针和异常记录，注册已有外表时应保持原始文件不变。

## Requirements

### Requirement: 托管表物化

系统 SHALL 将托管表的结构和快照物化到仓库并记录写出故障。

#### Scenario: 创建托管表、登记外表或缺失 FileIO 实现

- **WHEN** 创建托管表、登记外表或缺失 FileIO 实现
- **THEN** 托管表写出初始结构与提交的快照，外表文件保持原样，记录物化异常。

#### Scenario: 由真实引擎重开仓库读取数据文件

- **WHEN** 由真实引擎重开仓库读取数据文件
- **THEN** 可从已物化的元数据定位并读取写入的行。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0047)
- [TableMetadataMaterializationTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TableMetadataMaterializationTests.java)
- [TableMetadataService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableMetadataService.java)
