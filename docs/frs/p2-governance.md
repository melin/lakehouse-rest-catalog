# P2 第二批复验与使用说明

基线为 [88af93d](https://github.com/melin/lakehouse-rest-catalog/commit/88af93d)。范围见[第二批计划](backlog-review-plan.md#frs-0118)与[验收台账](acceptance.md)。本地 H2 和文件仓库，未操作云存储或集群。

## 视图血缘

在单次运行详情的 `attributes["lineage.views"]` 中，按类型、名称和引用层次去重。临时视图 outer_v 引用持久视图 saved_v，后者读取表 s。自连接 outer_v 产生 DIRECT 和 NESTED 两条记录，二者 bases 都指向 s。累计图仍只记录物理表边，列来源沿用当次运行快照。普通用户须同时可见持久视图和全部已识别底表，临时视图仅在不受限视角展示。采集依赖分析计划中的 View 节点，不解析原始 SQL，也不补写旧运行。
