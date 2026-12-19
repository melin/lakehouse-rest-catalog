# 表与列血缘 Specification

## Purpose

区分单次运行快照与跨运行累计关系。覆盖运行上报时的来源授权、同一运行的重复提交，以及查询历史时缺少快照或列不可见的情况。

## Requirements

### Requirement: 上报幂等

系统 SHALL 按运行标识识别重放并检查内容一致性。

#### Scenario: 同一次运行按相同内容重报

- **WHEN** 同一次运行按相同内容重报
- **THEN** 累计关系不重复计数。

#### Scenario: 同一运行标识携带不同内容

- **WHEN** 同一运行标识携带不同内容
- **THEN** 返回冲突。

### Requirement: 运行快照

系统 SHALL 从该运行保存的独立快照返回列关系。

#### Scenario: INSERT 后执行 MERGE 并再次写入，再查看首次运行

- **WHEN** INSERT 后执行 MERGE 并再次写入，再查看首次运行
- **THEN** 首次运行的列边保持独立，按当前可见性返回。

#### Scenario: 查询缺少快照的存量运行

- **WHEN** 查询缺少快照的存量运行
- **THEN** 返回 LEGACY_UNAVAILABLE，禁止用累计列边补齐。

### Requirement: 来源授权

系统 SHALL 检查上报中包括列级来源在内的描述权限。

#### Scenario: 调用者缺少仅在列映射中出现的来源表描述权限

- **WHEN** 调用者缺少仅在列映射中出现的来源表描述权限
- **THEN** 拒绝该次上报。

### Requirement: Spark 读写关系采集

系统 SHALL 从 Spark 写入计划提取源表、目标表及列映射。

#### Scenario: Spark 分析 INSERT、多目标写入和 MERGE

- **WHEN** Spark 分析 INSERT、多目标写入和 MERGE
- **THEN** 提取写入目标及赋值依赖，保留目录和多层命名空间。

#### Scenario: 两版本以真实覆盖写入对照服务端运行记录

- **WHEN** 两版本以真实覆盖写入对照服务端运行记录
- **THEN** 写入目标和来源与实际执行语句一致。

### Requirement: 列依赖解析

系统 SHALL 保留可归因的表达式依赖并在超限时降级。

#### Scenario: 分析 UNION、CTE、多列运算和标量子查询

- **WHEN** 分析 UNION、CTE、多列运算和标量子查询
- **THEN** 按位置合并集合来源，保留表达式和子查询依赖，超出列预算降级。

#### Scenario: 增加别名冲突及无法归因的算子，确认无虚构列边

- **WHEN** 增加别名冲突及无法归因的算子，确认无虚构列边
- **THEN** 无法定位来源时保守降级。

### Requirement: 异步上报与故障隔离

系统 SHALL 让血缘发送失败与业务作业相互隔离。

#### Scenario: 上报端失败、队列满或关闭

- **WHEN** 上报端失败、队列满或关闭
- **THEN** 有限重试，队列满时放弃入队，关闭时处理已接受的任务。

#### Scenario: 注入超时并检查主作业结果和所有重试的运行标识

- **WHEN** 注入超时并检查主作业结果和所有重试的运行标识
- **THEN** 主作业可独立结束，重试沿用原运行标识。

### Requirement: 上下游图与列可见性

系统 SHALL 控制血缘来源授权、遍历预算和结果可见性。授权开启时，普通用户需要表 DESCRIBE。查询在遍历前过滤不可见资产，邻居数、列边、历史及运行快照遵循同一边界，隐藏列继续过滤。

#### Scenario: 按预算查询列图或上报无权描述的来源

- **WHEN** 按预算查询列图或上报无权描述的来源
- **THEN** 按目标列分组并报告邻居预算，拒绝未授权的来源上报。

#### Scenario: 分别查询上下游多层图，确认隐藏列及不可见资产被过滤

- **WHEN** 分别查询上下游多层图，确认隐藏列及不可见资产被过滤
- **THEN** 返回范围受方向、深度和可见权限共同限制。

### Requirement: 历史查询和清理

系统 SHALL 独立管理运行历史和累计关系的保留周期。

#### Scenario: 按表翻页后清理过期运行

- **WHEN** 按表翻页后清理过期运行
- **THEN** 精确匹配表名，过期运行被清理，累计关系保留。

### Requirement: 视图原始引用

系统 SHALL 从 Spark 分析计划记录可识别的视图与底表，按运行保存，保持原有物理表边和列边语义。

#### Scenario: 嵌套视图与同名 CTE

- **WHEN** 临时视图嵌套持久视图并自连接，或同名 CTE 遮蔽临时视图
- **THEN** 区分直接和嵌套引用，相同引用去重，直接读表或同名 CTE 不产生虚构视图。

#### Scenario: 运行视图可见性

- **WHEN** 普通读者读取含临时视图、不可见底表和可见持久视图的历史运行
- **THEN** 仅返回可验权的持久视图和底表白名单字段，隐藏未授权资产及任意附加属性。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0113)
- [技术文档](../../../docs/lineage-design.md)
- 实现 · [LineageService](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)、[LineageExtractor](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)
- 回归 · [LineageApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java)、[LineageAuthorizationTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageAuthorizationTests.java)、[LineageLiveServerTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala)
- [LineageExtractorTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractorTests.scala)
- [LineageRefsTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/support/LineageRefsTests.java)
- [LineageReporterTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageReporterTests.scala)
- [LineageReporter.java](../../../lakehouse-rest-spark/lakehouse-rest-spark-common/src/main/java/io/github/melin/lakehouse/rest/spark/lineage/LineageReporter.java)
- [P2 第二批复验记录](../../../docs/frs/p2-governance.md)
