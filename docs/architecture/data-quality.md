# 数据质量运行与写入恢复

[架构指南](README.md) · [文档首页](../README.md)

以运行 ID 关联规则快照、固定评估时间、输入引用和最终回写。写入批次与只读巡检共用规则语义，但只有写入路径产生数据提交。

~~~mermaid
sequenceDiagram
  participant D as 调用方
  participant C as Catalog
  participant E as Spark 执行器
  participant W as 数据仓库
  D->>C: 申请运行
  C->>C: 固定表 ID、规则版本、输入与评估时刻
  C-->>E: 执行上下文和单次回写授权
  E->>E: 逐规则统计并按行合并处置
  opt 写入且未触发阻断
    E->>W: 分别提交主表和隔离表
    W-->>E: 各自的版本引用
  end
  E->>C: 回写结果与提交凭证
  C->>C: 校验、幂等保存和可选告警登记
~~~

## 如何读一次运行

| 问题 | 判据 |
| --- | --- |
| 任务是否完成 | 执行状态。异常与规则失败分开 |
| 数据是否达标 | 分别统计通过、失败、未知与不适用。空批次为 NO_DATA |
| 写了多少行 | 同一输入行可违反多条规则，批次违规行只计一次 |
| 写到了哪里 | 先检查 FAIL 阈值，再按隔离、DROP、保留顺序处理。FLAG 记录违规并保留 |
| 是否可以重试 | 同一结果允许重放。提交不明时先找版本证据，禁止直接重复写入 |

完整性、有效性、批内唯一性、时效性、整数跨字段一致性和小字典准确性分别按规则计算。后两者只支持 FLAG。巡检固定 Paimon 或 Iceberg 快照与 Lance 版本。异步任务需要配置可信派发端。主表与隔离表分别对账，结果回写超时也可能发生在数据已提交之后。

参见[三格式实表与恢复验收](../frs/p1-quality-acceptance.md)和[告警投递](../integration/monitoring.md)。

`QualityStream.process` 在 foreachBatch 中为主表和隔离目标分别检查提交凭证。只读巡检可选择固定种子采样，原始字段不进入样本明细。参见[微批与采样契约](../frs/p2-governance.md)。

## 核对依据

规范 · [data-quality](../../openspec/specs/data-quality/spec.md)

实现与测试 · [QualityRuleContract.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java)、[QualityRunController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)、[QualityBatch.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)、[QualityProfileWorker.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityProfileWorker.scala)、[QualityResultChecks.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityResultChecks.java)

[文档索引](README.md) · 下一篇 [运行血缘与资产图](lineage.md)
