# 身份验证与授权范围 Specification

## Purpose

身份验证与授权范围的适用范围包括登录与认证开关、令牌签名与会话限制、资源继承与管理边界。区分公开入口、普通主体和服务管理员，说明密钥轮换、会话限制与目录资源授权的适用条件。

## Requirements

### Requirement: 登录与认证开关

系统 SHALL 区分登录发现入口和需要身份验证的资源。

#### Scenario: 匿名访问登录入口或用静态令牌、客户端凭据及未知令牌登录

- **WHEN** 匿名访问登录入口或用静态令牌、客户端凭据及未知令牌登录
- **THEN** 允许发现登录方式，受保护接口校验身份并拒绝未知令牌。

#### Scenario: 关闭服务认证后逐项核对控制台会话与公开路径

- **WHEN** 关闭服务认证后逐项核对控制台会话与公开路径
- **THEN** 登录入口与受保护资源按各自开关处理。

### Requirement: 令牌签名与会话限制

系统 SHALL 同时校验令牌签发者、验证密钥与有效时间。

#### Scenario: 签名密钥轮换或会话链超过配置上限

- **WHEN** 签名密钥轮换或会话链超过配置上限
- **THEN** 接受仍在验证列表的旧密钥，拒绝未知密钥、错误签发者和过期令牌，超龄链禁止续期。

### Requirement: 资源继承与管理边界

系统 SHALL 按资源层级和管理身份判定授权范围。

#### Scenario: 分别以管理员和具有目录、库、表或列授权的主体请求资源

- **WHEN** 分别以管理员和具有目录、库、表或列授权的主体请求资源
- **THEN** 管理员豁免，目录权不下传，库级 ALL 覆盖下级，表和列授权限定目标。

#### Scenario: 对同名跨目录资源执行相同请求

- **WHEN** 对同名跨目录资源执行相同请求
- **THEN** 权限不自动扩展到另一目录。

## 依据

- [ConsoleAuthEndpointTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java)
- [ConsoleApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java)
- [TokenAuthenticationService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TokenAuthenticationService.java)
- [AccessTokenServiceTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AccessTokenServiceTests.java)
- [TokenSessionLimitTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TokenSessionLimitTests.java)
- [AccessTokenService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AccessTokenService.java)
- [AuthorizationTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java)
- [AuthorizationService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AuthorizationService.java)
