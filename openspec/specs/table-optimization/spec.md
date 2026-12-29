# 表存储优化 Specification

## Purpose

约束目录默认值、表级覆盖和优化作业的重试行为。不同表格式支持的动作分别校验。批次验收还需覆盖并发提交、过期提交代次与终态保护。

## Requirements

### Requirement: 策略解析

系统 SHALL 优先使用表级覆盖并检查格式支持的动作。

#### Scenario: 表级设置覆盖目录默认值

- **WHEN** 表级设置覆盖目录默认值
- **THEN** 按表级值执行，未覆盖的设置继承目录默认值。

#### Scenario: 对 Lance 启用孤儿文件清理

- **WHEN** 对 Lance 启用孤儿文件清理
- **THEN** 拒绝该动作。

### Requirement: 批次重试

系统 SHALL 在手动提交时检查活动批次，按失败表重试。

#### Scenario: 请求优化已在活动批次中的表

- **WHEN** 请求优化已在活动批次中的表
- **THEN** 拒绝重复提交。

#### Scenario: 部分表执行成功后发起重试

- **WHEN** 部分表执行成功后发起重试
- **THEN** 只提交失败表。

### Requirement: 终态保护

系统 SHALL 拒绝过期提交代次的回写并保护已写入的终态。

#### Scenario: 较早提交代次携带旧围栏值上报

- **WHEN** 较早提交代次携带旧围栏值上报
- **THEN** 旧结果无法覆盖当前执行结果。

#### Scenario: 维护回报响应丢失后重试

- **WHEN** 执行器未取得回报确认并重发结果或重取批次
- **THEN** 系统 SHALL 对同一明细的合法相同回报返回 204，保留原始时间和指标，拒绝冲突结果。执行器不得将回报失败改报为维护失败，重启时跳过已结算明细。

### Requirement: 维护动作与格式适配

系统 SHALL 按 Paimon 和 Iceberg 的过程定义安排维护动作。

#### Scenario: 为 Paimon 和 Iceberg 同时指定合并、过期和孤儿清理

- **WHEN** 为 Paimon 和 Iceberg 同时指定合并、过期和孤儿清理
- **THEN** 按格式生成参数及固定执行顺序。

#### Scenario: 实际执行后对比文件数、快照保留和孤儿清理结果

- **WHEN** 实际执行后对比文件数、快照保留和孤儿清理结果
- **THEN** 各维护动作仅改变适用的文件和快照。

#### Scenario: 快照到期时并发追加并重复清理

- **WHEN** Paimon 或 Iceberg 合并前的快照到期，清理与追加写入并发执行
- **THEN** 系统 SHALL 删除已到期且无人引用的数据文件，保留有效文件及并发提交的行，重复清理不得丢失有效数据。

#### Scenario: 批内动作隔离与清理引用保护

- **WHEN** 不同表的清理动作不一致，或领取含清理动作的批次时待处理表坐标已改变、Paimon 目录存在标签或分支
- **THEN** 执行器只运行当前表明确下发的动作。坐标已改变或 Paimon 目录有引用时服务端拒绝提供整份清理清单并返回 409。

#### Scenario: 三格式清理进程退出后重放

- **WHEN** 清理跨越已有读操作，退出后新进程重放清理，并遇到部分删除留下的文件
- **THEN** 保留有效路径及受保护引用，已完成清理可重试，重放后行集不变。Lance 不清理未验证的新文件。
- **AND** 使用 MySQL 和 PostgreSQL 元数据库时，新的 Spark 进程可重放未确认的清理，对照表数据保持不变。[双库真实进程恢复](../../../docs/frs/storage-commit-safety.md#双库真实进程恢复)

### Requirement: 手动与定时批次

系统 SHALL 对手动和定时任务应用并发限制并记录表级结果。

#### Scenario: 手动触发或调度多张到期表且存在部分失败

- **WHEN** 手动触发或调度多张到期表且存在部分失败
- **THEN** 到期表合批，手动任务也受并发限制，保留表级失败原因并只重试失败项。

### Requirement: 优化任务执行

系统 SHALL 保护优化任务状态免受过期回调影响。

#### Scenario: 提交优化任务后取消、超时或收到过期回报

- **WHEN** 提交优化任务后取消、超时或收到过期回报
- **THEN** 记录提交及回报，终态不可重复推进，拒绝过期回报。数据面开启认证时，创建新优化 Job 前必须确认 Catalog 令牌有效。令牌失效不得阻断对已有同名 Job 的接管、状态查询和取消。

#### Scenario: 在真实 Spark 集群检查回调身份、任务取消和控制台详情

- **WHEN** 在真实 Spark 集群检查回调身份、任务取消和控制台详情
- **THEN** 未授权回调不改变任务，详情反映最终执行状态。取消应停止对应 Job，迟到回调不得覆盖取消结果。

#### Scenario: 在 Kubernetes 上合并 Paimon 小文件并复核数据

- **WHEN** 对已提交多批数据且达到合并条件的隔离测试表提交 compact
- **THEN** 核对实际拉取的镜像摘要、Spark 执行结果和同一批次的成功回调。重开会话核对合并快照、有效文件数下降及完整行集不变，保留重复行。空表、鉴权失败或仅通过准入预演不能计为成功。

### Requirement: Lance 维护

系统 SHALL 使用 Lance 专属维护选项并限制不适用的动作。

#### Scenario: 选择 Lance 维护动作

- **WHEN** 选择 Lance 维护动作
- **THEN** 按 Lance 参数先合并再清理，拒绝孤儿文件动作。

#### Scenario: 实表执行 OPTIMIZE 和 VACUUM 并对照前后统计

- **WHEN** 实表执行 OPTIMIZE 和 VACUUM 并对照前后统计
- **THEN** 统计与维护前后数据集的实际变化一致。Lance VACUUM 按列名读取版本数、字节数及四类文件删除数。仅清理文件也算有变化，删除失败数非零时该步骤失败。

#### Scenario: Lance 旧版本到期时并发追加并重复清理

- **WHEN** OPTIMIZE 后旧版本到期，VACUUM 与追加写入并发执行
- **THEN** 系统 SHALL 删除已到期旧版本及其独占文件，保留有效分片与并发追加的数据，重复清理不改变有效文件集合。

## 依据

- [自建 Kubernetes 优化任务实测](../../../docs/frs/k8s-optimizer-acceptance.md)

- [三格式历史数据清理与回报重试](../../../docs/frs/maintenance-cleanup.md)

- [第六批维护与交付环境验收](../../../docs/frs/p1-maintenance-acceptance.md#frs-0132)
- [技术文档](../../../docs/table-optimization.md)
- 实现 · [TableOptimizationService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TableOptimizationService.java)、[OptimizationJobService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationJobService.java)
- 回归 · [OptimizationApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)、[OptimizationAuthorizationTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationAuthorizationTests.java)
- [IcebergProceduresTests.java](../../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/IcebergProceduresTests.java)
- [PaimonProceduresTests.java](../../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/PaimonProceduresTests.java)
- [TableOptimizerJob.java](../../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/TableOptimizerJob.java)
- [TableOptimizerJobTests.java](../../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/TableOptimizerJobTests.java)
- [OptimizationBatchService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationBatchService.java)
- [OptimizerJobTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizerJobTests.java)
- [LanceProceduresTests.java](../../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/LanceProceduresTests.java)
- [optimization.test.mjs](../../../lakehouse-rest-console/tools/optimization-tests/optimization.test.mjs)
- [LanceOptimizationOptions.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/support/LanceOptimizationOptions.java)
