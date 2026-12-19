# 协议路由与提交模型

[架构指南](README.md) · [文档首页](../README.md)

一个服务进程可承载三种目录。每个目录在创建时选定格式，后续更新不能切换格式。外部名称、客户端别名和仓库 URI 是不同配置。

| 维度 | Paimon | Iceberg | Lance |
| --- | --- | --- | --- |
| 发现 | /v1/config | /v1/config | /lance/v1/namespace |
| 名称层级 | databases | namespaces | 分隔符编码的 ID |
| 表定位 | prefix、库、表 | prefix、命名空间、表 | parent、命名空间、表 |
| 版本依据 | snapshot 与 schema | metadata 与 snapshot | dataset version |
| 接入 | [Paimon](../integration/paimon.md) | [Iceberg](../integration/iceberg.md) | [Lance](../integration/lance.md) |

~~~mermaid
sequenceDiagram
  participant E as 引擎
  participant R as REST 服务
  participant D as 目录库
  alt Paimon 或 Iceberg
    E->>R: GET /v1/config?warehouse=prefix
    R->>D: 查询目录格式与配置
    R-->>E: 连接配置
    E->>R: 按 prefix 加载表
  else Lance
    E->>R: 使用 parent 组装 namespace 或 table ID
  end
  R->>D: 校验资源身份和权限
  R-->>E: 协议约定的结果或错误
~~~

Paimon 与 Iceberg 的重命名路径有重叠，共享入口按目录分派。Lance 的创建涉及目录声明和客户端写入数据集，声明成功后仍需验证实际数据。批量创建表版本仍不支持。新增端点需同时检查认证和授权拦截路径，参见[端点清单](../catalog-api-endpoints.md)。

## 核对依据

规范 · [catalog-admin](../../openspec/specs/catalog-admin/spec.md)、[paimon](../../openspec/specs/paimon/spec.md)、[iceberg](../../openspec/specs/iceberg/spec.md)、[lance](../../openspec/specs/lance/spec.md)

实现与测试 · [CatalogRenameController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/web/CatalogRenameController.java)、[LanceNamespaceController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceNamespaceController.java)、[LanceTableController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceTableController.java)、[LanceVersionController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceVersionController.java)

[文档索引](README.md) · 下一篇 [身份认证与令牌生命周期](authentication.md)
