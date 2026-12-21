# Lakehouse Catalog 业务本体与知识治理设计

2026-12-17 · 目标设计。已交付的业务域及评审范围见[业务语义工作台](frs/p3-business.md)。覆盖 Paimon、Iceberg、Lance。开源实现对照固定在 Unity Catalog ontology 分支的 [b71d00c](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf)。

## 1. 决策与价值

建议由 Catalog 管理业务定义、关系、证据、资产绑定、版本与授权。控制台、BI 和不同 Agent 通过同一个检索服务获取可引用的定义。计算仍在受治理的查询引擎执行。第一期先解决“哪个口径有效、由谁确认、对应哪些表和列、我能看什么”。验收可完全使用人工录入和目录元数据，无需外部模型、图数据库或问答服务。

产品负责人应先选定一个争议频繁、能找到责任人的指标。试点选“支付客户数”。没有业务负责人审核、没有来源和生效期的定义只能作为候选证据。若需求只有按名称查表，继续使用目录搜索即可。

## 2. 阅读 Databricks 产品和开源分支时要区分的边界

[Unity Ontology 产品介绍](https://www.databricks.com/blog/introducing-unity-ontology-open-governed-context-layer-enterprise-ai) 将业务知识放进目录授权体系，通过管理 API 和 MCP 让不同应用查找、引用并反馈。[Ontology Manager 产品介绍](https://www.databricks.com/blog/introducing-ontology-manager-control-plane-your-enterprise-ontology) 描述了管理界面、领域委派、使用健康度、改进建议和外部知识接入。Manager 已宣布 GA，但文章中列入后续规划的功能不能据此视为全部可用。

| 能力 | 产品与开源分支观察 | Lakehouse Catalog 决策 |
| --- | --- | --- |
| 领域 | Manager 有领域和子领域、未归类知识。分支领域为扁平结构，以标签键关联资产，支持从 schema 继承 | 一期扁平领域、多对多资产绑定。标签只能推荐归类，不赋权 |
| 权威定义 | Page 承载受审业务定义。分支有普通页和类、属性、关系三种结构化页，可表达基数和物理映射 | 普通页覆盖术语与规则，结构化页可校验。指标另设受约束的结构化定义 |
| 采集知识 | Snippet 保留来源，开源同步支持来源替换、人工提升草稿 | 先采目录注释和术语表，采用分代同步，原始片段与正式定义独立 |
| Agent | 分支提供查询、资产详情、领域列表、草稿和反馈五个工具。关键词排序区分标题与正文；反馈写日志 | 先只读 MCP，再支持草稿与持久化的最小反馈事件 |
| 健康度 | Manager 展示知识被使用和引用的情况，提供治理建议。分支的反馈日志不足以复现产品分析能力 | 自建可验证的引用统计、失效绑定和缺口工单，禁止自动扩大授权 |
| 开放交换 | 产品文章展望开放格式、图形编辑和动作。分支已提供 RDF/OWL 导入和 Turtle 导出，Ossie、OKF 在分支说明中仍为计划 | 先做版本化 JSON 契约，再按客户交换需求引入适配器。导入不等于推理或无损往返 |

源码核对入口如下。此处为静态阅读，未运行上游测试。

- [领域、页面和片段的使用说明](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/docs/usage/ontology.md)与 [DomainService](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/service/DomainService.java)。
- [页面生命周期](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/service/knowledge/PageService.java)、[同步存储](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/persist/knowledge/SyncRepository.java)和 [RDF 连接器](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ai/knowledge/src/unitycatalog/knowledge/connectors/rdf.py)。
- [关键词排序](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/service/knowledge/KeywordRanker.java)、[工具定义](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/mcp/OntologyTools.java)、[访问与反馈实现](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/mcp/ServerKnowledgeAccess.java)及[授权测试](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/test/java/io/unitycatalog/server/mcp/OntologyMcpAuthorizationTest.java)。
- [模型推导示例](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ai/knowledge/src/unitycatalog/knowledge/generators/derive_ontology.py)使用名称、主外键等启发式规则。相关结果需要复核，不能直接当成合法关联路径。

## 3. 示例：上月华东支付客户数

固定模板试点已落地，见[受治理的支付客户数](frs/p3-metric.md)。当前区域限制来自客户表的行策略，未接入独立区域字典。

运营按订单数报 3，财务按客户数报 2。业务人员先在交易域建立“客户”“订单”“订单所属客户”，再把“支付客户数”作为独立定义发布。业务人员可从术语跳到口径、来源和允许访问的字段，Agent 使用同一版本。

| 资产示例 | 业务含义 | 使用约束 |
| --- | --- | --- |
| Iceberg orders | 订单、支付时间、客户标识、支付状态 | 按支付时间确定月份；订单指向客户为多对一 |
| Paimon customers | 客户主数据、测试标志、所在区域 | 示例采用统计时点的客户属性。要求客户键唯一，历史归属另需有效期维表 |
| Lance support_cases | 与客户关联的客服记录 | 可用于后续解释。在授权允许时单独查阅，不参与人数聚合 |

试点采用上海时区、上一个自然月左闭右开、支付成功、排除测试账号、按非空客户键去重，区域按经批准的区域字典过滤。退款是否追溯必须明示，本版本不追溯。假设一位客户支付两次、另一位支付一次，另有测试客户一笔、同一客户五条客服记录。预期人数为 2。区域行策略只允许看到第一位客户的用户得到 1。若去重键不可用，禁止以订单行数代替。

1. 控制台搜索“付费人数”。别名对应多个口径时返回领域、适用范围和生效期，请调用方选择。禁止让相似度决定财务口径。
2. 读取已发布指标版本、依赖关系和证据，逐一校验业务域、表列、数据策略与版本有效性。搜索结果不返回受限资产的名称或总数。
3. 一期返回定义和授权范围内的资产引用，不生成数字。后续计算接口只接收结构化参数，由服务端将批准的表达式编译成受控计划。执行器必须以当前用户身份读取各表。若受保护的跨格式读取不可用，则仅返回定义及不可执行原因。
4. 记录指标版本、各输入独立快照或版本、策略版本、计算时区、执行 ID。跨表快照不保证全局事务一致，要求统一截止时点时需数据生产方提供批次清单。
5. 财务提出“排除当月全额退款”。新草稿显示影响的报表、依赖和样例差异，经审批后按生效期发布。旧报告仍引用原版本，读取历史内容仍校验当前权限。

## 4. 接入现有架构

| 现有能力 | 拟复用或补齐 |
| --- | --- |
| [SemanticViewService](../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/SemanticViewService.java) | 当前按 format 和 content 保存协议定义。保持协议不变，提供显式映射，不把格式未知的内容转成可执行指标 |
| [GovernanceSchemaService](../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/GovernanceSchemaService.java) | 调用前完成授权，复用三种格式的列视图。另补充原生字段标识、schema 指纹和演进事件 |
| AuthorizationService、DataPolicyService、ColumnTagService | 复用主体解析、表列授权和分类信号。新增域级权限及衍生知识访问校验 |
| LineageService、质量运行、SideEffectOutbox | 血缘提供影响分析，质量结果提供键约束证据。扩展事务事件驱动索引刷新，三者均不能自行批准业务定义 |

建议先作为现有服务内部功能开发。core 放业务对象、授权和读写接口，server 放管理 API、MCP 适配、异步任务与搜索，协议模块只实现格式能力。控制台新增“业务知识”入口，在三种表详情页共用“关联业务定义”。不新增三套协议接口，不让 core 依赖具体协议实现。

```mermaid
flowchart LR
  UI[控制台 / BI] --> API[管理与检索 API]
  Agent[Agent] --> MCP[MCP]
  MCP --> S[知识服务]
  API --> S
  S --> Auth[领域授权 + 资产与来源授权]
  S --> DB[(MySQL / PostgreSQL)]
  S --> Schema[三格式 Schema 适配]
  DB --> Outbox[事务事件]
  Outbox --> Index[检索索引]
  S --> Index
  S -.批准的结构化计划.-> Engine[受治理的执行引擎]
```

## 5. 模型、发布与同步

| 建议表 | 主要字段与约束 |
| --- | --- |
| ontology_domain / domain_grant | 域 ID、唯一编码、负责人、主体和权限。使用现有主体标识，标签不能代替授权 |
| ontology_page / page_version | 稳定 ID、域、类型、规范名称、当前发布版本、revision。版本保存正文、别名、结构化定义、审批人、生效时间与内容哈希。域内规范名唯一，别名允许歧义 |
| ontology_relation | 源和目标的版本、关系类型、方向、键对、基数、有效期。概念关系可以无物理键，执行关联必须显式指定 |
| ontology_binding | 版本、用途、catalogId、tableId、原生字段 ID 或字段路径、类型、schema 指纹及状态。禁止按同名自动换绑 |
| ontology_source / sync_run / snippet | 来源、同步代次、外部 ID、内容哈希、来源 ACL 引用、更新时间和过期时间。唯一键包含来源和代次 |
| ontology_evidence | 页面版本与来源片段、质量运行或血缘运行之间的引用，以及来源版本和授权依赖 |
| ontology_feedback | 请求 ID、实际引用的版本、结果、反馈原因和时间。按请求与引用去重，默认不保存原问题、SQL 和原始数据 |

**发布事务**。草稿提交后进入审核。审批人检查依赖、环路、列类型、归属、基数、敏感内容和样例。使用 If-Match 比较 revision，冲突返回 409。事务内写入不可变版本、已发布指针、审计与 outbox。回滚生成新版本。草稿编辑不改变线上版本，禁止同一口径存在重叠生效区间。下线保留历史证据，依赖方收到失效事件。

**资产演进**。表改名通过稳定 ID 跟随。删除或同名重建标为 BROKEN。字段能可靠按原生 ID 识别时校验兼容性，否则改名或类型变化进入 REVIEW_REQUIRED。Lance 等外部元数据可能在目录之外变化，使用发布时、执行前和周期性复核。无法验证时不提供可执行映射。

**同步**。每次先写候选代次，校验完成后事务切换活动指针。失败保留上次成功代次，但来源撤权或过期立即阻断。提升片段时保留证据关系，后续同步不能覆盖人工发布版本。外部内容作为不可信文本处理，不能调用工具、自动发布或改变授权。

## 6. 安全、检索与接口

领域权限建议分 READ、CONTRIBUTE、PUBLISH、MANAGE。角色与数据权限独立。人工编写且已审定可独立公开的正文按域读取，受限资产链接逐条过滤。由表、列或文档自动派生的内容要求全部来源仍可访问；无法判断时隐藏整段，包括标题、别名与摘要。域管理员不能绕过源表权限。发布前禁止把受限数据复制进普通正文。

一期用关系库倒排词项、中文别名与分词，按规范名、别名、描述、正文排序。已发布的有效定义优先，片段明确标为证据。先按授权范围检索，再实时复核候选，过滤后分页补齐。审计日志、缓存、图节点、结果计数、补全和向量搜索使用同一权限规则。撤权后立即拒绝，不能依赖异步删索引。可选 SearchProvider 扩展 pgvector 或 Elasticsearch；向量库只产生候选。

| 拟议 API，统一前缀 /api/management/v1/ontology | 语义 |
| --- | --- |
| GET /domains，POST /domains | 列出可见域，受权创建 |
| POST /pages，PUT /pages/{id}/draft | 创建或修订草稿，支持版本条件 |
| POST /pages/{id}/validate，POST /pages/{id}/publish | 返回错误和影响范围，审批通过后发布 |
| POST /search，GET /pages/{id}/versions/{version} | 查询与读取具体版本，返回证据、适用范围和可见链接 |
| GET /assets/{tableId}/pages | 从物理表反查定义，复用三格式详情面板 |
| POST /sources/{id}/sync，POST /snippets/{id}/promote | 幂等同步，把选中证据转成草稿 |
| POST /feedback | 仅接受本次授权查询曾返回的引用 ID |

MCP 使用独立的 /api/mcp/ontology 入口，转调同一应用服务。先提供 ontology_list_domains、ontology_search、ontology_get_asset_info，再开放 ontology_create_page 和 ontology_submit_feedback。派生调用保留用户与应用两种身份，取权限交集。禁止发送存储临时凭据、源文件路径或任意 SQL。写操作只提交草稿，审批不暴露给 Agent。

指标计划只允许批准的聚合、维度、时间列、谓词、去重键和关联路径。第一版仅支持单表或沿多对一关系关联。多对多、键不唯一、权限不完整、失效绑定、受保护列的等值或去重语义不可保证时拒绝执行。质量检查必须匹配待执行输入版本，否则需重新验证。对话服务与查询引擎可以独立部署，Catalog 不持有通用高权限查询身份。

## 7. Ontology Manager 的产品分析与控制台设计

### 7.1 管理者要做哪些决定

[Databricks 对 Ontology Manager 的说明](https://www.databricks.com/blog/introducing-ontology-manager-control-plane-your-enterprise-ontology)把按域浏览、知识维护、使用分析、改进建议和知识源管理放到一起。值得借鉴的是让业务负责人从一次答错追到具体定义和来源，再验证修订效果。文章将基于问题集的漂移检测列为后续方向。下文的页面、指标公式和工单规则是 Lakehouse Catalog 的建议设计，未假设可以复用 Databricks 内部分析服务。

| 控制台入口 | 使用者与问题 | 页面内容与可执行操作 |
| --- | --- | --- |
| 域工作台 | 域负责人今天先处理什么 | 默认展示我负责的域、待审草稿、失效绑定、未分派问题和近 28 天引用趋势。点任一数字进入保留筛选条件的列表 |
| 知识浏览 | 分析师该用哪个口径 | 左侧按领域、类型、状态过滤，中间切换列表和关系图，右侧显示定义、版本、证据、适用范围和表列绑定。图默认一跳，逐次展开，关系标明方向与基数 |
| 评审中心 | 审核人如何判断一次修改 | 并排比较草稿和已发布版本，突出过滤条件、时间窗口、关联键和受影响资产。可申请补充证据、退回、发布或定时生效 |
| 健康分析 | 运营人员如何判断知识是否有用 | 按时间、域、应用、知识类型和版本查看检索与引用差异、负反馈、过期证据和高频片段。支持下钻至脱敏样例与精确版本 |
| 改进建议 | 哪些问题值得业务人员介入 | 展示建议原因、证据、去重后的受影响请求数、负责人、处理状态。可合并、指派、暂缓、驳回或建草稿 |
| 来源管理 | 平台人员如何判断同步是否可靠 | 显示连接器、最近成功时间、活动代次、增删量、授权更新时间、错误类别和重试入口。来源凭据只展示引用名 |

从数据表进入时自动定位当前表 ID，展示关联定义及失效原因。从域工作台进入时默认按业务概念导航，保留跨目录关系。一个交易域可同时包含 Paimon、Iceberg、Lance 资产。物理血缘表示数据加工依赖，业务关系表示业务含义，两者在图上分层展示，禁止把血缘边自动当成可执行的关联条件。

### 7.2 健康度如何计算

先区分采集边界。仅接入 MCP 检索时，目录能确认返回过什么，无法知道应用是否最终采用。接入方需回传可校验的引用和回答完成事件，才展示引用指标。未上报显示“未知”。没有接入全量问答埋点时，不展示全企业会话覆盖率。

以一次业务问题的 request_id 为单位，工具重试沿用同一 ID。一次会话可有多个问题。按业务时区、问题开始日分组，默认对比最近两个完整的 28 天窗口。按域分析时同一问题在每个相关域计一次，全局按请求重新去重。分母为零时显示“无样本”。

| 指标 | 口径 | 如何使用 |
| --- | --- | --- |
| 有效检索命中率 | 至少返回一条可见结果的成功检索请求数 ÷ 成功检索请求数 | 区分可用结果、空结果和系统错误。超时单列，避免把服务故障派给业务人员 |
| 权威定义命中率 | 命中有效已发布定义的请求数 ÷ 成功检索请求数 | 仅有片段时仍存在正式定义缺口 |
| 回传覆盖率 | 已收到回答完成事件的命中请求数 ÷ 命中请求数 | 判断引用分析是否存在采样偏差。完成事件必须显式报告引用列表，允许空列表 |
| 命中后引用率 | 至少引用一条本次返回结果的请求数 ÷ 已回传完成事件的命中请求数 | 低值时抽查排序、定义歧义、证据时效和接入方引用行为 |
| 引用后负反馈率 | 最终评价为负的引用请求数 ÷ 有明确评价的引用请求数 | 同时给出评价样本量与反馈覆盖率。未评价不视为正确 |
| 绑定失效率 | 含 BROKEN 或 REVIEW_REQUIRED 绑定的当前发布页数 ÷ 有资产绑定的当前发布页数 | 定位表重建、字段演进或不兼容类型造成的影响 |

**计算样例**。某域有 100 次成功检索，80 次有结果，60 次有权威定义，命中后有 64 次回传完成事件，其中 48 次引用。命中率为 80%，权威定义命中率为 60%，回传覆盖率为 80%，命中后引用率为 75%。另有 16 次命中缺少回传，不能算入“未引用”。引用率衡量采用程度，正确性需要标准问题和人工评价验证。

### 7.3 从异常信号到治理工单

| 观察结果 | 先验证什么 | 处理动作 |
| --- | --- | --- |
| 支付客户数没有命中 | 检索是否成功，来源是否过期，现有术语是否缺少“付费人数”别名 | 已有定义则补别名，否则为交易域创建缺口工单 |
| 命中了两个口径但未引用 | 接入方是否回传，适用组织、日期和退款规则能否区分 | 标明差异并要求澄清，避免无条件合并定义 |
| 引用权威页后仍答错 | 对照问题、页面版本、执行计划与结果，区分定义错误和执行器错误 | 定义错误走评审，执行错误转引擎团队，并加入回归样例 |
| 片段长期被频繁引用 | 检查来源授权、时效、责任人及与已发布定义的冲突 | 提升为草稿并关联证据。来源更新只触发复审 |
| 有权威资产但当前用户不可访问 | 仅在授权管理员视图核实策略是否符合业务范围 | 进入现有权限申请流程，不自动授权，不向提问者披露受限资产 |
| 绑定失效 | 判断物理对象是否被重建、列是否兼容、受哪些口径依赖 | 暂停受影响的执行映射，人工重绑、重跑样例后恢复 |

首次可按“执行被阻断优先，其次按受影响请求数和等待时长”排序。按领域、问题类型、目标对象或规范化术语合并重复建议。负责人接受建议只生成待办或草稿。发布后进入待验证状态，标准问题通过且未产生新的权限泄露后才能关闭。驳回需记录原因和再检查日期。不同建议涉及的相同请求不得累加为总体收益。

### 7.4 事件、接口与权限

- 目录记录检索完成、返回内容 ID 与版本、请求和应用标识、域、时间、耗时和结果类别。接入方回传回答完成、引用 ID 集合以及可选评价。服务端校验请求归属、调用主体和返回集合，拒绝伪造或跨请求引用。
- 增加 ontology_usage_event、ontology_daily_stat、ontology_issue 三组存储。事件用应用 ID 和事件 ID 幂等写入，统计按事件时间聚合并可重算。跨日统计按原始去重键计算，禁止直接平均每天的百分比。工单记录关联证据、状态、处理人、修订版本和验证结论。
- 在第 6 节前缀下增加 GET /health、GET /insights、POST /insights/{id}/assign、POST /insights/{id}/resolve 和 POST /usage/answers。状态修改检查权限与版本，写入审计。业务读取与分析权限分开，可设域级 ANALYZE。趋势图与导出使用同一授权过滤。
- 默认只保留脱敏标识、受控原因码和知识引用。问题样本需单独授权、脱敏和设置保留期。低样本分组隐藏明细，撤权后重新校验历史下钻权限。治理人员看到的访问问题不能通过普通搜索、联想或计数反推。

### 7.5 交付顺序与验证

P0 先交付域工作台、知识列表、绑定详情和版本差异。P1 接入关系图、检索事件、引用回传、来源状态和人工工单。P2 再加入图上影响分析、错误归因与修订前后评测。只有接入方具备可靠反馈后才评估自动推荐。

验收至少覆盖五种情况。重复回调不重复计数；缺少完成事件显示未知；同一问题跨两个域时全局只计一次；隐藏列和受限资产不出现在关系图、下钻或导出；“支付客户数”口径修订后，旧报告能追溯旧版本，新问题使用生效版本，标准问题集能识别误用退款规则。

## 8. 分期与验收

| 阶段 | 交付内容 | 放行条件 |
| --- | --- | --- |
| P0 基础治理 | 交易域、页面版本、审批、三格式表列绑定、证据、双向查询、关键词检索、控制台 | 两个不同权限的用户看到不同链接；草稿隔离；并发修改仅一个成功；三格式改名和同名重建验收；MySQL、PostgreSQL 升级与回归 |
| P1 可消费知识 | 关系图、目录与 Markdown 同步、证据提升、只读 MCP、反馈、失效告警、Git 导入差异预览 | 同步中断不丢旧知识；撤权后缓存、搜索、图和 MCP 均无泄露；一次错误口径可追溯并修订 |
| P2 指标执行 | 受限指标 DSL、受治理执行器、版本化回执、质量门槛、影响分析 | 使用真实三格式表复核上述 2 人与 1 人结果，客服一对多不放大结果；缺权限、键不唯一和版本失效全部拒绝 |
| P3 按需求选配 | RDF/OWL 交换、Ossie 或 OKF 适配、混合检索、知识缺口建议 | 有明确上下游再立项；交换报告未映射字段；用同一权限样本比较检索命中率和成本 |

建议先以 20 个真实业务问题建评测集，记录正确口径、违规答案和应拒答条件。每轮跟踪权威定义 Top-3 命中率、可追溯引用比例、失效绑定数、业务纠错周期和越权条数。越权必须为零。引用次数仅反映使用情况，不作为自动认证依据。
