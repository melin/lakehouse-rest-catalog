# 资源授权与角色

[架构指南](README.md) · [文档首页](../README.md)

授权要回答某个主体能否在指定目录、库、表或其他资源上执行指定操作。获得身份、可以发现目录、可以读取内容是三个不同判断。

~~~mermaid
flowchart LR
  P[请求主体] --> R[角色和有效授权]
  X[操作和目标资源] --> D{资源范围与权限匹配}
  R --> D
  D -->|否| N[拒绝]
  D -->|是| G[执行入口的附加检查]
  G --> A[读取或变更]
~~~

## 以订单分析员为例

先列明需要发现的目录和命名空间，再对订单表授予读取所需权限。表级 SELECT 不等于管理目录、下载任意文件或写入数据的权限。访问预览还要应用行列策略，取票还要判定申请的读写范围。

## 复核权限变更

1. 对相同主体分别检查目标表和邻近目录的同名表，验证授权范围。
2. 记录直接授权、经角色获得的授权及其有效时间。撤销一条后检查是否还有其他来源。
3. 对比管理员与普通主体的列表、详情和执行结果，避免把管理员可见范围当作用户实际权限。
4. 撤权后分别验证新请求和已签发存储会话的剩余有效期。

权限名称、资源层级与管理操作以[授权说明](../authorization.md)和[管理接口](../management-api-overview.md)为准。

## 核对依据

规范 · [authorization](../../openspec/specs/authorization/spec.md)、[catalog-admin](../../openspec/specs/catalog-admin/spec.md)

实现与测试 · [AuthorizationInterceptor.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/AuthorizationInterceptor.java)、[AuthorizationService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AuthorizationService.java)、[ManagementCatalogController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ManagementCatalogController.java)

[文档索引](README.md) · 下一篇 [凭据下发与缓存](credential-vending.md)
