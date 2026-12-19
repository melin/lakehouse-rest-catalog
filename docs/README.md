# docs/ 索引

[功能需求台账（FRS）](../FRS.md) · 按编号查看需求、验收场景和核对记录。

查现行行为与验收场景请先看模块规范。设计文档中的目标方案、原型和待办仅供设计参考。

根 [`README.md`](../README.md) 讲怎么构建、怎么跑、配置项与实现边界；这份索引回答的是
「要改一处东西，先读哪份」。改代码前的规则与陷阱另有一份
[`AGENTS.md`](../AGENTS.md) §3（面向「动手改」，本表面向「先理解」）。

[Git 原子提交规范](git-commit-convention.md) · 提交拆分、中文标题、暂存检查与可选 Hooks。

## 从哪里开始

| 目标 | 推荐阅读顺序 |
| --- | --- |
| 理解服务内部实现 | [架构指南](architecture/README.md) → [系统全景](architecture/overview.md) → [模块依赖](architecture/module-architecture.md) → [元数据模型](architecture/metadata-model.md) |
| 第一次连接目录 | [接入指南与版本矩阵](integration/README.md) → [本地启动](integration/quick-start.md) → [登记测试目录](integration/rest-api.md) → [Spark](integration/spark.md) 或 [Flink](integration/flink.md) |
| 接入指定表格式 | [Paimon 主键更新](integration/paimon.md) · [Iceberg 快照](integration/iceberg.md) · [Lance Namespace](integration/lance.md) |
| 排查数据访问 | [身份认证](architecture/authentication.md) → [资源授权](architecture/authorization.md) → [行列策略](architecture/data-policy.md) → [存储凭据](integration/object-storage.md) |
| 追溯一次写入 | [质量运行](architecture/data-quality.md) → [运行血缘](architecture/lineage.md) → [事件投递](architecture/event-framework.md) |
| 部署与维护 | [Kubernetes](integration/kubernetes.md) · [监控告警](integration/monitoring.md) · [多实例恢复](architecture/high-availability.md) · [故障定位](integration/troubleshooting.md) |

## 现行行为规范

| 模块 | 适用范围 | 技术文档 |
| --- | --- | --- |
| [多格式目录](../openspec/specs/catalog/spec.md) | 按目录格式路由请求，约束注册、重命名和物理数据的关系。 | [catalog-api-endpoints.md](catalog-api-endpoints.md) |
| [认证与授权](../openspec/specs/authorization/spec.md) | 约束访问令牌、角色授权及资源范围。以下授权场景假定已开启鉴权且调用者为普通主体。 | [authorization.md](authorization.md) |
| [存储凭据下发](../openspec/specs/credential-vending/spec.md) | 区分存储凭据、主体令牌和服务端凭据缓存的作用范围。 | [credential-vending-design.md](credential-vending-design.md) |
| [行过滤与列脱敏](../openspec/specs/data-policy/spec.md) | 约束服务端策略解析和启用扩展的 Spark 查询。引擎实际覆盖范围按连接器验证。 | [row-filter-column-mask-design.md](row-filter-column-mask-design.md) |
| [数据质量](../openspec/specs/data-quality/spec.md) | 覆盖规则发布、批次统计、运行申请和结果回写。自动巡检依赖已配置的派发服务。 | [data-quality-design.md](data-quality-design.md) |
| [表与列血缘](../openspec/specs/lineage/spec.md) | 区分单次运行快照与跨运行累计关系。 | [lineage-design.md](lineage-design.md) |
| [敏感数据识别](../openspec/specs/sensitive-data/spec.md) | 描述识别结论、人工决策和标签生命周期。 | [sensitive-data-design.md](sensitive-data-design.md) |
| [表存储优化](../openspec/specs/table-optimization/spec.md) | 约束目录默认值、表级覆盖和优化作业的重试行为。 | [table-optimization.md](table-optimization.md) |
| [执行集群](../openspec/specs/execution-cluster/spec.md) | 管理每个 Catalog 的执行集群和敏感连接配置。 | [catalog-execution-cluster-design.md](catalog-execution-cluster-design.md) |

