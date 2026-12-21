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

### Requirement: 探测与分类分级

系统 SHALL 仅对有采样、位于白名单、启用自动应用、分级允许且达到阈值的命中自动分类。纯元数据命中只进入待审。接收作业回调时按当前有效类型复核。

#### Scenario: 元数据与样本命中探测器且置信度达到阈值

- **WHEN** 元数据与样本命中探测器且置信度达到阈值
- **THEN** 按权重及校验结果评分，限制自动应用等级，纯元数据和禁用自动应用时不能自动确认。

#### Scenario: 复验注释命中与自定义类型白名单

- **WHEN** 复验注释命中与自定义类型白名单
- **THEN** 仅满足自动应用条件的命中直接生效。

### Requirement: 受限采样

系统 SHALL 限制敏感探测的样本范围及原值留存。

#### Scenario: 采样行中缺少目标列

- **WHEN** 采样行中缺少目标列
- **THEN** 按列组织样本，缺失列返回空值集合。

#### Scenario: 检查采样上限及报告、存储、日志中无原始样本

- **WHEN** 检查采样上限及报告、存储、日志中无原始样本
- **THEN** 采样量受限，输出中不保留原始敏感值。

### Requirement: 扫描计划和执行路由

系统 SHALL 按触发来源、执行策略和计划状态选择扫描路径。

#### Scenario: 手动、结构变更或到期计划触发扫描

- **WHEN** 手动、结构变更或到期计划触发扫描
- **THEN** 按执行策略选择本地或派发，停用计划不领取，元数据扫描限制 Spark 模式。

### Requirement: 扫描回调

系统 SHALL 将扫描回报与对应运行绑定并核对结果。同一扫描、库、表的相同结果重放返回 204 且只结算一次，冲突返回 409。

#### Scenario: 外部任务回报扫描进度和分项结果

- **WHEN** 外部任务回报扫描进度和分项结果
- **THEN** 校验扫描回调身份并累计结果，进程内扫描不签发回调令牌。

#### Scenario: 重放相同结果及冲突结果并核对计数

- **WHEN** 重放相同结果及冲突结果并核对计数
- **THEN** 重放不重复累计，不一致回报不能覆盖已确认结果。

### Requirement: 血缘传播与人工优先

系统 SHALL 按血缘边类型和人工决策控制分类传播。

#### Scenario: 沿直接、派生和聚合列边传播分类

- **WHEN** 沿直接、派生和聚合列边传播分类
- **THEN** 区分继承和建议，在深度上限停止，保留人工否决及删标抑制。

### Requirement: 分类结果消费

系统 SHALL 根据表身份和查看权限提供分类结果。

#### Scenario: 查询已分类列并解析关联标签规则

- **WHEN** 查询已分类列并解析关联标签规则
- **THEN** 分类跟随表身份，列标签可独立产生脱敏规则。

#### Scenario: 按不同主体筛选发现列表并核对可见的关联策略

- **WHEN** 按不同主体筛选发现列表并核对可见的关联策略
- **THEN** 仅显示调用者可见的分类和策略信息。

### Requirement: 原生 Lance 进程内采样

系统 SHALL 对本地原生 Lance 的 SAMPLED 扫描复用预览读取器，按指定列和行数读取当前固定版本，原值只供进程内探测。

#### Scenario: 按列限量读取

- **WHEN** 仅指定手机号列读取两行，并另行请求缺失列或损坏清单
- **THEN** 保留空值，不带出未请求的列，缺列或清单不可读时拒绝采样。

#### Scenario: 敏感识别证据保护

- **WHEN** 通过管理接口提交包含足量手机号的 IN_PROCESS 扫描
- **THEN** 扫描成功并产生发现，持久化样本至多五条且均经过打码。

### Requirement: 敏感列绑定与传播隔离

系统 SHALL 在标签写入时绑定当前列身份，展开标签掩码和沿血缘传播时校验身份。

#### Scenario: 同名标签保护

- **WHEN** 绑定列名不变但 ID 已改变
- **THEN** 旧标签标为待复核，不计入当前已分类列。旧标签不能被用于新列的掩码，命中脱敏绑定时拒绝解析，表级标签不参与。

#### Scenario: 传播校验

- **WHEN** 使用带类型的列标签和已有血缘边传播
- **THEN** 仅允许仍匹配源标签及两端字段身份的边传播。

### Requirement: Spark 远程敏感数据扫描

系统 SHALL 在 SPARK 扫描申请时持久化表清单、字段身份、检测规则和采样版本。仅 TABLE 范围的 SAMPLED 扫描可指定非空且不重复的顶层列。未指定列时使用申请时的列清单。

#### Scenario: 三格式指定列固定版本采样

- **WHEN** Paimon、Iceberg 或 Lance 表在申请后继续写入
- **THEN** 执行器按申请时的快照或版本投影并限量采样，仅回传打码样本。缺失版本或字段身份失效时不得改读最新数据。

#### Scenario: 限定回报范围并恢复未完成扫描

- **WHEN** 执行器重启、重复回报或越界回报
- **THEN** 同一运行保留分页顺序并跳过已有回执的表。拒绝范围外的表、列、版本和未打码样本，存在失败或缺少回报时不能结算成功。

## 依据

- [实表验收与升级要求](../../../docs/frs/spark-remote-scan.md)
- [双版本执行脚本](../../../scripts/e2e-spark-sensitivity.sh)


- [第五批扫描、预览与控制台验收](../../../docs/frs/p1-scan-console-acceptance.md#frs-0031)
- [技术文档](../../../docs/sensitive-data-design.md)
- 实现 · [SensitivityScanService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanService.java)、[SensitivityDecisionService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityDecisionService.java)、[SensitivityLifecycleListener](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityLifecycleListener.java)
- 回归 · [SensitivityApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityApiTests.java)、[SensitivityLifecycleTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityLifecycleTests.java)、[SensitivityScheduleApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityScheduleApiTests.java)
- 多格式回归 · [MultiFormatGovernanceTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)
- [SensitivityDetectionTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityDetectionTests.java)
- [SensitivityScorer.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/src/main/java/io/github/melin/lakehouse/rest/scan/SensitivityScorer.java)
- [SensitivitySamplingTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivitySamplingTests.java)
- [SensitivitySampler.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivitySampler.java)
- [SensitivityPushScanTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPushScanTests.java)
- [SensitivityScanDispatcher.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanDispatcher.java)
- [ScanCallbackAuthTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ScanCallbackAuthTests.java)
- [SensitivityPropagationTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPropagationTests.java)
- [SensitivityPropagationService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityPropagationService.java)
- [TagMaskBindingApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java)
- [ColumnTagService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ColumnTagService.java)
- [原生 Lance 预览与采样测试](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/LancePreviewTests.java)
