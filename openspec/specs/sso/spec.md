# 外部身份与角色同步 Specification

## Purpose

外部身份与角色同步的适用范围包括身份提供方管理、首次登录与身份绑定、组到角色同步。适用于启用 OIDC 的部署，说明首次登录、重复绑定以及组声明缺失时如何处理外部角色和人工授权。

## Requirements

### Requirement: 身份提供方管理

系统 SHALL 提供不泄露秘密的身份提供方配置诊断。认证与授权开启后，服务管理员可以按版本更新已配置的 OIDC 开关与部署允许的 scope。

#### Scenario: 管理员读取身份提供方配置并发起诊断

- **WHEN** 管理员读取身份提供方配置并发起诊断
- **THEN** 按步骤报告配置问题，读取接口隐藏敏感值。

#### Scenario: 修改外部配置并重启，验证启用与停用后的有效配置

- **WHEN** 修改外部配置并重启，验证启用与停用后的有效配置
- **THEN** 发现结果与实际启用的配置一致，敏感值不可读回。

### Requirement: 首次登录与身份绑定

系统 SHALL 对同一外部身份保持稳定的主体绑定。

#### Scenario: 相同外部身份首次、重复或并发登录

- **WHEN** 相同外部身份首次、重复或并发登录
- **THEN** 只绑定一个主体，默认拒绝接管同名本地主体及不同外部身份。

### Requirement: 组到角色同步

系统 SHALL 仅按同步策略修改身份提供方管理的角色关系。

#### Scenario: 登录时组成员变动或组声明缺失

- **WHEN** 登录时组成员变动或组声明缺失
- **THEN** 按映射授予和撤回同步角色，普通模式缺失时保留，严格模式清理同步角色并保留人工角色。

## 依据

- [IdentityProviderServiceTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IdentityProviderServiceTests.java)
- [IdentityProviderApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IdentityProviderApiTests.java)
- [IdentityProviderService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/IdentityProviderService.java)
- [SsoIdentityProvisioningTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SsoIdentityProvisioningTests.java)
- [OidcLoginService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcLoginService.java)
- [GroupRoleSyncService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/GroupRoleSyncService.java)
