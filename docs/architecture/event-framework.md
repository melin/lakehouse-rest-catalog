# 领域事件与可靠投递

[架构指南](README.md) · [文档首页](../README.md)

事件记录业务变化。启用 outbox 的调用点把待投递内容与业务状态放在同一事务，提交后由调度器领取。并非所有事件都具有相同投递保证。

~~~mermaid
stateDiagram-v2
  [*] --> NEW
  NEW --> SENDING: 到期并领取
  SENDING --> CONFIRMED: 当前尝试确认成功
  SENDING --> NEW: 退避或回收超时领取
  SENDING --> FAILED: 重试耗尽
~~~

## 分清三个标识

| 标识 | 解决的问题 |
| --- | --- |
| 业务幂等键 | 同一逻辑副作用重复登记 |
| eventId 或 Webhook 幂等键 | 接收方已处理但发送方没收到确认 |
| attempt | 较早一次领取的确认或失败覆盖了新状态 |

事务回滚时，不应留下该次变更的待发任务。本地审计与确认可同事务提交。外部 HTTP 不参加该事务，接收方需持久化去重键。质量告警使用独立的 QUALITY_ALERT 类型，明细中不附违规原始行。

## 排查顺序

先确认业务事务是否提交，再查投递表的状态、下次尝试时间、尝试次数和最后错误。检查租约与接收方日志后决定是否需要恢复。避免通过直接更新确认状态掩盖失败。

参见[事件框架](../event-framework.md)与[告警运维](../../deploy/monitoring/README.md)。

## 核对依据

规范 · [audit](../../openspec/specs/audit/spec.md)、[coordination](../../openspec/specs/coordination/spec.md)

实现与测试 · [CatalogEventPublisher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/CatalogEventPublisher.java)、[SideEffectOutbox.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutbox.java)、[SideEffectOutboxDispatcher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutboxDispatcher.java)、[SideEffectOutboxTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SideEffectOutboxTests.java)

[文档索引](README.md) · 下一篇 [多实例协调与故障恢复](high-availability.md)
