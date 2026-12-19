# 工程架构 Specification

## Purpose

工程架构的适用范围包括模块与架构约束。通过 ArchUnit 检查服务端协议模块和治理服务的依赖方向，保留已登记的兼容例外，避免引入新的跨层依赖。

## Requirements

### Requirement: 模块与架构约束

系统 SHALL 通过架构规则约束协议依赖、治理分层和共享核心边界。

#### Scenario: ArchUnit 扫描服务端模块

- **WHEN** ArchUnit 扫描服务端模块
- **THEN** 校验协议隔离、治理依赖方向和分层约束，沿用现有规则中的兼容例外。

## 依据

- [ProtocolIsolationTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/ProtocolIsolationTests.java)
- [GovernanceArchitectureTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/GovernanceArchitectureTests.java)
- [LayerArchitectureTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/LayerArchitectureTests.java)
- [pom.xml](../../../pom.xml)
