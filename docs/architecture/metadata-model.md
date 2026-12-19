# 元数据模型与版本

[架构指南](README.md) · [文档首页](../README.md)

排查历史读取时，先确定内部表 ID，再确定格式版本。名称可以改变，删除后创建的同名表也可能有新的 ID。

~~~mermaid
erDiagram
  CATALOG ||--o{ DATABASE : contains
  DATABASE ||--o{ TABLE : contains
  TABLE ||--o{ SCHEMA_VERSION : evolves
  TABLE ||--o{ SNAPSHOT : tracks
  TABLE ||--o{ LANCE_VERSION : tracks
  TABLE ||--o{ QUALITY_RUN : inspected
~~~

这是逻辑归属图，各格式只使用适用的记录，删除和保留规则以实际服务与迁移为准。

| 定位信息 | 用途 | 排查时还需要什么 |
| --- | --- | --- |
| prefix、库、表名 | 客户端寻址 | 目录格式、改名历史 |
| 目录 ID、表 ID | 关联治理记录 | 同名重建前后的 ID |
| schema ID | 解释列名、类型及顺序 | 对应快照采用的结构 |
| snapshot 或 version | 固定一次读取 | 元数据指针、实际文件是否仍存在 |

## 一致性边界

关系库事务保护目录内部更新。对象文件与数据库分别提交，排查提交超时应同时查引擎提交引用与目录当前状态。不要仅凭文件存在断言表已提交，也不要直接修改版本指针。

MySQL、PostgreSQL 使用不同的 [Flyway 迁移目录](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/)。H2 快速启动无法证明存量库升级安全。参见[数据模型](../data-model.md)和[双库与并发验收](../frs/p1-coordination-acceptance.md)。

## 核对依据

规范 · [persistence](../../openspec/specs/persistence/spec.md)

实现与测试 · [CatalogEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/CatalogEntity.java)、[DatabaseEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/DatabaseEntity.java)、[TableEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/TableEntity.java)、[TableSchemaVersionEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/TableSchemaVersionEntity.java)、[TableSnapshotEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/TableSnapshotEntity.java)、[LanceTableVersionEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/LanceTableVersionEntity.java)

[文档索引](README.md) · 下一篇 [协议路由与提交模型](catalog-protocols.md)
