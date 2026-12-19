# 身份认证与令牌生命周期

[架构指南](README.md) · [文档首页](../README.md)

控制台用户、引擎主体和云存储身份分别认证。一次浏览器登录只能证明该会话有效，不能据此判断数据面是否要求 Bearer 令牌。

~~~mermaid
sequenceDiagram
  participant C as 客户端
  participant T as 令牌服务
  participant A as 认证拦截器
  participant Z as 授权服务
  C->>T: 主体凭据换取访问令牌
  T-->>C: access_token 与有效期
  C->>A: Bearer 请求
  alt 令牌有效
    A->>Z: 当前主体与目标资源
  else 过期或校验失败
    A-->>C: 拒绝请求
  end
~~~

## 身份从哪里来

- 自动化使用主体凭据换票。客户端负责在到期前续期或重新获取。静态 Bearer 字符串本身不会刷新。
- 外部身份接入按启用的 SSO 配置验证签发者、密钥和时间，再映射本地主体。需要同时核对外部与本地授权。
- 请求上下文携带身份供授权、审计使用。调用方提供的显示名不能代替认证结果。

## 多副本与轮换

保证实例间签名和验签配置相容。在替换签发密钥时先部署可验证新旧令牌的配置，再切换签发，等旧令牌自然过期后移除旧验签配置。检查实例时钟。不要记录完整 Authorization 头。参见[控制台认证](../console-auth.md)与[换票操作](../integration/authentication.md)。

## 核对依据

规范 · [identity](../../openspec/specs/identity/spec.md)、[sso](../../openspec/specs/sso/spec.md)、[console-auth](../../openspec/specs/console-auth/spec.md)

实现与测试 · [BearerAuthInterceptor.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/BearerAuthInterceptor.java)、[AccessTokenService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AccessTokenService.java)、[ClientCredentialsService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/ClientCredentialsService.java)、[RequestContext.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/RequestContext.java)

[文档索引](README.md) · 下一篇 [资源授权与角色](authorization.md)
