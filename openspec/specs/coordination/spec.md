# 调度协调与故障恢复 Specification

## Purpose

调度协调与故障恢复的适用范围包括多实例调度、租约与失效接管、外部副作用幂等。适用于多个实例共享元数据库的部署，区分调度器领取任务、执行器提交及外部投递三个阶段。

## Requirements

### Requirement: 多实例调度

系统 SHALL 通过互斥调度和过期提交检查协调多个实例。通道初始化只能新增缺失行，不得覆盖已有租约和栅栏值。多个副本并发初始化相同的内置数据时，唯一键冲突或死锁导致事务回滚后，在新事务中重新读取并补齐一次。重试仍失败时报告启动错误。

#### Scenario: 调度器争抢同一批次且旧提交稍后返回

- **WHEN** 调度器争抢同一批次且旧提交稍后返回
- **THEN** 调度租约互斥，过期提交不能覆盖当前结果。

#### Scenario: 两个服务副本同时调度并故障切换，核对实际任务数量

- **WHEN** 两个服务副本同时调度并故障切换，核对实际任务数量
- **THEN** 同一调度窗口不重复创建有效批次。

#### Scenario: 两个服务实例向同表并发加列

- **WHEN** 共享目录库的两个 JVM 同时为同一 Paimon 表增加不同字段
- **THEN** 两个成功变更均可见，原字段保留且字段 ID 互异。

### Requirement: 租约与失效接管

系统 SHALL 限制失效租约持有者继续推进任务。

#### Scenario: 租约易主后原持有者继续回报

- **WHEN** 租约易主后原持有者继续回报
- **THEN** 以当前租约及栅栏标记判定有效性，拒绝旧回报。

#### Scenario: 对照数据库时钟实测申请、续期、释放和失效

- **WHEN** 对照数据库时钟实测申请、续期、释放和失效
- **THEN** 按数据库时间判断租约，失效持有者停止推进。

#### Scenario: 心跳断连与长暂停

- **WHEN** 续租报错、更新零行或本地执行距上次确认已满 TTL
- **THEN** 原执行永久失效，在协作检查点停止派发。恢复后重新申请，接管仍由数据库时间和持有者判定。

### Requirement: 外部副作用幂等

系统 SHALL 按业务键去重并对交付失败执行退避重试。启用事件 outbox 时，领取时须核对尝试次数与到期时间，确认、退避和失败更新仅对当前领取次数有效。投递确认与本地数据库审计在同一事务提交。外部监听器可能收到重放，须按稳定的 eventId 去重。

#### Scenario: 重复投递业务键或外部交付失败

- **WHEN** 重复投递业务键或外部交付失败
- **THEN** 按业务键去重，成功后记录交付，失败退避重试。

#### Scenario: 在事务提交与外部执行之间强制中断，重启核对最终副作用

- **WHEN** 在事务提交与外部执行之间强制中断，重启核对最终副作用
- **THEN** 重新投递收敛到同一业务结果。

#### Scenario: 清理中断与跨修订积压

- **WHEN** 部分文件删除失败、进程在删除后确认前退出，或旧修订占满首批任务
- **THEN** 当次调度先回收超时领取，再按有效域修订筛选候选行后分页。重复删除已不存在的目录可以确认，旧领取不得覆盖新结果。达到重试上限仍保留失败记录和路径占用。

#### Scenario: 物理删除后的进程退出与数据库断连

- **WHEN** 对象删除已发生但尚未确认，持有租约的服务进程被终止或其数据库连接全部中断
- **THEN** 租约有效期间其他实例不得提前领取。超时任务可在新租约下重放，按新的领取次数确认同一记录，并保护相邻前缀和仅注销的数据。

## 依据

- [双库真实进程恢复](../../../docs/frs/storage-commit-safety.md#双库真实进程恢复)

- [双库升级与双 JVM 验收](../../../docs/frs/p1-coordination-acceptance.md)
- [CoordinationLiveTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CoordinationLiveTests.java)
- [OptimizationApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)
- [OptimizationDispatcher.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationDispatcher.java)
- [SchedulerLease.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SchedulerLease.java)
- [SideEffectOutboxTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SideEffectOutboxTests.java)
- [SideEffectOutbox.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutbox.java)
