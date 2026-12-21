# Lakehouse Catalog 待规划需求复核与开发验收计划

基于 [dbd55cf](https://github.com/melin/lakehouse-rest-catalog/commit/dbd55cfe6b5f683c3b3daf5e62b0d863fc919d40) 复核 [FRS 台账](../../FRS.md) 的 31 项文档补录。以下是建议范围与预期结果。代码链接指向可复用入口或现有限制，设计链接说明目标。第一批 5 项已进入正式规格，见[复验说明](p2-preview-monitoring.md)。第二批 5 项已进入正式规格，见[第二批复验说明](p2-governance.md)。第 3 至 5 批的 15 项需求已取消。[第六批](#p4) 中 FRS-0119 已通过[双版本验收](p4-flink-lineage.md)，FRS-0154 已取消并拆出四项独立搜索需求，另取消 0060、0061、0172，仅 0059 保留待规划和 0/0。

优先补现有读写链路的正确性与可观测性。三格式指 Paimon、Iceberg、Lance，按各自已有协议能力验证，单一格式通过不能外推。

| 批次 | 建议优先级 | 范围 | 条数 | 顺序与交付条件 |
| --- | --- | --- | ---: | --- |
| 1 | P2 | 预览与可观测性 | 5 | 先固定预览读集，再做裁剪。指标和告警可并行，以可重复的读量、时延和投递记录验收。 |
| 2 | P2 | 血缘、质量和权限 | 5 | 先补视图引用和微批恢复，再扩展画像及规则。属性策略先比较决策差异，通过后才启用。 |
| 6 | P4 | 按需扩展 | 6 | 按客户端、引擎或业务需求分别启动，互不捆绑。通用表引擎依赖注册能力。 |

每项启动时沿用原 ID，在 OpenSpec 补正向、拒绝或降级场景，明确适用格式与版本。实施后按场景保存数据集、命令、版本、预期与实际结果，再同步验收记录及 FRS。仅有设计、模拟结果或相邻功能的报告不能关闭真实环境场景。


## 独立保留的 7 项外部验收

以下前置条件落实后再执行，详见[场景记录](acceptance.md)和[第六批验收](p1-maintenance-acceptance.md)。不将本地结果折算为外部通过。

| 需求 | 仍需取得的证据 |
| --- | --- |
| [FRS-0075](acceptance.md#frs-0075) | S3、Azure、GCS、OSS 专用测试资源下的真实授权、范围限制和到期结果 |
| [FRS-0078](acceptance.md#frs-0078) | 专用桶和角色下受保护表的取票、刷新、直接访问限制与已签发凭据到期记录 |
| [FRS-0130](acceptance.md#frs-0130) | EKS、AKS、自建集群的探活结果和失败状态 |
| [FRS-0134](acceptance.md#frs-0134) | 真实集群提交、执行身份、取消及控制台状态一致性 |
| [FRS-0165](acceptance.md#frs-0165) | ACR 实际推送后按摘要核对 amd64 和 arm64 镜像 |
| [FRS-0166](acceptance.md#frs-0166) | Longhorn RWX 跨节点重新挂载后数据可读及持久性 |
| [FRS-0167](acceptance.md#frs-0167) | 滚动升级期间探针、NodePort 连通性和服务恢复记录 |

## 第1批 · 预览与可观测性（P2）

### FRS-0120

**列投影和历史快照** · [设计来源](../../docs/table-data-preview-design.md) · [TablePreviewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java)

- 复核依据　服务端已有投影、快照参数和分页游标。还需证明实际读列和历史 schema 一致。
- 开发范围　先覆盖 Paimon、Iceberg。控制台选择版本和列，游标绑定表 ID、快照、投影和过滤条件。内部可读策略依赖列，输出仍按当前权限裁剪。
- 验收条件　宽表选两列，核对读取器列清单。新增提交、改名和加列后翻页仍读原版本。换投影重用游标应拒绝，快照清理后返回 404，撤权后不可继续读取。

### FRS-0121

**统计裁剪和超时降级** · [设计来源](../../docs/table-data-preview-design.md) · [TablePreviewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java)

- 复核依据　已有文件、字节和时间预算。文件上限不能证明统计裁剪正确。
- 开发范围　在 0120 固定快照上按分区变换和 Parquet 统计保守跳过文件，保留行级复核。仅在有可靠续读位置时返回截断原因和游标，否则维持超时错误。
- 验收条件　与关闭裁剪的结果逐行比对，覆盖空值、缺统计、跨日和边界值。构造不相交文件验证读取量下降。注入超时后续读无漏行、重复或假空结果。

### FRS-0142

**指标采集与暴露** · [设计来源](../../docs/metrics-design.md) · [TokenIssuanceMetrics.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TokenIssuanceMetrics.java)

- 复核依据　已有令牌局部计数，缺统一抓取契约。
- 开发范围　统一注册 HTTP 请求、业务结果、数据库耗时与缓存命中指标，提供可关闭、受限访问的 Prometheus 端点。先接预览和质量任务。
- 验收条件　启停各启动一次。授权抓取并比对固定请求的成功、失败、缓存命中增量及耗时单位。关闭或未授权时无法读取。

### FRS-0143

**标签基数与运维告警** · [设计来源](../../docs/metrics-design.md)

- 复核依据　设计列出运维目标，需在 0142 上验证时序规模和告警可用性。
- 开发范围　限定路由模板、操作和结果枚举，禁用用户、表名和原始 URL 标签。按秒定义直方图桶，提供看板及错误率、延时告警样例。
- 验收条件　固定路由下替换一万个对象 ID，时序数不随 ID 增长。用固定耗时核对分桶，用模拟序列验证告警触发、恢复和无流量处理。

### FRS-0129

**质量告警** · [设计来源](../../docs/data-quality-design.md) · [CatalogEventPublisher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/CatalogEventPublisher.java)

- 复核依据　可复用目录事件机制，任务状态与质量结论需要不同通知路径。
- 开发范围　按表 ID、规则或任务、事件类型、窗口生成去重键。结果提交后持久化投递任务，先支持一个 webhook，记录重试、失败和恢复。
- 验收条件　同窗重复回写只产生一条逻辑告警，跨窗及不同规则分开。模拟接收方超时后重试携带相同键。区分执行失败、未达标和无数据，通知不含行样本。

## 第2批 · 血缘、质量和权限（P2）

### FRS-0118

**视图原始引用** · [设计来源](../../docs/lineage-design.md) · [LineageExtractor.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)

- 复核依据　Spark 已有表和列提取，展开计划可能丢失原始视图名。
- 开发范围　在展开前记录已解析的视图标识，关联展开后的底表和列边，按运行去重。区分持久视图、临时视图和 CTE，未解析时标明缺失。
- 验收条件　Spark 3.5、4.1 跑嵌套视图、自连接、同名 CTE 和直接读表。核对原始引用、底表和历史快照，隐藏列及不可见对象在两条路径均不出现。

### FRS-0128

**流式幂等与自动对账** · [设计来源](../../docs/data-quality-design.md) · [QualityBatch.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)

- 复核依据　已有批处理提交和对账路径，未建立跨重启的微批身份。
- 开发范围　先做 Spark Structured Streaming 微批。按管道、检查点世代、批次和目标 ID 持久化状态，核对偏移范围与提交凭证。证据不足转人工，禁止自动重写。
- 验收条件　双版本 Spark 分格式注入提交前、提交后回写前故障和检查点恢复。核对目标行、隔离行、逐规则统计各一份。相同键不同偏移拒绝，无可靠提交证据的组合保持禁用。

### FRS-0171

**画像与采样** · [设计来源](../../docs/data-quality-design.md) · [QualityProfileWorker.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityProfileWorker.scala)

- 复核依据　画像已有统计入口，敏感识别采样不能代替质量样本授权。
- 开发范围　默认只存聚合，按快照登记总体、样本量、算法、种子和覆盖率。明细另行授权、脱敏、限量和到期清理，未知总体不推算覆盖率。
- 验收条件　固定种子和快照重复运行，比对样本及覆盖率。验证空表、未知总体、隐藏列、撤权和到期清理，详情、导出与日志均检查。

### FRS-0127

**扩展规则维度** · [设计来源](../../docs/data-quality-design.md) · [QualityRuleContract.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java)

- 复核依据　既有规则契约可扩展，一致性与准确性缺可追溯参照。
- 开发范围　先做跨字段一致性和权威字典比对。快照保存基准版本、键、容差、空值策略和分母。基准不可用与规则不通过分开。
- 验收条件　按固定明细手算通过、失败和未知。覆盖重复基准键、缺失版本、容差临界、空批次和基准更新后重放。不可判定不得算通过或自动丢行。

### FRS-0106

**属性驱动策略分发** · [设计来源](../../docs/row-filter-column-mask-design.md) · [DataPolicyService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/DataPolicyService.java)

- 复核依据　授权、行过滤和标签脱敏可复用，尚需明确属性信任来源及冲突顺序。
- 开发范围　限定服务端主体属性与目录资产属性，先提供匹配解释和影子评估，再灰度执行。拒绝优先，行条件取交集，列取更严格限制，无法比较或必需属性缺失时拒绝。
- 验收条件　三格式验证多策略冲突、属性缺失、撤权和缓存更新。对比预览、引擎与凭据下发决策。不能强制执行的链路拒绝访问，解释仅对授权人可见。

<a id="retired"></a>

## 已取消范围

FRS-0144 至 0153、0155 至 0159 已下线，仅保留编号用于追溯。资产搜索仅覆盖表、字段与标签。Paimon REST 语义视图仍按协议提供。

已发布的 Flyway V15 至 V19 保持不变。六张历史表保留存量数据，应用不再映射或读写这些表。当前实体生成的 DDL 不再包含它们。

<a id="p4"></a>

## 第6批 · 按需扩展（P4）

[三格式功能支持矩阵](format-support-matrix.md)

按 [b0e76ab](https://github.com/melin/lakehouse-rest-catalog/commit/b0e76ab34f986e745c501552bbc647b6a360ede2) 复核。172 项中已完成 159 项，另有 7 项等待外部环境。复核时以下 6 项均有实现缺口，不能仅补验收报告。序号保留初次复核顺序，当前状态以表中决策为准。试验通过只决定是否开发，正式验收仍按各 ID 的 OpenSpec 场景逐项记录。

| 顺序 | 需求 | 优先理由与首个交付物 | 继续开发的条件 |
| ---: | --- | --- | --- |
| 1 | [0119 Flink 血缘](#frs-0119) | 已有真实读写链路，先补齐跨引擎影响分析。交付一条可追溯到列的真实批作业。 | [已通过四组真实表验收](p4-flink-lineage.md)。 |
| 2 | [0154 范围调整](#frs-0154) | 原需求取消，统一资产搜索单独登记。 | [FRS-0173 至 0176](asset-search.md) |
| 3 | [0060 通用表注册](#frs-0060) | 已取消 | 不再排期 |
| 4 | [0061 引擎与控制台](#frs-0061) | 已取消 | 不再排期 |
| 5 | [0059 Lance 批量建版本](#frs-0059) | 涉及多表写入，先交付真实客户端请求样例和事务测试。 | 客户端确实调用 batch-create，且能在同一元数据库提交。 |
| 6 | [0172 Spark 故障诊断](#frs-0172) | 已取消 | 不再排期 |

### FRS-0119

**Flink 血缘采集** · [设计来源](../../docs/lineage-design.md) · [p1-warehouse-acceptance.md](../../docs/frs/p1-warehouse-acceptance.md)

**已完成。** 以 [OpenSpec](../../openspec/specs/lineage/spec.md#requirement-flink-血缘采集) 和[验收记录](p4-flink-lineage.md)为准。版本由最初计划的 1.20.1 调整为 1.20.5，与 2.3.0 分别验证 Paimon、Iceberg。使用显式 SQL 提交入口，流式按确认提交的边界上报。Lance、任意 UDF 内部依赖和全局自动监听未纳入。

### FRS-0154

**已取消。** 移除混合检索与开放格式交换，不再保留为后续交付项。原编号仅用于追溯。

现按 [统一资产搜索规格](../../openspec/specs/asset-search/spec.md) 独立验收 FRS-0173 统一入口、FRS-0174 关键词与相关性、FRS-0175 搜索可见性、FRS-0176 效果统计。沿用现有授权与元数据，不引入外部组件。

### FRS-0060

**已取消 · 通用表注册与格式识别。** 不新增独立文件注册协议。现有 Paimon 表种类、Iceberg 原生注册和 Lance 命名空间继续按各自协议维护，避免同一位置出现两套资产身份和授权入口。 [历史设计](../generic-table-design.md)

### FRS-0061

**已取消 · 通用表引擎与控制台。** 随 0060 取消通用表的 Spark 读取、协议回退与控制台入口。保留三格式已有的引擎接入和管理页面。

### FRS-0059

**批量创建表版本** · [设计来源](../../docs/lance-rest-catalog-design.md) · [LanceVersionApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java)

**现状。** [仓库协议](../../spec/lance-namespace-rest-openapi.yaml) 已规定整批原子创建、已有版本冲突和按请求顺序返回。[LanceVersionService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceVersionService.java) 有单表校验，批量路由不含表 ID，现有回归要求 406。[控制台说明](../console.md) 中的批量写入描述不能作为支持证据。混合声明、删除等操作的 BatchCommitTables 另计。

**开发。** 开关默认关闭。限制批次大小，按请求体解析每个表 ID，先逐表授权，再校验托管版本开关、重复表版本、分支和 manifest 归属及存在性。拒绝跨目录事务。按固定顺序锁定并复核表身份，在同一事务写版本记录，按原顺序返回。事务只覆盖元数据，不清理客户端上传的文件。

**验收。** MySQL、PostgreSQL 分别验证乱序多表成功、末项无权限或冲突、越界 manifest、提交中断和两实例反序争写。失败整批零新增，争写仅一方成功。无请求键时重试按已有版本冲突处理并回读核实。若客户端支持扩展幂等键，按主体和目录隔离，重放前重验权限，同键同摘要返回原结果，异摘要拒绝。不得把响应 transaction_id 当作请求键。

### FRS-0172

**已取消 · Spark 作业故障诊断。** 业务作业的日志归因与恢复由作业平台负责。Catalog 保留自身优化任务状态、运行血缘及审计，不承接外部作业诊断。
