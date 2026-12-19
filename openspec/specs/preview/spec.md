# 数据预览 Specification

## Purpose

数据预览的适用范围包括预览读取器、分区过滤与采样、游标和读取上限、预览策略执行。适用于启用预览且调用者有相应权限的表。按读取器能力区分 Paimon 和 Iceberg，分别核对分区、续页和策略执行。

## Requirements

### Requirement: 预览读取器

系统 SHALL 按表格式读取预览数据并处理空表。

#### Scenario: 预览本地 Paimon Parquet 表和无快照 Iceberg 表

- **WHEN** 预览本地 Paimon Parquet 表和无快照 Iceberg 表
- **THEN** 保持投影顺序，返回列类型，空表读取正常结束。

#### Scenario: 两种格式对照类型转换与不支持格式提示

- **WHEN** 两种格式对照类型转换与不支持格式提示
- **THEN** 返回值符合列类型，未支持的读取方式明确提示。

### Requirement: 分区过滤与采样

系统 SHALL 在采样限额内应用分区选择和过滤条件。过滤完成后再移除仅用于判定的列。

#### Scenario: 自动选择分区或同时指定过滤条件和显式分区

- **WHEN** 自动选择分区或同时指定过滤条件和显式分区
- **THEN** 优先考虑分区过滤条件，回显显式选择，拒绝缺少值的显式模式。

#### Scenario: 对照采样限额及普通列过滤后的记录

- **WHEN** 对照采样限额及普通列过滤后的记录
- **THEN** 采样不超过限额且返回行符合过滤条件。

### Requirement: 游标和读取上限

系统 SHALL 校验续页上下文并标明扫描预算导致的截断。最后一个文件内还有未读行时仍须支持续页。

#### Scenario: 提交空游标、有效游标或被改动的游标

- **WHEN** 提交空游标、有效游标或被改动的游标
- **THEN** 空值从首页开始，保留续读上下文并拒绝校验失败的游标。

#### Scenario: 连续读取多页至扫描预算耗尽，核对截断提示及重复行

- **WHEN** 连续读取多页至扫描预算耗尽，核对截断提示及重复行
- **THEN** 续页保持读取上下文并明确报告截断。

### Requirement: 预览策略执行

系统 SHALL 在预览结果返回前执行行过滤和列级限制。

#### Scenario: 受限用户预览含隐藏列和掩码列的表

- **WHEN** 受限用户预览含隐藏列和掩码列的表
- **THEN** 先过滤再脱敏，隐藏列和策略辅助列不输出，拒绝按掩码列过滤。

## 依据

- [第五批扫描、预览与控制台验收](../../../docs/frs/p1-scan-console-acceptance.md#frs-0099)
- [PaimonPreviewReadTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewReadTests.java)
- [IcebergPreviewTableTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableTests.java)
- [PaimonPreviewTable.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewTable.java)
- [IcebergPreviewTable.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTable.java)
- [PartitionPlannerTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PartitionPlannerTests.java)
- [PartitionPlanner.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PartitionPlanner.java)
- [PreviewCursorCodecTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PreviewCursorCodecTests.java)
- [PreviewCursorCodec.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PreviewCursorCodec.java)
- [PolicyPreviewTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PolicyPreviewTests.java)
- [TablePreviewService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java)
