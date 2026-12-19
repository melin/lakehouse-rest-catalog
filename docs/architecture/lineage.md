# 运行血缘与资产图

[架构指南](README.md) · [文档首页](../README.md)

资产图回答一张表累计依赖哪些对象，运行详情回答某次写入实际使用了哪些列。二者的时间范围与查询数据源不同。

~~~mermaid
flowchart LR
  S[Spark 写入计划] --> L[监听与解析]
  L --> Q[异步发送]
  Q --> V[运行去重和来源授权]
  V --> G[累计表边和列边]
  V --> R[运行独立快照]
  G --> A[按当前权限过滤]
  R --> A
~~~

## 用三次写入判断结果

第一次 INSERT 从订单明细取金额，第二次 MERGE 引入修正表，第三次改用汇总表。查看第一次运行时只能返回第一次的列依赖。第二次使用的修正列可进入累计图，但不能追加到第一次快照。没有快照的旧记录返回 LEGACY_UNAVAILABLE。

## 排查缺失关系

1. 核对采集开关、监听器安装、引擎支持的写入计划及上报队列。写入成功和异步上报成功分别验证。
2. 检查运行 ID 是否重放、内容是否一致、列依赖是否因超限降级。
3. 用当前查看者复核来源和目标的 DESCRIBE 权限。遍历前过滤不可见资产，列和历史详情仍过滤隐藏字段。

Spark 从分析计划中的 View 节点提取运行级 `lineage.views`，记录持久或临时视图、直接或嵌套引用和可识别的底表。列边仍从展开计划提取。计划中已消失的视图无法还原，底表无法定位时记录 UNRESOLVED。普通读者只看到可验权的持久视图及底表。Flink 血缘采集仍在[后续计划](../frs/backlog-review-plan.md#frs-0119)。参见[实表血缘验收](../frs/p1-warehouse-acceptance.md)。

## 核对依据

规范 · [lineage](../../openspec/specs/lineage/spec.md)

实现与测试 · [LakehouseLineageListener.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LakehouseLineageListener.scala)、[LineageExtractor.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)、[LineageService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)、[LineageLiveServerTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala)

[文档索引](README.md) · 下一篇 [领域事件与可靠投递](event-framework.md)
