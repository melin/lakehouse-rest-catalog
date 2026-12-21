# 数据预览 Specification

## Purpose

数据预览的适用范围包括预览读取器、分区过滤与采样、游标和读取上限、预览策略执行。适用于启用预览且调用者有相应权限的表。按读取器能力区分 Paimon、Iceberg 和原生 Lance，分别核对分区、续页和策略执行。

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

### Requirement: 列投影和历史快照

Paimon 和 Iceberg 预览 SHALL 按指定快照与请求列顺序读取。策略与过滤的依赖列不得额外输出，不得回退到最新快照。

#### Scenario: 宽表和历史字段投影

- **WHEN** 在表结构变化后分别预览当前表与指定历史快照
- **THEN** 当前表仅读取请求列和必要依赖列，历史请求使用当时的字段名，快照不存在时返回 404。

#### Scenario: 历史翻页重新校验

- **WHEN** 首次读取后又有新写入，或用户更换表、快照、列及权限
- **THEN** 显式历史分页仍读原快照，条件不符或字段已隐藏时拒绝续读。

### Requirement: 统计裁剪和超时降级

预览 SHALL 在保留分区选择和逐行复核的前提下保守裁剪文件。读取达到时间预算时，仅在有可靠消费位置时返回截断提示与续读游标。

#### Scenario: 统计缺失与整数边界

- **WHEN** Iceberg Parquet 文件统计证明整型范围不相交，或缺少上下界
- **THEN** 可证明无交集的文件不打开，缺统计时逐行判断，包含边界的结果一致。

#### Scenario: 原生裁剪与超时续读

- **WHEN** Paimon 主键整数过滤排除全部数据，或在分片中途达到时间预算
- **THEN** 原生扫描可排除无交集文件。截断标记随读取结果返回，下一次从已经消费的行之后继续。

### Requirement: 原生 Lance 版本预览

系统 SHALL 在控制台按表 SELECT 权限打开允许目录内的本地 Lance 数据集，以 snapshotId 表示正整数版本号，读取指定版本或当次最新版本。

#### Scenario: 最新与历史版本分页

- **WHEN** 在读取第一页后追加数据，再分别用默认游标和显式版本游标续页
- **THEN** 默认请求因版本变化返回 409，显式版本继续读取原版本，保留列序和空值。过滤依赖列不额外返回，缺失版本返回 404。

#### Scenario: 授权与历史结构保护

- **WHEN** 无 SELECT 的主体访问，或受保护用户请求隐藏列、按脱敏列过滤、读取结构已变的历史版本
- **THEN** 未授权返回 403，拒绝违规列请求和无法安全映射的历史版本。合法查询先执行行过滤再脱敏，同名不同表 ID 不得复用游标。策略绑定与当前字段身份不匹配，或显式历史版本结构与当前受保护结构不兼容时，返回 409。

#### Scenario: 存储与读取预算

- **WHEN** 请求空表、超范围位置、远端路径、损坏清单，或读取触及文件数、字节和时间上限
- **THEN** 空表返回零行，无效目标拒读。到达文件或时间上限报告消费位置，单分片超过字节预算时拒读。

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
- [P2 第一批复验记录](../../../docs/frs/p2-preview-monitoring.md)
- [原生 Lance 预览与采样测试](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/LancePreviewTests.java)
