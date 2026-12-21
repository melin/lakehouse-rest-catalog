# 数据质量 Specification

## Purpose

覆盖规则发布、批次统计、运行申请和结果回写。自动巡检依赖已配置的派发服务。自动巡检要求 Paimon、Iceberg 固定快照或 Lance 固定版本，批次验收覆盖完整性、有效性、批内唯一性和时效性，以及 FLAG、DROP、FAIL 和 QUARANTINE。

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

系统 SHALL 在申请阶段校验 Paimon、Iceberg 的 snapshot 或 Lance 的 version 引用。

#### Scenario: 已配置派发且具备权限的管理员以 profile=true 指定格式不匹配或越界的版本号

- **WHEN** 已配置派发且具备权限的管理员以 profile=true 指定格式不匹配或越界的版本号
- **THEN** 拒绝自动巡检申请。

#### Scenario: 固定版本后追加一行

- **WHEN** Iceberg 或 Lance 表从两行增加到三行后，分别巡检原版本、新版本和不存在的版本
- **THEN** 依次统计两行、三行和返回 ERROR，主表与隔离表均无新提交。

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

#### Scenario: Iceberg 和 Lance 主表提交后丢失响应

- **WHEN** 隔离提交已经确认，主表写入成功但响应丢失
- **THEN** 主表状态为 UNKNOWN。查验后仅补报主表提交引用，隔离引用保持不变，重复回写不产生新提交。

### Requirement: 三格式表级巡检计划

系统 SHALL 仅允许具备目标表读取权限的服务管理员维护控制台计划，使用保存者身份执行，按稳定表 ID 隔离计划。控制台收到 409 后 SHALL 重新加载计划并提示用户核对，禁止自动重放修改。

#### Scenario: 修改已被其他管理员更新的计划

- **WHEN** 管理员使用旧 etag 修改或删除计划
- **THEN** 返回 409，当前计划保持不变。

#### Scenario: 同表已有部署配置

- **WHEN** 管理员查看或修改该表的计划
- **THEN** 展示只读部署配置并拒绝控制台修改。

### Requirement: 定时巡检

系统 SHALL 用调度租约和稳定运行 ID 对同一表、同一间隔和触发窗口去重。

#### Scenario: 同一窗口内重复触发

- **WHEN** 首次申请后出现新快照并再次检查同一窗口
- **THEN** 已申请的快照不变，下一窗口才重新选取最新快照。

### Requirement: 完整性与有效性

系统 SHALL 在发布时校验质量规则的适用列和谓词操作数类型，拒绝不兼容的跨列比较并保留 SQL 三值逻辑。

#### Scenario: 发布完整性及有效性规则并计算含 NULL 的批次

- **WHEN** 发布完整性及有效性规则并计算含 NULL 的批次
- **THEN** 校验列约束，保留 SQL 未知值并按违规统计，空批返回 NO_DATA。

#### Scenario: 补测跨列类型错误和非法有效性表达式

- **WHEN** 补测跨列类型错误和非法有效性表达式
- **THEN** 不符合列类型的规则不能发布。

### Requirement: 运行申请与单次授权

系统 SHALL 将规则快照和回写权限绑定到单次质量运行。

#### Scenario: 申请质量运行并使用不匹配的令牌回写

- **WHEN** 申请质量运行并使用不匹配的令牌回写
- **THEN** 绑定运行及规则版本，错误令牌被拒绝，同一运行跨执行器取票稳定。

#### Scenario: 分别验证管理员、普通表用户和跨运行令牌

- **WHEN** 分别验证管理员、普通表用户和跨运行令牌
- **THEN** 申请受身份及表权限约束，运行令牌只能回写所属运行。

### Requirement: 逐规则统计与质量结论

系统 SHALL 分别记录规则统计、质量结论与数据提交结果。

#### Scenario: 同一行命中多条规则或提交不一致的回执

- **WHEN** 同一行命中多条规则或提交不一致的回执
- **THEN** 保留逐规则违规统计，区分隔离行数并拒绝伪造提交和冲突回执。

#### Scenario: 对照失败率分母、质量结论及主表和隔离表分别提交的状态

- **WHEN** 对照失败率分母、质量结论及主表和隔离表分别提交的状态
- **THEN** 每条规则按实际评估记录统计，质量结论与提交结果可分别核对。

### Requirement: 批量写入与响应丢失

系统 SHALL 依据处置策略分流批量数据并支持提交后对账。

#### Scenario: Spark 批次触发阈值、运行巡检或重做对账

- **WHEN** Spark 批次触发阈值、运行巡检或重做对账
- **THEN** 巡检不写主表，分流后按提交状态对账。

#### Scenario: 两版 Spark 对三格式逐一执行 FLAG、DROP、FAIL、隔离，注入提交后回写超时并复查写入次数

- **WHEN** 两版 Spark 对三格式逐一执行 FLAG、DROP、FAIL、隔离，注入提交后回写超时并复查写入次数
- **THEN** 重试回写不重复提交数据，违规行按处置策略分流。

### Requirement: 巡检派发与控制台

