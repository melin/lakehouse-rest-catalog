# 元数据持久化 Specification

## Purpose

元数据持久化的适用范围包括实体映射与唯一性。覆盖 MySQL 与 PostgreSQL 两套迁移脚本中的表结构、唯一性约束以及主体字段写入时的长度限制。

## Requirements

### Requirement: 实体映射与唯一性

系统 SHALL 使元数据映射与双库基线及审计字段约束一致。

#### Scenario: 校验两套基线建表脚本及审计列赋值

- **WHEN** 校验两套基线建表脚本及审计列赋值
- **THEN** 基线覆盖映射表，审计主体按列约束归一化。

#### Scenario: 在真实双库核对稳定标识、摘要和唯一索引冲突

- **WHEN** 在真实双库核对稳定标识、摘要和唯一索引冲突
- **THEN** 标识及唯一性约束与对应数据库迁移一致。

## 依据

- [FlywayBaselineTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java)
- [AuditColumnGuardTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuditColumnGuardTests.java)
- [AuditedEntity.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/AuditedEntity.java)