## 文档分工

| 文档 | 读它的时机 |
| --- | --- |
| [`catalog-api-endpoints.md`](catalog-api-endpoints.md) | 按目录格式路由请求，约束注册、重命名和物理数据的关系。 |
| [`management-api-overview.md`](management-api-overview.md) | 要读 Management API——Paimon 官方权限端点与服务端扩展端点各落在哪几个控制器上、几处容易读错的语义 |
| [`management-api-contract.md`](management-api-contract.md) | **存档**：由已移除的 Polaris 管理规格生成的字段与权限枚举（catalog role、64 项 privilege 已不存在）；当前契约看上一行与 [`authorization.md`](authorization.md) |
| [`data-model.md`](data-model.md) | 要改实体或看表结构——37 张表的划分、摘要列与审计列的设计理由、实体与仓储分在哪两个模块 |
| [`spark-sql-reference.md`](spark-sql-reference.md) | 要用 SQL 管理主体与授权——语句级参考，含完整示例 |
| [`spark-sql-extension.md`](spark-sql-extension.md) | 要改这个 Spark 扩展——语法扩展的做法、两个必须知道的约束、测试分层 |
| [`spark-paimon-rest-e2e.md`](spark-paimon-rest-e2e.md) | 要让 Spark 通过本服务端建 Paimon 表——连接配置、可执行的 SQL、报错对照表 |
| [`spark-iceberg-rest-e2e.md`](spark-iceberg-rest-e2e.md) | 要让 Spark 通过本服务端建 Iceberg 表——`spark.sql.catalog.*` 配置、可执行的 SQL、与 Paimon 那套的差异对照 |
| [`spark-lance-rest-e2e.md`](spark-lance-rest-e2e.md) | 要让 Spark 通过本服务端读写 Lance 表——`impl=rest` 的七个配置项、能跑哪些语句（含 `OPTIMIZE` / `VACUUM`）、**哪里跑不了**（这一面无服务端建表、无 `DROP TABLE`）、manifest 容器格式与两侧的版本账。**Spark 3.5 与 4.1 各实测一遍**（connector 0.8.0，两个 bundle 构件分属 `3.5_2.12` / `4.1_2.13`），类路径两个坑的形态两版一致 |
| [`flink-rest-catalog.md`](flink-rest-catalog.md) | 要让 Flink SQL 读写 Paimon / Iceberg——两个版本模块的划分、两套 catalog 选项（`metastore=rest` vs `catalog-type=rest`）、实测结论（含主键更新要配 `sequence.field`）、缺 Hadoop / connector / `add-opens` 的报错对照 |
| [`engine-token-refresh-design.md`](engine-token-refresh-design.md) | 排查「作业跑了一小时开始 401」「血缘图后半段没有边」，或要设计引擎侧令牌续期——**已实现（P0-1…P2 全部落地）**：服务端令牌交换、引擎侧 `lakehouse-rest-engine-auth`（`token.provider=oauth2`）、治理通道的 `TokenSource`、Iceberg 只加 `scope` 配置、控制台片段与开关、`max-session` 与「过期 / 无效」归因；验收的唯一有效办法是把 TTL 调到 90 秒（`README.md` §2.3）：先分清**控制面**（主体令牌，本文件）与**数据面**（存储凭据，见 [`credential-vending-design.md`](credential-vending-design.md)；后者本来就能续）。三个断点各有各的形态：Paimon 的 `bear` provider 只在构造期读一次票（但框架每请求都调 `mergeAuthHeader`，钩子一直空着）、Iceberg **名义上会刷新、实际每次都 400**（它默认走 RFC 8693 token exchange，而服务端只认 `client_credentials`，失败后不再重排）、Spark 治理通道的 `ManagementApiClient` 把令牌存成 `final String`（血缘 fail-open，所以只表现为「边少了」）。定案是**服务端加 token exchange + Paimon 自定义 `AuthProvider`**，引擎配置里始终只有短票；含四个方案的取舍表、`RESTTokenFileIO` 每次刷新都 `new RESTApi` 导致缓存必须进程级、provider jar 与 paimon bundle 必须同 ClassLoader 的部署硬坑、`scope=PRINCIPAL_ROLE:ALL` 为什么不是可选项，以及**唯一有效的验收方法（把 ttl 调到 90 秒跑 5 分钟）** |
| [`authorization.md`](authorization.md) | 约束访问令牌、角色授权及资源范围。以下授权场景假定已开启鉴权且调用者为普通主体。 |
| [`console.md`](console.md) | 要改 Web 控制台或排查「页面空列表」——前端分层、端点契约表、机械校验 |
| [`console-table-detail.md`](console-table-detail.md) | 要改表详情页——页签随表格式（Paimon / Format / Object / Lance）伸缩的数据来源、为什么授权不在这页、破坏性操作与边界 |
| [`console-catalog-detail.md`](console-catalog-detail.md) | 要改 Catalog 详情页或仓库文件浏览——四个页签（概览 / 存储 / 文件列表 / 配置）、下钻与路径防护、只读的取舍、「配置」页的默认表属性（`table-default.*`）编辑与并发冲突处理；建表表单里的默认参数预填与为什么不给 Lance 表建表入口 |
| [`console-auth.md`](console-auth.md) | 要给浏览器访问控制台配登录——三种登录方式、两个开关的边界、令牌与认证链、**令牌交换（RFC 8693，引擎长作业续期用）**、安全考量 |
| [`sso-catalog-identity-design.md`](sso-catalog-identity-design.md) | 要把平台 SSO 登录接到 catalog 主体上（JIT / 组→角色 / 引擎换票），或评审「一套用户还是两套用户」——**MVP 已落地**（`OidcLoginService` / `GroupRoleSyncService` / `GroupMappingController`）：先给代码级事实（`TokenAuthenticationService` 三源合流 ⇒ A+C 的桥已通，缺的是供给）；身份模型（`sub` vs email、同名本地主体不可劫持、`external_id`）、JIT 幂等与安全默认、组→角色同步的三条不变量与「`groups` 缺失默认不删」、交换侧收尾（audience 收窄、错误分类、引擎模板）、管理端点与 4 个审计事件、15 条测试矩阵、MVP 与 P1/P2 分期（控制台五画面仍是原型，未接前端）；配套原型 [`sso-catalog-identity-mockup.html`](sso-catalog-identity-mockup.html)（五画面：登录 / OIDC 配置 / 主体 / 组映射 / 审计） |
| [`semantic-layer-design.md`](semantic-layer-design.md) | 要做语义层（语义模型 / 指标口径 / 给 AI agent 供上下文）或评审该方案——**设计稿，未实现**：参照 Polaris 1.7.0 的 Ossie 语义模型并把社区批评的三件事补上（引用校验、描述复用、发现与消费）；八类使用场景、text-to-SQL 四类错误的语义对策、agent 三条接入通道（上下文包 / 只读 MCP / OpenAPI）、ai_context 提示注入对策、「语义 fail-open、策略 fail-closed」的方向对比；配套原型 [`semantic-layer-mockup.html`](semantic-layer-mockup.html)（六画面，含上下文包逐表判权与 Agent 工作流的交互演示） |
| [`polaris-capabilities-and-design.md`](polaris-capabilities-and-design.md) | 要对比 Polaris 或看整体设计——核心能力提取、映射关系、已知缺口 |
| [`credential-vending-design.md`](credential-vending-design.md) | 区分存储凭据、主体令牌和服务端凭据缓存的作用范围。 |
| [`catalog-storage-auth-design.md`](catalog-storage-auth-design.md) | 要改创建 catalog 页的「存储认证」区块，或排查「控制台预览 500 / 引擎 403 / 引擎能读不能写」——**设计稿，未实现（v3）**：主线是 **catalog 自己也是凭据消费者**（数据预览、文件浏览、下载、分区列举、元数据物化、删表目录六个功能各自对应到取票入口，两条入口的作用域与缓存不同），由此得到**三条准入线**（服务端读 / 服务端写 / 引擎读写）并规定**只有三条全过的方式才出现在表单里**：服务端写是建表写 `schema-<n>` 的必经路径，不是可选项。两条删除及其理由：v2 的「用途（只读 / 可写）」开关被删（写权限属于授权模型——票按调用者的 `UPDATE` 签，不按建 catalog 的人选；顺带解决 `CREATE TABLE AS SELECT` 要 `CREATETABLE`+`UPDATE` 的坑）；「环境身份（不在 catalog 存秘密）」被删（与「catalog 必须能预览」互斥，且 Spark on YARN / 未配 IRSA 的 Flink 容器根本没有实例身份），连带「`roleArn` 单独填」从可用变成 400——IAM 角色 = 角色 + 只授 `sts:AssumeRole` 的签名密钥。方式清单按七种存储穷举并逐行标注「今天能否选」，四行是故意没有的（S3 临时凭证、OBS 委托、Azure 账户密钥、COS 临时密钥）；保存前自检升级为**读一档 + 写一档**（写档 PUT 一个 0 字节对象到 `_lakehouse_probe/` 再删，含 `file://` 禁令、前缀白名单、限频、只回分类不回原文，与「读得通不等于写得进」的四云权限对照）；来源枚举从两维收成一维五档（`VENDED` / `STATIC` / `LOCAL` / `LEGACY_ENV` / `INVALID`），配**存量无损映射**（`roleArn`+密钥、`stsUnavailable`+密钥 其实都是静态密钥）与编辑时强制补全；引擎侧续期责任表（`data-token.enabled`；OSS / Azure / GCS 三种「无续期」各有各的坑）与「静态密钥要多一个 `USE_SECRET`」；G2（引擎票恒只读）从能力缺口**升格为前置**：没有它，签发档不许进列表；配套原型 [`catalog-storage-auth-mockup.html`](catalog-storage-auth-mockup.html) |
| [`event-framework.md`](event-framework.md) | 要加一种事件、接一个 listener 或理解事件流的边界——10 类 45 个领域事件与触发点、与 Polaris 事件枚举的逐类映射、audit_event 表、发布监听链路、按监听器的类别/类型订阅（`lakehouse.rest.event-listener.*`）、增量拉取契约（`?since=` 游标 + `?category=`）与不发清单 |
| [`iceberg-rest-catalog-design.md`](iceberg-rest-catalog-design.md) | 要看「同一份元数据同时服务 Paimon 与 Iceberg」怎么做的——双协议方案：创建时区分格式、22 张表复用只加 9 列、路径冲突与错误模型、能力边界，以及**已落地的实测记录与与方案不一致的几处**（§11） |
| [`lance-rest-catalog-design.md`](lance-rest-catalog-design.md) | 要支持 Lance、或评审「要不要做 Lance REST Catalog」——**P0 + P1 + P2 里能做的都已落地**（19 个 operation + 未实现 operation 恒 406；未做：`BatchCreateTableVersions`、索引只读代理）：Lance Namespace 规范自己划的推荐最小集与两条降级许可（只做 `Restrict` 删命名空间、`DescribeTable` 只回 `location`）为什么正好覆盖我们、54 个 operation 的三档取舍（19 做 / 35 显式 406）、为什么不做 `CreateTable`、数据面与 `managed_versioning`、为什么标签读得起而索引读不起、三种「Lance」的区分（Paimon `lance-table` / 通用表 / Lance catalog）、`uri=/lance` + catalog 作第一级的基址决策、`catalog_format=LANCE` 加 3 列 1 张新表、授权与凭据下发落点、P0/P1/P2 需求与验收脚本、控制台的浏览面与它为什么没有 `/v1/config`（§12.9）、待拍板决策 |
| [`generic-table-design.md`](generic-table-design.md) | 要把 parquet / orc / lance / vortex 目录也纳入目录服务，或评审「通用表」方案——**设计稿，未实现**：Polaris Generic Table 的事实基线、四种格式的能力矩阵、复用 `lakehouse_table` 加 `table_kind` 的三方案对比、4 个端点与权限映射、凭据下发为什么是唯一的数据面控制点、Spark 侧按格式分派（`FileTable` 子类 / `ServiceLoader<TableProvider>`）、影响面与风险 |
| [`lance-table-optimization-design.md`](lance-table-optimization-design.md) | 要给 Lance 表做 compaction / 快照清理，或评审「Lance 能不能接进现有存储优化」——**已落地**（前置是上面那份的 P0，也已落地）：两条语句覆盖三件动作（`OPTIMIZE` / `VACUUM`）导致 `orphan` 恒不可用、四层参数里 Daft 那两层在 Spark 侧不存在、指标只有增量没有前后快照、`VACUUM` 不可逆且无干跑的三层补偿、`isIceberg()` 与服务端 `isIceberg(format)` 共 11 处二元分派不改就静默走 Paimon、`--add-opens` 只能进镜像 ENV、三条抓包门禁 |
| `job-self-healing-design.md`（仓库缺少此文件） | 要做「Spark 业务任务失败自愈」或判断「失败该不该自动修」——**设计稿，未实现**：先把可行性压成三个前提（可观测 / 可归因 / 可执行），缺一个就降一档（只读诊断 → 建议 → 定向自动），而不是先谈模型能力；判断链五段（L0 偶发 / L1 指纹 / L2 证据 / L3 模型 / L4 风险分级），**「该不该修」插在「怎么修」之前**；catalog 侧的 8 条确定性证据是我们独有的（快照量、DDL、授权、策略、compact 记录、血缘），别人要人肉比数据，我们是几条 SQL；幂等 fail-closed、参数只对当次生效、熔断、基线时间、与自己的出批互斥；模型只做一次结构化 JSON 调用、不给工具；k8s 的 `OOMKilled` 与 YARN 的 137 分两列；配套原型 `job-self-healing-mockup.html`（仓库缺少此文件）（五画面） |
| [`metrics-design.md`](metrics-design.md) | 要加指标、接 Prometheus 或判断「这个指标该不该打标签」——**设计稿，未实现**：Polaris telemetry 的事实基线（HTTP / API / 持久化 / 缓存四类来源，`realm_id` 基数闸门与「超限即停记」、SLO 显式桶、Iceberg 客户端用量报告与运维指标的区别）、`lakehouse.*` 指标目录与 <1500 的基数预算、标签黑名单与 catalog 折叠成 `__other__`、切面替代逐端点 `@Timed`、管理端口 8081 + ServiceMonitor、告警与看板、`verify-metrics-doc.py` 一致性校验 |
| [`maven-module-design.md`](maven-module-design.md) | 要改模块布局、加协议面或动对外名字——`lakehouse-rest-*` 命名定案、两个父 POM / 两个依赖世界、四条用 enforcer 守住的依赖不变量、对外名字的持有者清单与改名判据（§4 / §10）、类的实际落点与依赖分工（§8） |
| [`optimization-multi-instance-design.md`](optimization-multi-instance-design.md) | 要多副本部署、或排查「同一个优化任务被两台机器发起」——**已实现（P0 + P1，偏差见其 §13）**：现状审计（出批的逐表 CAS 与提交的状态 CAS 已有；跟踪收尾、提交崩溃回收、出批配额、手动入口四处没有，其中收尾在多副本下必然重复）、租约 + 代理（fencing）与三条终态 CAS、锁顺序与事务拆分、部署七条前提、双实例验收 |
| [`lease-fencing-idempotency-design.md`](lease-fencing-idempotency-design.md) | 要评审「租约能不能真的保证至多一次」、或排查「明明抢到租约却还是并发 / 明明有 fence 却被旧代覆盖」——**已实现 P0–P3**（outbox 默认关闭）：上一行的加固与泛化（那篇的正确性靠各处 CAS，租约只降噪；本文把租约升为第一道闸门）。五条必须同时成立的不变量（DB 时间 / 每次执行唯一 owner / 续租是 CAS 且失败即停 / fence 只在易主 +1 / 外部副作用用业务键幂等）与现状逐条判定（I4 已对，I1–I3 缺，I5 只差 outbox）；三层职责的失效面（租约 / fencing / 幂等，越往下越接近事实）、租约状态机与迁移矩阵（只有 acquire 与 takeover 会 +1、expire 是被动态、release 不删行）、三张表草案与「哪张不用新建」的映射、取时的两种形态（同语句 vs 先取一次，推荐后者，PG 的 `now()` 是事务开始时刻不能用）、P0–P3 落地顺序与三类故障注入验收、落地记录（代码对应 + 三处偏差 + 验证用例） |
| [`table-optimization.md`](table-optimization.md) | 约束目录默认值、表级覆盖和优化作业的重试行为。 |
| [`catalog-execution-cluster-design.md`](catalog-execution-cluster-design.md) | 管理每个 Catalog 的执行集群和敏感连接配置。 |
| [`lineage-design.md`](lineage-design.md) | 区分单次运行快照与跨运行累计关系。 |
| [`table-data-preview-design.md`](table-data-preview-design.md) | 要在表详情页加「数据预览」或评审该方案——**两种格式都已实现**（里程碑 M1 / M2 done；M3 / M4 待做）：为什么不能靠外部引擎、四种读法选型（格式自带 reader / `parquet-avro` 直读 / 嵌入式 DuckDB / 复用优化任务执行器——前三者各有「主键表读出幽灵行」之类的否决理由）、`POST /api/console/v1/tables/{tableId}/preview` 契约、三段式过滤（分区 → 裁文件 → 筛行）、**分区默认锁最新**（有序性判定 / 按文件数预算的级联收敛 / 哈希分区不编「最新」/ 空分区回退 / `partition` 与 `filters` 双通道）、无状态游标、采样与限额的口径、TABLE 级 `SELECT` 判权与 `table.previewed` 审计；配套效果图 [`table-data-preview-mockup.html`](table-data-preview-mockup.html)（右上角可切换四种演示状态） |
| [`row-filter-column-mask-design.md`](row-filter-column-mask-design.md) | 约束服务端策略解析和启用扩展的 Spark 查询。引擎实际覆盖范围按连接器验证。 |
| [`data-quality-design.md`](data-quality-design.md) | 覆盖规则发布、批次统计、运行申请和结果回写。自动巡检依赖已配置的派发服务。 |
| [`sensitive-data-design.md`](sensitive-data-design.md) | 描述识别结论、人工决策和标签生命周期。 |

