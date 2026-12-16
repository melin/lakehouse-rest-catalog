# 敏感数据识别 Specification

## Purpose

描述识别结论、人工决策和标签生命周期。确认、驳回和表生命周期操作可能改变后续扫描结果，场景按同一表身份核对标签与识别记录。

## Requirements

### Requirement: 人工复核

系统 SHALL 将确认的识别结果转为人工标签，并抑制已拒绝的结论。

#### Scenario: 重复确认同一发现

- **WHEN** 重复确认同一发现
- **THEN** 标签不重复创建。

#### Scenario: 拒绝发现后在抑制有效时再次扫描

- **WHEN** 拒绝发现后在抑制有效时再次扫描
- **THEN** 同一列的同类结论不会重新出现。

### Requirement: 表生命周期

系统 SHALL 使标签和发现跟随表生命周期。

#### Scenario: 表重命名后查询标签

- **WHEN** 表重命名后查询标签
- **THEN** 标签关联到新表名。

#### Scenario: 删除带标签和识别发现的表

- **WHEN** 删除带标签和识别发现的表
- **THEN** 移除对应标签及发现。

### Requirement: 多格式元数据扫描和标签迁移

系统 SHALL 在原生 Lance 表没有本地 schema 时从最新 manifest 读取顶层列，并在跨库改名时迁移列标签。

#### Scenario: 进程内元数据扫描读取不到 Lance manifest 或 manifest 损坏

- **WHEN** 进程内元数据扫描读取不到 Lance manifest 或 manifest 损坏
- **THEN** 该表计入 tablesFailed，其他表可继续扫描。

## 依据

- [技术文档](../../../docs/sensitive-data-design.md)
- 实现 · [SensitivityScanService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanService.java)、[SensitivityDecisionService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityDecisionService.java)、[SensitivityLifecycleListener](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityLifecycleListener.java)
- 回归 · [SensitivityApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityApiTests.java)、[SensitivityLifecycleTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityLifecycleTests.java)、[SensitivityScheduleApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityScheduleApiTests.java)
- 多格式回归 · [MultiFormatGovernanceTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)
