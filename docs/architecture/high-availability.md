# 多实例协调与故障恢复

[架构指南](README.md) · [文档首页](../README.md)

多个服务副本共享元数据库。调度通道使用数据库时间、租约和栅栏值限制过期执行者。已有任务的外部副作用还需要业务幂等。

~~~mermaid
sequenceDiagram
  participant A as 实例 A
  participant DB as 共享元数据库
  participant B as 实例 B
  A->>DB: 领取调度通道
  DB-->>A: 租约和栅栏值 n
  Note over A: 暂停且未能续约
  B->>DB: 到期后接管
  DB-->>B: 新栅栏值
  A->>DB: 按旧栅栏值提交
  DB-->>A: 拒绝失效提交
~~~

## 失效后怎样恢复

| 现象 | 先取证 | 后续处理 |
| --- | --- | --- |
| 两个实例同时启动 | 通道行、持有者、初始化事务 | 初始化只补缺失项，保留已有栅栏值 |
| 库连接中断 | 数据库时间、租约续期和最近一次成功写入 | 恢复连接后核对合法持有者 |
| 外部任务已执行但回执丢失 | 作业标识、运行 ID、目标快照 | 对账后补确认，避免重复提交 |
| Pod 更换后表仍在但文件不可见 | PVC、挂载点、目录 URI、容器身份 | 先恢复一致的仓库视图再重启任务 |

## 部署前提

各实例使用兼容的签名配置和同一元数据库。FILE 仓库还需要各读写方以相同路径访问共享卷。数据库租约不能代替文件系统可用性。已验证的双库竞争场景见[并发报告](../frs/p1-coordination-acceptance.md)，跨节点与滚动升级仍见[环境边界](../frs/p1-maintenance-acceptance.md)。

## 核对依据

规范 · [coordination](../../openspec/specs/coordination/spec.md)、[deployment](../../openspec/specs/deployment/spec.md)、[execution-cluster](../../openspec/specs/execution-cluster/spec.md)

实现与测试 · [SchedulerLease.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SchedulerLease.java)、[DatabaseClock.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/support/DatabaseClock.java)、[SideEffectOutboxDispatcher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutboxDispatcher.java)、[CoordinationLiveTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CoordinationLiveTests.java)

[文档索引](README.md) · 下一篇 [指标、日志与审计](observability.md)