## 配套效果图

交互原型，浏览器直接打开、按画面切换（`#hash` 可直达某一屏）：

| 效果图 | 对应设计 |
| --- | --- |
| [`semantic-layer-mockup.html`](semantic-layer-mockup.html) | [`semantic-layer-design.md`](semantic-layer-design.md)（六画面） |
| [`catalog-execution-cluster-mockup.html`](catalog-execution-cluster-mockup.html) | [`catalog-execution-cluster-design.md`](catalog-execution-cluster-design.md) |
| [`lineage-mockup.html`](lineage-mockup.html) | [`lineage-design.md`](lineage-design.md)（五个状态） |
| [`table-data-preview-mockup.html`](table-data-preview-mockup.html) | [`table-data-preview-design.md`](table-data-preview-design.md)（右上角可切四种演示状态） |
| [`row-filter-column-mask-mockup.html`](row-filter-column-mask-mockup.html) | [`row-filter-column-mask-design.md`](row-filter-column-mask-design.md) |
| `job-self-healing-mockup.html`（仓库缺少此文件） | `job-self-healing-design.md`（仓库缺少此文件）（五画面） |
| [`credential-vending-mockup.html`](credential-vending-mockup.html) | [`credential-vending-design.md`](credential-vending-design.md) §10（创建 catalog 页的凭据下发配置；可切存储类型与三态来源，查询串直开某状态，见 §10.7） |
| [`catalog-storage-auth-mockup.html`](catalog-storage-auth-mockup.html) | [`catalog-storage-auth-design.md`](catalog-storage-auth-design.md)（v3：四节表单——基本信息 / 存储位置 / 存储认证 / 保存前自检，**没有「用途」这一节**；七种存储 × 部署状态可切，单方式的类型（Azure / GCS / COS）只出一张卡并标「唯一方式」；右侧「三条准入线」「谁拿到什么」「会下发什么」「为什么这样排」联动；第 4 节自检可勾「连写入一起验」，结果分「读 ✓ 写 ✓ / 读 ✓ 写 ✗ / 未验写」三态，本地类型两档都禁用。直达：`#create` / `#role` / `#noSign` / `#azure` / `#gcs` / `#write` / `#edit` / `#legacy` / `#file`，`#COS` 这类直接切类型） |
| [`sso-catalog-identity-mockup.html`](sso-catalog-identity-mockup.html) | [`sso-catalog-identity-design.md`](sso-catalog-identity-design.md)（原型五画面，真实实现在控制台：`/identity` / `/group-mappings` / `/identity-audit`；画面：`#login` 登录页含失败诊断、`#idp` OIDC 配置含连通性测试与令牌样例、`#principals` 主体清单含来源/JIT/角色来源、`#groups` 组映射含 sync-mode 联动与同步预览、`#audit` 登录与换票审计） |
| [`data-quality-mockup.html`](data-quality-mockup.html) | [`data-quality-design.md`](data-quality-design.md)（五画面：`#rules` 规则列表 / `#edit` 新建·编辑 / `#runs` 运行历史与违规 / `#monitor` 通过率趋势 / `#table` 表详情「数据质量」页签联动） |
| [`sensitive-data-mockup.html`](sensitive-data-mockup.html) | [`sensitive-data-design.md`](sensitive-data-design.md)（八画面：`#overview` 总览与覆盖缺口 / `#scan` 发起扫描含**执行位置（进程内 / 下推 Spark）**与明文采样授权提示 / `#findings` 识别结果审核含打码样本与「为什么这么判」/ `#tags` 标签清单与血缘继承细节 / `#types` **类型与探测器配置**（左侧类型清单 + 右侧五层探测器逐层编辑与权重归一化）/ `#schedules` **扫描任务与调度**（**已定：自建 CRUD**——cron 5/6 段校验 + 下次运行预览 + 停启删；另附「下推 Spark 时服务端把这一发变成什么」对照卡）/ `#bindings` 标签驱动脱敏与冲突优先级 / `#table` 表详情「敏感数据」页签联动） |

## 文档与代码的一致性靠脚本守

`scripts/` 下的校验脚本会把文档里的表格与代码对一遍，改完文档或端点后跑一遍
（计数口径见 [`console.md`](console.md)，脚本自身会核对文档里写的「N 组 M 项」）：

| 脚本 | 守什么 |
| --- | --- |
| `verify-console.py` | 控制台端点层、组件契约、页签白名单、文档计数 |
| `verify-spark-sql-doc.py` | `spark-sql-reference.md` 与语法扩展里的语句一一对应 |
| `verify-lineage-doc.py` / `verify-iceberg-endpoints.py` / `verify-lance-endpoints.py` | 血缘、Iceberg、Lance 三份文档声明的端点与实现台账 |
| `verify-k8s-manifests.py` | `deploy/kubernetes/` 清单内部引用自洽 |

生成物**不要手改**：`sql/schema-mysql.sql`、`sql/schema-postgres.sql`、
`db/migration/{vendor}/V1__baseline.sql`、`management-api-contract.md` 由脚本重生成。
反向的一条：迁移目录里的 `V2` 及更高版本**必须手写**（增量语句只能人来写），写进去之后就不能再改。
