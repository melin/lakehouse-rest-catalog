# 引擎令牌生命周期 Specification

## Purpose

引擎令牌生命周期的适用范围包括令牌交换、长作业续期。涉及服务端令牌交换、Paimon 身份提供方和管理客户端的续期窗口、失败退避与请求重放。

## Requirements

### Requirement: 令牌交换

系统 SHALL 限制令牌交换的主体、范围和会话寿命。

#### Scenario: 使用 RFC 8693 请求交换主体令牌

- **WHEN** 使用 RFC 8693 请求交换主体令牌
- **THEN** 保持主体，拒绝过期、未知来源、非法范围、actor token 和超龄会话续期。

### Requirement: 长作业续期

系统 SHALL 合并并发续期并限制失败后的重试。

#### Scenario: 令牌进入续期窗口或管理请求返回 401

- **WHEN** 令牌进入续期窗口或管理请求返回 401
- **THEN** 并发共享刷新，失败保留旧令牌并退避，管理请求最多重放一次。

#### Scenario: 用 Paimon 和 Iceberg 长作业分别跨越到期时间

- **WHEN** 用 Paimon 和 Iceberg 长作业分别跨越到期时间
- **THEN** 请求使用续期后的令牌，失败时遵循配置的回退策略。

## 依据

- [TokenExchangeTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TokenExchangeTests.java)
- [TokenSessionLimitTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TokenSessionLimitTests.java)
- [TokenExchangeService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TokenExchangeService.java)
- [RefreshingAuthProviderTests.java](../../../lakehouse-rest-engine-auth/src/test/java/io/github/melin/lakehouse/rest/engine/auth/RefreshingAuthProviderTests.java)
- [TokenSourceTests.scala](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/client/TokenSourceTests.scala)
- [RefreshingToken.java](../../../lakehouse-rest-engine-auth/src/main/java/io/github/melin/lakehouse/rest/engine/auth/RefreshingToken.java)
