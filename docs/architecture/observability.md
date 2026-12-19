# 指标、日志与审计

[架构指南](README.md) · [文档首页](../README.md)

排查一次预览慢请求时，先看 HTTP 延迟和错误，再比较元数据查询耗时与读取文件数。需要定位单一资源时用请求记录、审计和运行详情。

~~~mermaid
flowchart LR
  F[HTTP 过滤器] --> M[Micrometer]
  B[预览、仓储、缓存、质量] --> M
  M --> P[受限 Prometheus 端点]
  P --> D[查询看板与告警规则]
  R[质量结果事务] --> O[投递表]
  O --> H[质量 Webhook]
~~~

## 两条告警链路

Prometheus 根据窗口内错误率或延迟分布触发运维告警。质量 Webhook 根据执行错误和规则结论登记业务通知。HTTP 200 可以对应质量 FAIL，两条链路分别核实。

请求标签只有预览、质量、其他操作及有限结果集合。不要加入表 ID、主体、原始 URL 或访问令牌。仓储耗时只覆盖预览入口按表 ID 的查询。缓存查询次数不能直接换算成临时身份签发次数。

## 观察顺序

先检查抓取状态和流量，再看分桶。无流量时不应把缺失样本解释为零延迟。遇到缓存未命中上升时，结合票据到期、配置作废和进程重启判断。审计按目录、事件类型、时间窗口检索。

使用[部署配置与规则](../../deploy/monitoring/README.md)和[接入检查](../integration/monitoring.md)。

## 核对依据

规范 · [metrics](../../openspec/specs/metrics/spec.md)、[audit](../../openspec/specs/audit/spec.md)

实现与测试 · [MetricsFilter.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/config/MetricsFilter.java)、[CatalogMetrics.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/CatalogMetrics.java)、[QualityWebhook.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/QualityWebhook.java)、[CatalogMetricsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogMetricsTests.java)

[文档索引](README.md)
