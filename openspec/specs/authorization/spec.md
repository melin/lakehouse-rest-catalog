# 认证与授权 Specification

## Purpose

约束访问令牌、角色授权及资源范围。以下授权场景假定已开启鉴权且调用者为普通主体。涉及公开发现入口、受保护的目录请求、角色继承的授权范围和访问令牌有效期。

## Requirements

### Requirement: 令牌验证

系统 SHALL 拒绝到期或签名不合法的访问令牌。

#### Scenario: 到达令牌的到期时间

- **WHEN** 到达令牌的到期时间
- **THEN** 该令牌即刻失效。

### Requirement: 授权范围

系统 SHALL 按资源范围和有效期判断主体及其角色的权限。

#### Scenario: 主体只有某列的访问授权

- **WHEN** 主体只有某列的访问授权
- **THEN** 整表访问被拒绝。

#### Scenario: 主体通过角色获得某表权限，随后该授权被撤销且无其他授权

- **WHEN** 主体通过角色获得某表权限，随后该授权被撤销且无其他授权
- **THEN** 后续判权拒绝该操作。

#### Scenario: 按数据库范围授予和撤销对象元数据权限

- **WHEN** 主体直接或通过角色获得某库的 `DATABASE_ALL:DESCRIBE`
- **THEN** 该主体可按名称读取此范围内已有和新建的表、视图、函数元数据，包括下级命名空间。访问范围内不存在的表返回 404。
- **AND** 该授权不包含库本身、其他库、列举、建表、数据读写或凭据签发权限。
- **AND** 授权撤销或到期后，后续请求仅可依赖其他仍有效的授权。

### Requirement: 目录接口授权

系统 SHALL 保留公开发现入口并拒绝未授权的目录操作。

#### Scenario: 客户端访问公开配置发现端点

- **WHEN** 客户端访问公开配置发现端点
- **THEN** 无需数据访问权限即可取得引导配置。

#### Scenario: 只有列表权限的用户请求写入

- **WHEN** 只有列表权限的用户请求写入
- **THEN** 写请求被拒绝。

## 依据

- [技术文档](../../../docs/authorization.md)
- 实现 · [AccessTokenService](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AccessTokenService.java)、[AuthorizationService](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AuthorizationService.java)
- 回归 · [AccessTokenServiceTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AccessTokenServiceTests.java)、[AuthorizationTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java)、[CatalogEndpointAuthorizationTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogEndpointAuthorizationTests.java)
