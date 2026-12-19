# 事件与审计 Specification

## Purpose

事件与审计的适用范围包括领域事件与监听、审计字段及敏感信息、增量读取和分页。以目录对象和授权变更为例，分别说明事件发布、持久化及控制台消费的边界。

## Requirements

### Requirement: 领域事件与监听

系统 SHALL 将领域变更发送给匹配的事件监听器。

#### Scenario: 发生表变更或授权、撤销操作

- **WHEN** 发生表变更或授权、撤销操作
- **THEN** 发布对应事件，事件属性不可变。

#### Scenario: 按订阅范围验证提交、回滚与监听器异常隔离

- **WHEN** 按订阅范围验证提交、回滚与监听器异常隔离
- **THEN** 仅匹配的监听器消费事件，回滚不产生已提交记录，监听失败与主操作隔离。

### Requirement: 审计字段及敏感信息

系统 SHALL 保留可追溯且不泄露秘密的审计信息。

#### Scenario: 记录表与权限变更且主体过长或缺失

- **WHEN** 记录表与权限变更且主体过长或缺失
- **THEN** 记录资源和事件，主体适配审计字段长度并为缺失身份提供回退值。

#### Scenario: 逐字段对照请求关联、日志和持久化内容的敏感值处理

- **WHEN** 逐字段对照请求关联、日志和持久化内容的敏感值处理
- **THEN** 可关联请求和主体，记录中无原始凭据。

### Requirement: 增量读取和分页

系统 SHALL 在分页和增量读取中按事件时间闭区间、目录、类别和类型联合过滤。时间起点晚于终点时返回 400。

#### Scenario: 按类别首次拉取事件再用游标续读

- **WHEN** 按类别首次拉取事件再用游标续读
- **THEN** 返回最近窗口的升序事件，后续只返回游标之后的匹配事件。

#### Scenario: 在控制台联动分页与筛选，确认没有漏项或重复

- **WHEN** 在控制台联动分页与筛选，确认没有漏项或重复
- **THEN** 页面与查询条件及事件顺序一致。

## 依据

- [第五批扫描、预览与控制台验收](../../../docs/frs/p1-scan-console-acceptance.md#frs-0141)
- [ConsoleEventTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleEventTests.java)
- [CatalogEventTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/event/CatalogEventTests.java)
- [CatalogEventPublisher.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/CatalogEventPublisher.java)
- [AuditColumnGuardTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuditColumnGuardTests.java)
- [AuditEventPersistListener.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/AuditEventPersistListener.java)
- [ConsoleEventService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleEventService.java)
