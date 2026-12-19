# 控制台会话 Specification

## Purpose

控制台会话的适用范围包括密码与客户端登录、OIDC 授权码登录、登出和路由守卫。涉及密码、客户端凭据及外部身份提供方，登录方式由服务端实际配置决定。

## Requirements

### Requirement: 密码与客户端登录

系统 SHALL 仅展示可用登录方式并限制重复失败请求。

#### Scenario: 分别用密码及客户端凭据登录并连续失败

- **WHEN** 分别用密码及客户端凭据登录并连续失败
- **THEN** 仅列出启用的方式，成功签发可用令牌，连续失败触发限流。

### Requirement: OIDC 授权码登录

系统 SHALL 按配置的 OIDC 身份提供方验证登录结果。

#### Scenario: 发现 OIDC 元数据或收到其他签发者的令牌

- **WHEN** 发现 OIDC 元数据或收到其他签发者的令牌
- **THEN** 核对配置的签发者，拒绝不一致的发现文档和身份令牌。

#### Scenario: 走完授权码回调，分别验证 PKCE、state 和错误分类

- **WHEN** 走完授权码回调，分别验证 PKCE、state 和错误分类
- **THEN** 拒绝无效回调，按失败阶段返回诊断。

### Requirement: 登出和路由守卫

系统 SHALL 根据会话及外部退出配置处理登出。

#### Scenario: 身份提供方提供或省略退出端点

- **WHEN** 身份提供方提供或省略退出端点
- **THEN** 按配置生成登出信息，缺少端点时允许本地退出。

#### Scenario: 浏览器会话失效后检查本地清理、路由和退出跳转

- **WHEN** 浏览器会话失效后检查本地清理、路由和退出跳转
- **THEN** 失效会话清除并返回登录入口，按配置执行外部退出。

## 依据

- [ConsoleAuthEndpointTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java)
- [ConsoleAuthMethodVisibilityTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthMethodVisibilityTests.java)
- [ConsoleAuthController.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleAuthController.java)
- [OidcServiceTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OidcServiceTests.java)
- [OidcLoginService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcLoginService.java)
- [OidcService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcService.java)
- [ConsoleAuthOidcConfigTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthOidcConfigTests.java)
- [oidc-logout.test.mjs](../../../lakehouse-rest-console/tools/oidc-tests/oidc-logout.test.mjs)
