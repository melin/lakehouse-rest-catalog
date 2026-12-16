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

## 依据

- [技术文档](../../../docs/lineage-design.md)
- 实现 · [LineageService](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)、[LineageExtractor](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)
- 回归 · [LineageApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java)、[LineageAuthorizationTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageAuthorizationTests.java)、[LineageLiveServerTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala)
