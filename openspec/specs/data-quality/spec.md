# 数据质量 Specification

## Purpose

覆盖规则发布、批次统计、运行申请和结果回写。自动巡检依赖已配置的派发服务。当前自动巡检要求 Paimon 固定快照，批次验收覆盖完整性、有效性、批内唯一性和时效性，以及 FLAG、DROP、FAIL 和 QUARANTINE。

## Requirements

### Requirement: 规则发布与运行快照

系统 SHALL 基于当前版本发布新版本，申请运行时固定表 ID 和启用规则版本。

#### Scenario: 使用过期 baseVersion 更新规则

- **WHEN** 使用过期 baseVersion 更新规则
- **THEN** 返回冲突，已申请运行的快照保持原版本。

### Requirement: 批次判定

系统 SHALL 分别统计假值和未知值，按违规行去重并仅剔除命中 DROP 的行。

#### Scenario: 一行同时命中 FLAG 与 DROP

- **WHEN** 一行同时命中 FLAG 与 DROP
- **THEN** 两条规则分别计数，批次违规行和丢弃行各计一次。

#### Scenario: 输入为空

- **WHEN** 输入为空
- **THEN** 规则状态为 NO_DATA，通过率为空。

### Requirement: 运行回写

系统 SHALL 核验单次运行令牌和快照中的规则版本。

#### Scenario: 相同最终结果按不同规则顺序再次提交

- **WHEN** 相同最终结果按不同规则顺序再次提交
- **THEN** 规范化后幂等接受。

#### Scenario: 成功结果缺少任一快照规则

- **WHEN** 成功结果缺少任一快照规则
- **THEN** 拒绝该结果。

#### Scenario: 已确定提交状态的运行收到不同结果

- **WHEN** 已确定提交状态的运行收到不同结果
- **THEN** 返回冲突，原结果保留。

### Requirement: 自动巡检

系统 SHALL 在申请阶段校验 Paimon 目录和固定快照引用。

#### Scenario: 已配置派发且具备权限的管理员以 profile=true 指定非 Paimon 目录或非法快照

- **WHEN** 已配置派发且具备权限的管理员以 profile=true 指定非 Paimon 目录或非法快照
- **THEN** 拒绝自动巡检申请。

### Requirement: 多格式质量规则和运行隔离

系统 SHALL 对三种目录格式按当前表结构校验质量规则，并按表 ID 查询运行历史。

#### Scenario: Iceberg 或原生 Lance 表申请普通批次运行并重复提交相同结果，随后改名并在删除或注销后同名重建

- **WHEN** Iceberg 或原生 Lance 表申请普通批次运行并重复提交相同结果，随后改名并在删除或注销后同名重建
- **THEN** 改名后仍只有一条运行记录，同名新表查不到原表的规则和运行历史。

### Requirement: 批内唯一性和时效性

系统 SHALL 将同一输入内重复的非空键整组判为失败，按固定评估时间和 UTC 闭区间判断时效性。

#### Scenario: 空键或空时间戳

- **WHEN** 唯一性键或时间戳为 NULL
- **THEN** 对应规则记为 UNKNOWN 并计入违规，未来时间戳判为失败。

### Requirement: 写入阻断与隔离

系统 SHALL 在写入前检查 FAIL 阈值，未阻断时按隔离、丢弃、保留顺序分流并分别保存提交状态。

#### Scenario: 边界与重叠违规

- **WHEN** 通过率等于阈值且一行同时命中隔离和丢弃规则
- **THEN** 允许写入，重叠行只进入隔离表并保留所有命中规则 ID。

#### Scenario: 隔离写入结果不确定

- **WHEN** 隔离表写入后丢失响应
- **THEN** 主表保持 NOT_STARTED，确认隔离已提交后恢复只写主表。

### Requirement: 配置式定时巡检

系统 SHALL 用调度租约和稳定运行 ID 对同一表、同一间隔和触发窗口去重。

#### Scenario: 同一窗口内重复触发

- **WHEN** 首次申请后出现新快照并再次检查同一窗口
- **THEN** 已申请的快照不变，下一窗口才重新选取最新快照。

## 依据

- [技术文档](../../../docs/data-quality-design.md)
- 实现 · [QualityRuleController](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRuleController.java)、[QualityRunController](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)、[QualityRuleContract](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java)、[QualityBatch](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)、[QualityProfileDispatch](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityProfileDispatch.java)
- 回归 · [QualityRuleContractTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java)、[DataPolicyApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)、[LineageLiveServerTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala)
- 多格式回归 · [MultiFormatGovernanceTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)
- 增强验收 · [QualityEnhancedTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala)、[QualityScheduleTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java)
