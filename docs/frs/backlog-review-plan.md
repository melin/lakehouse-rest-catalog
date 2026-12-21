# Lakehouse Catalog 待规划需求复核与开发验收计划

基于 [dbd55cf](https://github.com/melin/lakehouse-rest-catalog/commit/dbd55cfe6b5f683c3b3daf5e62b0d863fc919d40) 复核 [FRS 台账](../../FRS.md) 的 31 项文档补录。以下是建议范围与预期结果。代码链接指向可复用入口或现有限制，设计链接说明目标。第一批 5 项已进入正式规格，见[复验说明](p2-preview-monitoring.md)。第二批 5 项已进入正式规格，见[第二批复验说明](p2-governance.md)。P3 第一批 8 项已进入正式规格，见[业务语义复验](p3-business.md)。P3 第二批 6 项见[治理复验](p3-governance.md)，第三批 1 项见[指标执行复验](p3-metric.md)。剩余 6 项见[第六批复核](#p4)，保留待规划和 0/0。

优先补现有读写链路的正确性与可观测性，再用一个业务域验证语义能力。P2、P3、P4 仅表示本计划的建议顺序。三格式指 Paimon、Iceberg、Lance，按各自已有协议能力验证，单一格式通过不能外推。

| 批次 | 建议优先级 | 范围 | 条数 | 顺序与交付条件 |
| --- | --- | --- | ---: | --- |
| 1 | P2 | 预览与可观测性 | 5 | 先固定预览读集，再做裁剪。指标和告警可并行，以可重复的读量、时延和投递记录验收。 |
| 2 | P2 | 血缘、质量和权限 | 5 | 先补视图引用和微批恢复，再扩展画像及规则。属性策略先比较决策差异，通过后才启用。 |
| 3 | P3 | 业务定义与评审 | 8 | 以订单域试点，先建身份和绑定，再做定义、版本与审批，最后接检索和工作台。 |
| 4 | P3 | 知识来源与使用反馈 | 6 | 先验证来源撤权和反馈归属，再开放工具和统计。 |
| 5 | P3 | 指标执行试点 | 1 | 第三批完成后即可单独验证，不依赖 MCP 或向量库。保留计划、输入版本、质量结论与结果对照。 |
| 6 | P4 | 按需扩展 | 6 | 按客户端、引擎或业务需求分别启动，互不捆绑。通用表引擎依赖注册能力。 |

每项启动时沿用原 ID，在 OpenSpec 补正向、拒绝或降级场景，明确适用格式与版本。实施后按场景保存数据集、命令、版本、预期与实际结果，再同步验收记录及 FRS。仅有设计、模拟结果或相邻功能的报告不能关闭真实环境场景。

业务语义与 Ontology 共用一套对象 ID、版本、依赖和审批记录。语义层定义计算口径，Ontology 管理业务归属与资产绑定，Manager 使用相同接口做评审和运维。首期不要求部署外部图数据库、向量库或大模型。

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

## 第3批 · 业务定义与评审（P3）

### FRS-0147

**业务域及委派** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　目录权限可复用，域内编辑和发布权需独立定义。
- 开发范围　建立业务域、负责人和 READ、CONTRIBUTE、PUBLISH、MANAGE 委派。支持一项资产归属多域及未归类清单，域授权不授予物理读取权。
- 验收条件　两域三角色验证委派、撤销和未归类资产。仅有域权限的用户不能看到无权访问的物理信息，移除一个域不影响另一域。

### FRS-0149

**三格式资产绑定** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　三个协议的对象身份需统一到业务绑定，不能只存名称。
- 开发范围　在 0147 下以目录、稳定对象 ID 和字段 ID 绑定类、属性和关系。缺可靠身份时挂起并人工确认，禁止按同名自动恢复。
- 验收条件　Paimon、Iceberg、Lance 分别执行改名、删列、同名重建与撤权。可靠身份改名保持绑定，重建标失效，受限字段不出现在反向查询中。

### FRS-0144

**模型和指标定义** · [设计来源](../../docs/semantic-layer-design.md) · [SemanticViewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/SemanticViewService.java)

- 复核依据　已有 Paimon 语义视图服务，跨格式指标仍需统一定义。
- 开发范围　复用 0149，统一实体、维度、指标和关系标识，记录粒度、聚合、时间字段及关联基数。首版只支持受限表达式。
- 验收条件　建立订单与客户模型。合法定义可保存，域内同名、重复标识、错误类型、循环引用和可能重复计数的关联给出具体错误。

### FRS-0145

**引用完整性与版本** · [设计来源](../../docs/semantic-layer-design.md)

- 复核依据　模型引用需要与物理变更、并发编辑同步。
- 开发范围　基于 0144 建依赖索引和乐观锁，区分描述变化与破坏性变更。已发布版本不可覆盖，失效依赖阻止执行。
- 验收条件　两人从同一版本提交，仅一人成功。改描述保留可执行性，删列或不兼容改型标出受影响指标，回看旧版本内容不变。

### FRS-0148

**业务定义和审批** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　术语和指标需要共用版本与评审流程。
- 开发范围　在 0145 上加入术语、别名、规则、证据和生效区间。支持草稿、送审、退回、发布和以新版本回滚，作者与审批人分离。
- 验收条件　验证自审拒绝、别名冲突、区间重叠、定时生效与回滚。按时点只取唯一有效版本，历史审批人和原因可查。

### FRS-0146

**发现与上下文包** · [设计来源](../../docs/semantic-layer-design.md)

- 复核依据　模型搜索需要独立于协议元数据的可见性控制。
- 开发范围　仅检索已生效定义，生成带版本、口径、依赖和来源的结构化上下文。按当前域与物理权限裁剪，描述作为不可信文本。
- 验收条件　同一查询以两种身份比较搜索、详情、缓存与上下文。撤权立即生效，隐藏列不经别名、关系或摘要泄露，描述中的指令不触发操作。

### FRS-0155

**域工作台与关系浏览** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　工作台依赖域授权和已发布关系。
- 开发范围　消费 0147 至 0149 的接口，按域展示负责人、待审和断链清单。分层显示业务关系与物理血缘。
- 验收条件　多域资产按域可下钻，汇总按稳定 ID 去重。验证无权限节点、未归类资产、空状态和待办计数与列表一致。

### FRS-0156

**版本评审与影响分析** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　评审界面需要复用服务端影响分析和审批决策。
- 开发范围　基于 0145、0148 展示过滤、关联、时间窗口、证据及受影响的下游对象，支持带原因退回与重提。
- 验收条件　仅修改一个过滤条件时准确突出差异并列出受影响指标。并发修改后旧评审不得发布，退回原因及新旧版本可追溯。

## 第4批 · 知识来源与使用反馈（P3）

0150、0151 的 API 和复验见[知识来源](p3-business.md#知识来源)。0159、0158、0152、0157 已完成本批约定场景，见[治理与 MCP 验收](p3-governance.md)。下列内容保留原始验收计划。

### FRS-0150

**知识片段与来源** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　目录描述与 Markdown 是候选知识来源，不能直接视为认证口径。
- 开发范围　基于 0147、0149 建立来源、位置、内容摘要和同步代次。完整同步成功才切换，读取时重验来源权限。
- 验收条件　重复导入无重复片段，半途失败仍服务旧代次，成功后删除项消失。旧代次来源撤权后立即隐藏。

### FRS-0151

**知识提升与证据** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　片段与正式定义需要显式转换。
- 开发范围　关联 0150 和 0148，将片段提升为待审草稿，保留来源位置、代次、摘要与操作者。源变化生成复核提示。
- 验收条件　重复提升不重复建稿，重新同步不覆盖审批结果。来源删除后显示证据失效，未授权者不可读原文。

### FRS-0159

**来源运维与受限分析** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　来源维护和内容查看需要分权。
- 开发范围　展示 0150 的最近成功代次、失败原因和授权检查时间，单独控制样例、统计下钻及导出。默认隐藏原文。
- 验收条件　注入同步失败、授权过期和撤权。运维者能定位故障，无法通过样例、下载或缓存读取受限内容，授权导出可审计。

### FRS-0158

**反馈与建议工单** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　反馈必须能关联到实际返回的定义。
- 开发范围　从 0146 记录请求 ID、主体和返回版本。只接受匹配引用，按问题去重，支持指派、关联修订、复验和关闭。
- 验收条件　伪造引用、跨主体请求均拒绝。重复提交只建一单，未复验不能关闭，重开后保留完整历史。

### FRS-0152

**检索与 MCP** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　检索、草稿与反馈需要不同权限。
- 开发范围　先开放 ontology_list_domains、ontology_search、ontology_get_asset_info，再接 ontology_create_page 和 ontology_submit_feedback。取应用和用户权限交集，创建仅限草稿。
- 验收条件　五个工具逐个验证允许、拒绝和撤权。核对链接、数量及分页无越权信息。Agent 不可发布或取得存储凭据，反馈沿用 0158 校验。

### FRS-0157

**健康度分析** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　检索成功无法证明下游实际采用。
- 开发范围　按请求和定义版本关联 0152、0158，分列检索量、回传率、已回传中的引用率及评价分布。跨域总量按请求去重。
- 验收条件　构造 10 次检索、6 次回传、3 次引用，回传率 60%、已回传引用率 50%。重复事件不增量，零回传显示未知，跨域共享请求总计一次。

## 第5批 · 指标执行试点（P3）

### FRS-0153

已完成固定模板试点，见[计算契约与复验](p3-metric.md)。

**受治理的指标执行** · [设计来源](../../docs/unity-ontology-design.md)

- 复核依据　可发现的指标仍缺可验证的执行路径。
- 开发范围　依赖 0146、0148、0149 和受控引擎。首个指标为上海时区上个自然月支付客户数。Iceberg 成功订单多对一关联 Paimon 客户，排除测试客户、空键，按客户去重。Lance 工单仅作上下文。
- 验收条件　左闭右开窗口内 A 两单、B 一单，另加测试、空键和边界数据，期望 2。增加五条工单仍为 2，仅见 A 时为 1。客户键重复、质量证据失效或引擎无法执行策略时仅返回定义与原因，不返回数字。

<a id="p4"></a>

## 第6批 · 按需扩展（P4）

按 [b0e76ab](https://github.com/melin/lakehouse-rest-catalog/commit/b0e76ab34f986e745c501552bbc647b6a360ede2) 复核。172 项中已完成 159 项，另有 7 项等待外部环境。以下 6 项均有实现缺口，不能仅补验收报告。序号表示建议启动顺序，前提不足时继续下一项。试验通过只决定是否开发，正式验收仍按各 ID 的 OpenSpec 场景逐项记录。

| 顺序 | 需求 | 优先理由与首个交付物 | 继续开发的条件 |
| ---: | --- | --- | --- |
| 1 | [0119 Flink 血缘](#frs-0119) | 已有真实读写链路，先补齐跨引擎影响分析。交付一条可追溯到列的真实批作业。 | 从现有 Flink 测试开始，先验证能稳定解析资产身份。 |
| 2 | [0154 混合检索与交换](#frs-0154) | 已有受控检索，先量化业务问法漏召回。交付关键词基线和对照报告。 | 有召回收益才接向量服务。交换单独等待消费方样例。 |
| 3 | [0060 通用表注册](#frs-0060) | 先解决外部文件的归属和授权。交付只读注册接口及格式能力清单。 | 确认首个外部数据集、允许根目录和授权主体。 |
| 4 | [0061 引擎与控制台](#frs-0061) | 让已注册数据可查询。逐格式交付 Spark 读取和控制台入口。 | 对应格式通过 0060，且引擎能执行访问限制。 |
| 5 | [0059 Lance 批量建版本](#frs-0059) | 涉及多表写入，先交付真实客户端请求样例和事务测试。 | 客户端确实调用 batch-create，且能在同一元数据库提交。 |
| 6 | [0172 Spark 故障诊断](#frs-0172) | 尚缺设计和案例。先交付脱敏样本、分类规则与离线回放报告。 | 有可授权读取的业务作业证据及人工核定的原因。 |

### FRS-0119

**Flink 血缘采集** · [设计来源](../../docs/lineage-design.md) · [p1-warehouse-acceptance.md](../../docs/frs/p1-warehouse-acceptance.md)

**现状。** [PaimonFlinkSqlTests.java](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/PaimonFlinkSqlTests.java)、[IcebergFlinkSqlTests.java](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/IcebergFlinkSqlTests.java) 可提供真实输入输出。现有 [LakehouseLineageListener.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LakehouseLineageListener.scala) 依赖 Spark 计划。Flink 侧需独立采集，复用 [LineageService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java) 的 runId 去重和冲突检查。

**开发。** 先在 Flink 1.20.1 上从有界 INSERT SELECT 提取已解析的源表、目标表、投影顺序和别名，写入成功后上报单次运行快照，再适配 2.3.0。无法证明字段对应关系的表达式只记录可信表边和降级原因，资产身份不明时跳过并告警。单独开发流式恢复，以作业、目标和已提交检查点生成稳定运行标识，尝试号只作诊断。Lance、任意 UDF 内部依赖暂不承诺。

**验收。** 两版本各跑 Paimon、Iceberg，保存 SQL、真实输出、上报事件和详情响应。逐列比对重排及别名，随后再写入并核对旧快照不变。验证失败写入无成功边、隐藏列和无权资产不可见、同 ID 同载荷去重、不同载荷返回 409。流式另测提交前失败与提交后丢响应，恢复后每次成功提交只计一次。

### FRS-0154

**开放格式与混合检索** · [设计来源](../../docs/unity-ontology-design.md)

**现状。** [BusinessSearchService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/BusinessSearchService.java) 按用户和应用同时可见的对象版本取交集，按键排序。[BusinessMcpTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessMcpTests.java) 可复验工具边界。现有检索结果不能证明语义召回或外部格式往返保真。

**A · 先做检索评测。** 固定发布版本和身份，至少准备 20 条带期望对象的业务问题，覆盖简称、同义问法、歧义和无答案。以关键词为对照，试验关键词与向量候选合并、按对象版本去重、实时授权后排序分页。先用可替换的 pgvector 适配器，保留其他实现接口。无向量库或超时仍走关键词。

**验收。** 在同一数据、权限和负载下记录有答案问题的 Top-3 命中率、无答案误报和 P95。建议门槛为命中率提升至少 10 个百分点、误报不增且 P95 不超过基线的 1.5 倍。撤权、下架、应用权限收窄和索引滞后时，结果、摘要、计数均不得泄露。未达标保留关键词默认路径。

**B · 独立评审交换。** 获取消费方格式版本与样例后，从 RDF、OWL、Ossie、OKF 中选择一种，先导出授权范围内的术语、指标、关系和来源引用。逐项记录可逆、损失和拒绝字段。回读仅生成待审草稿。验收按 ID、版本、依赖与固定引用比对，未知必填字段、冲突或越权时不得覆盖已发布对象。无样例的格式不声明兼容。

### FRS-0060

**通用表注册与格式识别** · [设计来源](../../docs/generic-table-design.md) · [CatalogFormat.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/CatalogFormat.java)

**现状。** [TableKinds.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/support/TableKinds.java) 的表类型和原生 Lance 接口不能证明已有通用表注册协议。沿用设计 §5.3，服务端保存可选 schema 快照和来源，文件内容由读取引擎验证。

**开发。** 先为外部 Parquet、再为 ORC 实现注册、列举、详情和仅注销元数据。按目录声明可注册格式，校验声明、属性、可选 schema 和规范化 URI，隔离原生表名称及存储路径，记录操作审计。注册不扫描文件，也不写入源目录。Lance 先保留原生入口，通用 Lance 和 Vortex 分别等连接器与本地库验证。

**验收。** 在四种格式上分别记录允许和拒绝结果。测试同名并发、路径重叠、跨租户、编码穿越、符号链接逃逸、内嵌凭据及非法 schema。冲突只保留一个对象，拒绝无残留且不暴露路径。核对注册前后源文件清单和校验和。空目录、混合文件及实际类型漂移交给 0061 验证，元数据页明确标识未经引擎验证的快照。

### FRS-0061

**通用表引擎与控制台** · [设计来源](../../docs/generic-table-design.md)

**现状。** [通用表设计](../generic-table-design.md) 列出目标接口。现有原生格式读写验收不能覆盖按通用表标识加载、撤权和注销。

**开发。** 消费 0060 的能力清单，分别声明可注册、可读和可注销。Spark 先做描述、投影和过滤，控制台显示授权后的列表、详情、schema 来源与注销确认。仅原生对象确实不存在才尝试通用表，拒绝访问时禁止改走路径读取。无法落实行列策略时拒绝读取及下发凭据。禁用建表写入、CTAS、DML 和物理删除。

**验收。** Spark 3.5、4.1 各测 Parquet、ORC、Lance、Vortex，共 8 格。支持项用真实文件对照结果，空目录无 schema 时明确报错，混合格式或冲突 schema 不得返回部分结果。不支持项同时验证页面限制与直接请求拒绝。覆盖读前撤权、同名原生表拒绝、绕过页面写入、注销后重新加载失败，保留审计及源文件校验和。拒绝用例通过只证明边界有效。

### FRS-0059

**批量创建表版本** · [设计来源](../../docs/lance-rest-catalog-design.md) · [LanceVersionApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java)

**现状。** [仓库协议](../../spec/lance-namespace-rest-openapi.yaml) 已规定整批原子创建、已有版本冲突和按请求顺序返回。[LanceVersionService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceVersionService.java) 有单表校验，批量路由不含表 ID，现有回归要求 406。[控制台说明](../console.md) 中的批量写入描述不能作为支持证据。混合声明、删除等操作的 BatchCommitTables 另计。

**开发。** 开关默认关闭。限制批次大小，按请求体解析每个表 ID，先逐表授权，再校验托管版本开关、重复表版本、分支和 manifest 归属及存在性。拒绝跨目录事务。按固定顺序锁定并复核表身份，在同一事务写版本记录，按原顺序返回。事务只覆盖元数据，不清理客户端上传的文件。

**验收。** MySQL、PostgreSQL 分别验证乱序多表成功、末项无权限或冲突、越界 manifest、提交中断和两实例反序争写。失败整批零新增，争写仅一方成功。无请求键时重试按已有版本冲突处理并回读核实。若客户端支持扩展幂等键，按主体和目录隔离，重放前重验权限，同键同摘要返回原结果，异摘要拒绝。不得把响应 transaction_id 当作请求键。

### FRS-0172

**Spark 作业故障诊断** · [设计来源](../../docs/README.md) · [OptimizerJob.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/submit/OptimizerJob.java)

**现状。** [文档索引](../README.md) 所指的 job-self-healing-design.md 缺失。优化任务的提交状态无法直接解释 Spark 业务作业失败。

**开发。** 先定义只读事件，关联运行、应用、尝试、阶段、时间和脱敏证据引用。对资源不足、依赖缺失、数据错误建立可解释规则，返回原因、证据和人工确认入口。证据冲突或不足返回未知。采集前过滤令牌、连接串和数据样本，查看时按作业权限复核。排除自动重试、扩容和改写 SQL。

**验收。** 每类用已核定案例回放，另测缺日志、相互矛盾、乱序重复和多次尝试。逐例核对归因和证据归属。撤权后不得查看详情，响应与审计无敏感原文，人工更正记录操作者、时间及原因。回放期间提交、重启和资源变更调用均为零。
