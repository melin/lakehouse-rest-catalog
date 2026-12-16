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

## 依据

- [技术文档](../../../docs/table-optimization.md)
- 实现 · [TableOptimizationService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TableOptimizationService.java)、[OptimizationJobService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationJobService.java)
- 回归 · [OptimizationApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)、[OptimizationAuthorizationTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationAuthorizationTests.java)