系统 SHALL 将调度窗口绑定到固定数据版本并跟踪派发状态。同一窗口派发超时后重试 SHALL 沿用原运行 ID 和数据版本，派发受理不能视为执行成功。

#### Scenario: 编辑计划或在同一窗口重复调度巡检

- **WHEN** 编辑计划或在同一窗口重复调度巡检
- **THEN** 按版本编辑，校验格式对应的版本标识，同一窗口固定一次数据版本。

#### Scenario: 实测无执行器、派发超时和重试，核对控制台启停、详情及版本

- **WHEN** 实测无执行器、派发超时和重试，核对控制台启停、详情及版本
- **THEN** 同一窗口重试沿用固定版本，未执行的运行不显示成功。

### Requirement: 质量告警

启用质量告警时，系统 SHALL 在结果事务内持久化去重的告警任务。按固定评估时间划窗，区分执行错误和规则未达标，并以稳定键重试投递。

#### Scenario: 回写分类和窗口去重

- **WHEN** 相同结果重复回写、不同运行在同窗失败或跨窗失败
- **THEN** 按目录、表、规则或执行错误类型和窗口去重。无数据不触发，消息不含样本、输入引用及回写令牌。

#### Scenario: 接收方超时后重投

- **WHEN** 本地接收方已收到消息但未及时响应
- **THEN** 本次确认回滚，重新领取时使用相同的幂等键，收到成功响应后确认。

### Requirement: 扩展规则维度

系统 SHALL 支持整数跨字段一致性和版本化小字典准确性 FLAG 规则，冻结参照、容差、未知值与分母口径。

#### Scenario: 发布冻结与重复键

- **WHEN** 发布无版本或重复键的字典，或修改合法发布的原始输入
- **THEN** 拒绝不完整参照和重复键，冻结的比较值保持不变。

#### Scenario: 整数容差和未知参照

- **WHEN** 对边界值、越界值、空值、未命中键和空批次执行比较
- **THEN** 容差边界通过，缺失参照或空值计入 UNKNOWN，保留所有行。

### Requirement: 流式幂等与自动对账

受管 Spark 微批 SHALL 按管道、检查点世代、目标 ID 和批号固定运行，校验偏移及隔离目标，仅凭匹配的持久提交回执自动对账。

#### Scenario: 故障恢复与偏移冲突

- **WHEN** 同一检查点写前失败、隔离及主表分别提交后丢失响应并重启
- **THEN** 按目标回执恢复，主表及隔离各新增一次提交，统计保持一致，变更偏移拒绝。

#### Scenario: 缺少凭证停止重试

- **WHEN** 写入结果未知且没有可核验的回执
- **THEN** 禁止自动重写或推进检查点，保留人工对账。

### Requirement: 画像与采样

只读巡检 SHALL 允许按固定版本和种子采样，保存总体、样本数、算法及覆盖率。默认仅保留聚合，受限明细仅含短期存放的失败规则数。

#### Scenario: 固定版本可重复采样

- **WHEN** 在同一快照和种子上重复巡检或改变输入分区数
- **THEN** 样本统计一致，空表和未知总体不推算覆盖率。

#### Scenario: 明细单独授权与失效

- **WHEN** 请求单独的样本证据或管理员、表访问权限被撤销，或新增表保护
- **THEN** 只返回限量失败数，普通详情不持久化明细，失权、表保护或过期时不可读取。

### Requirement: 质量规则字段身份校验

系统 SHALL 在发布规则时记录引用字段的身份，在申请新运行前按当前表结构校验启用的规则。

#### Scenario: 质量运行遇到字段漂移

- **WHEN** 引用列改名后复用原名或类型改变
- **THEN** 拒绝创建新运行，重新发布后允许申请，不改写已有运行的规则快照。

## 依据

- [第四批数据质量与写入恢复验收](../../../docs/frs/p1-quality-acceptance.md)
- [技术文档](../../../docs/data-quality-design.md)
- 实现 · [QualityRuleController](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRuleController.java)、[QualityRunController](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)、[QualityRuleContract](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java)、[QualityBatch](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)、[QualityProfileDispatch](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityProfileDispatch.java)
- 回归 · [QualityRuleContractTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java)、[DataPolicyApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)、[LineageLiveServerTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala)
- 多格式回归 · [MultiFormatGovernanceTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)
- 增强验收 · [QualityEnhancedTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala)、[QualityScheduleTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java)
- Iceberg 与 Lance 实表验收 · [MultiFormatQualityLiveTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatQualityLiveTests.scala)、[双版本脚本](../../../scripts/e2e-lance-spark.sh)
- [QualityResultChecks.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityResultChecks.java)
- [qualityInput.test.mjs](../../../lakehouse-rest-console/tools/governance-tests/qualityInput.test.mjs)
- [QualityProfileScheduler.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityProfileScheduler.java)
- [P2 第一批复验记录](../../../docs/frs/p2-preview-monitoring.md)
- [P2 第二批复验记录](../../../docs/frs/p2-governance.md)
