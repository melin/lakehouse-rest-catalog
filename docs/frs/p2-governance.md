# P2 第二批复验与使用说明

基线为 [88af93d](https://github.com/melin/lakehouse-rest-catalog/commit/88af93d)。范围见[第二批计划](backlog-review-plan.md#frs-0118)与[验收台账](acceptance.md)。本地 H2 和文件仓库，未操作云存储或集群。

## 视图血缘

在单次运行详情的 `attributes["lineage.views"]` 中，按类型、名称和引用层次去重。临时视图 outer_v 引用持久视图 saved_v，后者读取表 s。自连接 outer_v 产生 DIRECT 和 NESTED 两条记录，二者 bases 都指向 s。累计图仍只记录物理表边，列来源沿用当次运行快照。普通用户须同时可见持久视图和全部已识别底表，临时视图仅在不受限视角展示。采集依赖分析计划中的 View 节点，不解析原始 SQL，也不补写旧运行。

## 微批恢复

在受管 Spark 作业的 foreachBatch 中调用 `QualityStream.process`，传入固定输入和 `Batch(pipeline, generation, tableId, number, offsets)`。generation 随检查点重新建立而更换，进程重启保留。偏移范围须规范化且可重放。主表和隔离目标均用稳定 ID。相同微批使用相同的单次运行令牌，从受控存储恢复，不写入检查点。

| 中断位置 | 重启行为 |
| --- | --- |
| 申请后、写入前 | 保留原规则和评估时间，重新评估相同输入 |
| 已领取写入权、无回执 | 停止自动写入，人工确认目标状态 |
| 隔离提交后 | 按隔离键验证回执，确认隔离后再处理主表 |
| 主表提交后 | 按主表写入键对应的回执修正结果，不追加数据 |
| 完成后再次提交 | 返回已保存的结果，偏移或隔离目标变化拒绝 |

ledger 目录必须跨执行器持久共享并支持排他建文件。Sink 必须能按写入键核验目标提交，无法提供此能力的组合不得启用。实表测试使用独占表，在追加成功后持久化该次版本，再注入响应丢失。该适配器仅用于验收，不能从共享表最新版本推断某个写入是否成功。主表与隔离表不提供跨表原子事务。

## 画像及规则请求

向 `POST /api/management/v1/catalogs/{catalog}/quality/runs` 的既有请求添加以下字段。Paimon 和 Iceberg 指定 `snapshot:<id>`，Lance 指定 `version:<id>`。缺省全量评估，采样仅限只读巡检。

```json
{"profile":true,"sampling":{"limit":100,"seed":71,"evidence":false}}
```

XXHASH64_V1 按种子与行 JSON 排序，并以行 JSON 打破哈希平局。需要全量计数和排序，适用于同一 schema、相同序列化设置下的固定输入。返回总体、样本量、覆盖率、种子与算法。空表和未知总体不推算覆盖率。采样统计描述样本，不能证明全表唯一性。

开启 evidence 后，`GET .../runs/{id}/samples` 最多返回 20 个失败规则数，不提供行标识、原始值或字段内容。申请及读取校验显式服务管理员和 SELECT，受保护表拒绝。仅在收到结果的副本内存保存最多 100 次运行，5 分钟后不可读，每分钟清理，重启、淘汰和其他副本可能返回 404。重复结果不会延长留存。

发布规则时在原请求增加 dimension、column、expression，以下为片段。整数比较使用绝对差，含容差边界。两种规则仅支持 FLAG，UNKNOWN 计入已评估分母。字典为规则元数据，最多 100 个唯一字符串键，只允许使用可向规则读者公开的参照值。

```json
[
  {"dimension":"CONSISTENCY","column":"paid_cents","action":"FLAG",
   "expression":{"otherColumn":"due_cents","tolerance":1}},
  {"dimension":"ACCURACY","column":"tax_bps","action":"FLAG",
   "expression":{"keyColumn":"region","version":"rates-v1","tolerance":0,
                 "entries":[{"key":"A","value":500}]}}
]
```

缺失版本、空字典或重复键拒绝发布。空值、字典未命中计 UNKNOWN，损坏的参照导致执行错误。参照更新须发布新版本，旧运行按冻结字典计算。

## 属性策略

```yaml
lakehouse:
  rest:
    policy:
      enabled: true
    abac:
      subjects:
        alice:
          region: CN
      rules:
        - table-id: "替换为稳定表ID"
          mode: SHADOW
          attribute: region
          required-value: CN
          row-column: region
          hidden: [email]
```

显式服务管理员通过 `GET /api/management/v1/policies/attributes/explain` 传入 catalog、database、table、principal，查看加入影子规则后的属性判定、命中数和限制。此接口不授予表权限。验证后按表切换 ENFORCE 并统一重启服务副本。属性由部署方维护，客户端不能自行声明。示例要求主体 region 等于 CN，只读 region 为 CN 的行并隐藏 email。多条规则同时生效，属性缺失或冲突拒绝，原有豁免不抵消属性限制。

受管 Spark 在启动时固定 `spark.lakehouse.rest.policy.enforced=true`，关闭故障放行和策略缓存。属性限制响应标为 engine-abac，不写入 Spark 策略缓存。未受管引擎不能使用本机制取得受保护表原始凭据。部署前需自行隔离独立存储权限及已签发的票据。
