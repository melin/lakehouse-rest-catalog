# Spark管理语句 Specification

## Purpose

Spark管理语句的适用范围包括主体与角色 DDL、角色和资源 DCL、策略 SQL、扩展加载与路由。

## Requirements

### Requirement: 主体与角色 DDL

系统 SHALL 将主体和角色语句映射到管理操作。

#### Scenario: 解析带引用标识符的主体及角色 DDL 并执行创建与重置

- **WHEN** 解析带引用标识符的主体及角色 DDL 并执行创建与重置
- **THEN** 识别创建、修改和删除语义，创建及重置返回新凭据。

#### Scenario: 真实服务验证角色变更、删除及后续查询隐藏密钥

- **WHEN** 真实服务验证角色变更、删除及后续查询隐藏密钥
- **THEN** 查询反映角色变化且不重复披露秘密。

### Requirement: 角色和资源 DCL

系统 SHALL 保留 SQL 中的受权主体、动作与资源范围。

#### Scenario: 解析角色授予、撤销和资源授权并查询权限

- **WHEN** 解析角色授予、撤销和资源授权并查询权限
- **THEN** 解析目标作用域及撤销标记，按动作发出授权请求并返回权限行。

#### Scenario: 与管理 API 双向核对角色装配、撤销后的最终清单

- **WHEN** 与管理 API 双向核对角色装配、撤销后的最终清单
- **THEN** 两个入口返回相同的有效授权。

### Requirement: 策略 SQL

系统 SHALL 仅在策略语句有效时变更策略。

#### Scenario: 通过策略 SQL 设置行过滤、掩码并查看策略

- **WHEN** 通过策略 SQL 设置行过滤、掩码并查看策略
- **THEN** 返回声明的策略，拒绝非确定表达式和移除不存在的规则。

#### Scenario: 实际移除有效规则，核对非法语句前后版本不变

- **WHEN** 实际移除有效规则，核对非法语句前后版本不变
- **THEN** 已移除的规则不再命中，非法请求不改变策略。显式确认后 DROP POLICY 成功删除整条策略，再次查询详情返回 204。

### Requirement: 扩展加载与路由

系统 SHALL 将管理语句交给目标目录并保留普通 SQL 的原生处理。

#### Scenario: 扩展接收管理语句与原生查询

- **WHEN** 扩展接收管理语句与原生查询
- **THEN** 管理语句路由至目标目录并报告错误，普通 SQL 保留原生解析。

#### Scenario: 调整扩展装载顺序验证多个扩展共存

- **WHEN** 调整扩展装载顺序验证多个扩展共存
- **THEN** 管理扩展与原生解析均按目标目录生效。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0084)
- [ManagementSqlParsingTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlParsingTests.scala)
- [ManagementSqlExecutionTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlExecutionTests.scala)
- [ManagementSparkExtensions.scala](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)
- [PolicySqlTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySqlTests.scala)
