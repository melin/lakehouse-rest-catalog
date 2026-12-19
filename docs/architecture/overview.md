# 系统全景

[架构指南](README.md) · [文档首页](../README.md)

用一次订单查询划分职责。目录记录表身份、位置和权限，计算引擎规划查询并读取仓库。控制台预览是服务端按预算读取数据的独立入口。

~~~mermaid
flowchart LR
  U[控制台] --> M[管理与控制台 API]
  S[Spark / Flink] --> R[目录协议入口]
  M --> C[身份、授权与元数据服务]
  R --> C
  C --> D[(MySQL / PostgreSQL)]
  C --> F[存储适配与凭据服务]
  F --> W[(仓库)]
  S -->|按存储权限读写文件| W
  C --> O[事件与任务]
  O --> J[独立执行器]
  J --> W
~~~

## 一次查询经过哪些边界

1. Spark 把本地别名解析成服务端目录。Paimon、Iceberg 用 warehouse，Lance 用 parent。
2. 服务端解析主体并校验资源权限，协议模块返回表元数据。申请存储凭据还要检查存储范围和保护策略。
3. 引擎按格式读取指定快照或版本。SQL 层策略依赖受管执行路径。了解路径的人若另有云端读权限，需在存储侧另行限制。
4. 启用血缘后，执行结果和依赖经独立链路上报。查询成功并不能证明上报已经完成。

## 选择故障入口

目录无法发现先查[协议分派](catalog-protocols.md)，能列出表但读不到文件先查[凭据链路](credential-vending.md)，读到了不同的行再核对[有效策略](data-policy.md)与版本。

## 核对依据

规范 · [catalog](../../openspec/specs/catalog/spec.md)

实现与测试 · [CatalogEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/CatalogEntity.java)、[TableEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/TableEntity.java)、[ManagementCatalogController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ManagementCatalogController.java)

[文档索引](README.md) · 下一篇 [模块与依赖边界](module-architecture.md)
