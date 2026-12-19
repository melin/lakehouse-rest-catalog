# Lakehouse Catalog 功能需求台账

[正式规格](#正式规格) · [文档补录](#文档补录) · [验收记录](docs/frs/acceptance.md) · [来源与边界](#来源与边界) · [如何跟踪一条需求](#如何跟踪一条需求)

每个 ID 表示一条可独立跟踪的需求。点击需求查看规格或设计来源，点击“核对”查看场景、对应测试和结论。任务数为**已通过场景数/总场景数**，按对应 Requirement 下的 Scenario 计数。尚无正式场景的条目标为 0/0，不代表通过。

可运行 `python3 scripts/verify-frs.py --open` 查看开放项。

## 正式规格

按当前 OpenSpec 登记。待验收表示仍有场景缺少本轮证据，具体以核对记录为准。

| ID | 能力 | 需求与验收场景 | 状态 | 任务数 | 验收证据 |
| --- | --- | --- | --- | ---: | --- |
| FRS-0001 | authorization | [令牌验证](openspec/specs/authorization/spec.md#requirement-令牌验证) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0001) |
| FRS-0002 | authorization | [授权范围](openspec/specs/authorization/spec.md#requirement-授权范围) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0002) |
| FRS-0003 | authorization | [目录接口授权](openspec/specs/authorization/spec.md#requirement-目录接口授权) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0003) |
| FRS-0004 | catalog | [协议与目录匹配](openspec/specs/catalog/spec.md#requirement-协议与目录匹配) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0004) |
| FRS-0005 | catalog | [重命名保留位置](openspec/specs/catalog/spec.md#requirement-重命名保留位置) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0005) |
| FRS-0006 | catalog | [Lance 注册生命周期](openspec/specs/catalog/spec.md#requirement-lance-注册生命周期) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0006) |
| FRS-0007 | credential-vending | [按凭据类型授权](openspec/specs/credential-vending/spec.md#requirement-按凭据类型授权) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0007) |
| FRS-0008 | credential-vending | [缓存隔离与并发](openspec/specs/credential-vending/spec.md#requirement-缓存隔离与并发) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0008) |
| FRS-0009 | credential-vending | [按目录作废](openspec/specs/credential-vending/spec.md#requirement-按目录作废) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0009) |
| FRS-0010 | data-policy | [表达式与版本](openspec/specs/data-policy/spec.md#requirement-表达式与版本) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0010) |
| FRS-0011 | data-policy | [标签脱敏决策](openspec/specs/data-policy/spec.md#requirement-标签脱敏决策) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0011) |
| FRS-0012 | data-policy | [Spark 求值顺序](openspec/specs/data-policy/spec.md#requirement-spark-求值顺序) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0012) |
| FRS-0013 | data-policy | [按格式校验策略并跟随表身份](openspec/specs/data-policy/spec.md#requirement-按格式校验策略并跟随表身份) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0013) |
| FRS-0014 | data-policy | [Spark 目录别名与受保护表取票](openspec/specs/data-policy/spec.md#requirement-spark-目录别名与受保护表取票) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0014) |
| FRS-0015 | data-quality | [规则发布与运行快照](openspec/specs/data-quality/spec.md#requirement-规则发布与运行快照) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0015) |
| FRS-0016 | data-quality | [批次判定](openspec/specs/data-quality/spec.md#requirement-批次判定) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0016) |
| FRS-0017 | data-quality | [运行回写](openspec/specs/data-quality/spec.md#requirement-运行回写) | 待验收 | 1/3 | [核对](docs/frs/acceptance.md#frs-0017) |
| FRS-0018 | data-quality | [自动巡检](openspec/specs/data-quality/spec.md#requirement-自动巡检) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0018) |
| FRS-0019 | data-quality | [多格式质量规则和运行隔离](openspec/specs/data-quality/spec.md#requirement-多格式质量规则和运行隔离) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0019) |
| FRS-0020 | data-quality | [批内唯一性和时效性](openspec/specs/data-quality/spec.md#requirement-批内唯一性和时效性) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0020) |
| FRS-0021 | data-quality | [写入阻断与隔离](openspec/specs/data-quality/spec.md#requirement-写入阻断与隔离) | 待验收 | 0/3 | [核对](docs/frs/acceptance.md#frs-0021) |
| FRS-0022 | data-quality | [三格式表级巡检计划](openspec/specs/data-quality/spec.md#requirement-三格式表级巡检计划) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0022) |
| FRS-0023 | data-quality | [定时巡检](openspec/specs/data-quality/spec.md#requirement-定时巡检) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0023) |
| FRS-0024 | execution-cluster | [配置读写](openspec/specs/execution-cluster/spec.md#requirement-配置读写) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0024) |
| FRS-0025 | execution-cluster | [并发与解析](openspec/specs/execution-cluster/spec.md#requirement-并发与解析) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0025) |
| FRS-0026 | lineage | [上报幂等](openspec/specs/lineage/spec.md#requirement-上报幂等) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0026) |
| FRS-0027 | lineage | [运行快照](openspec/specs/lineage/spec.md#requirement-运行快照) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0027) |
| FRS-0028 | lineage | [来源授权](openspec/specs/lineage/spec.md#requirement-来源授权) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0028) |
| FRS-0029 | sensitive-data | [人工复核](openspec/specs/sensitive-data/spec.md#requirement-人工复核) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0029) |
| FRS-0030 | sensitive-data | [表生命周期](openspec/specs/sensitive-data/spec.md#requirement-表生命周期) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0030) |
| FRS-0031 | sensitive-data | [多格式元数据扫描和标签迁移](openspec/specs/sensitive-data/spec.md#requirement-多格式元数据扫描和标签迁移) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0031) |
| FRS-0032 | table-optimization | [策略解析](openspec/specs/table-optimization/spec.md#requirement-策略解析) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0032) |
| FRS-0033 | table-optimization | [批次重试](openspec/specs/table-optimization/spec.md#requirement-批次重试) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0033) |
| FRS-0034 | table-optimization | [终态保护](openspec/specs/table-optimization/spec.md#requirement-终态保护) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0034) |

## 文档补录

点击标题查看原文，标题后的文字为复核要点。待复核项可能已有实现，待规划项仅登记设计目标。两类均需补充正式场景，不能据此宣称已交付。

| ID | 能力 | 需求与验收场景 | 状态 | 任务数 | 验收证据 |
| --- | --- | --- | --- | ---: | --- |
| FRS-0035 | catalog-admin | [目录生命周期](docs/management-api-overview.md) · 创建时校验格式、名称、前缀和仓库位置，修改不得切换格式，删除检查依赖 | 待复核 | 0/0 | — |
| FRS-0036 | catalog-admin | [目录属性与默认值](docs/management-api-overview.md) · 更新 table-default.* 后仅新表继承，显式属性覆盖默认值 | 待复核 | 0/0 | — |
| FRS-0037 | catalog-admin | [主体管理与密钥轮换](docs/management-api-overview.md) · 创建、查询、停用主体及轮换客户端凭据，读取详情不回显秘密 | 待复核 | 0/0 | — |
| FRS-0038 | catalog-admin | [角色装配与授权查询](docs/management-api-overview.md) · 装配主体角色，授予和撤销资源权限，按主体或资源查询结果 | 待复核 | 0/0 | — |
| FRS-0039 | paimon | [配置发现与数据库管理](docs/catalog-api-endpoints.md) · 按 warehouse 发现前缀，验证库的分页、修改及级联删除边界 | 待复核 | 0/0 | — |
| FRS-0040 | paimon | [表类型与位置](docs/catalog-api-endpoints.md) · 区分原生表、格式表、对象表和 Paimon 下的 Lance 表，校验托管与外部路径 | 待复核 | 0/0 | — |
| FRS-0041 | paimon | [表结构与快照提交](docs/catalog-api-endpoints.md) · 验证 schema 演进、快照提交、冲突及重新加载的一致性 | 待复核 | 0/0 | — |
| FRS-0042 | paimon | [分区与统计](docs/catalog-api-endpoints.md) · 按表查询分区，核对变更、过滤和统计结果 | 待复核 | 0/0 | — |
| FRS-0043 | paimon | [分支与快照标签](docs/catalog-api-endpoints.md) · 验证引用的创建、读取和删除，不与治理标签混用 | 待复核 | 0/0 | — |
| FRS-0044 | paimon | [消费者进度](docs/catalog-api-endpoints.md) · 按表保存并读取消费位置，隔离不同消费者 | 待复核 | 0/0 | — |
| FRS-0045 | paimon | [视图与函数](docs/catalog-api-endpoints.md) · 覆盖定义的创建、列举、替换、改名及删除边界 | 待复核 | 0/0 | — |
| FRS-0046 | paimon | [实验性语义视图](docs/catalog-api-endpoints.md) · 按 format 与 content 保存和读取，校验空值与大小，不承诺解析指标 | 待复核 | 0/0 | — |
| FRS-0047 | materialization | [托管表物化](docs/spark-paimon-rest-e2e.md) · 引擎建表后校验仓库内 schema、快照及数据文件可读，定位物化失败 | 待复核 | 0/0 | — |
| FRS-0048 | iceberg | [协议发现和命名空间](docs/iceberg-rest-catalog-design.md) · 核对声明的端点、层级命名空间及非空删除限制 | 待复核 | 0/0 | — |
| FRS-0049 | iceberg | [表注册与卸载](docs/iceberg-rest-catalog-design.md) · 已有元数据可注册，卸载保留文件，越出允许位置时拒绝 | 待复核 | 0/0 | — |
| FRS-0050 | iceberg | [元数据与提交要求](docs/iceberg-rest-catalog-design.md) · 读取当前元数据，拒绝过期提交条件，验证更新后快照 | 待复核 | 0/0 | — |
| FRS-0051 | iceberg | [多表事务](docs/iceberg-rest-catalog-design.md) · 验证多个更新的前置条件和提交失败时的可见性边界 | 待复核 | 0/0 | — |
| FRS-0052 | iceberg | [视图与函数投影](docs/iceberg-rest-catalog-design.md) · 按协议测试视图生命周期和只读函数映射，拒绝未支持的操作 | 待复核 | 0/0 | — |
| FRS-0053 | iceberg | [分区与统计展示](docs/iceberg-rest-catalog-design.md) · 核验分区、快照和元数据统计与实际表一致 | 待复核 | 0/0 | — |
| FRS-0054 | lance | [命名空间与标识符](docs/lance-rest-catalog-design.md) · 验证多段标识编码、目录隔离、命名空间增删查和错误模型 | 待复核 | 0/0 | — |
| FRS-0055 | lance | [表声明与客户端建表](docs/lance-rest-catalog-design.md) · 声明返回合法位置，客户端落盘后详细描述能读到实际元数据 | 待复核 | 0/0 | — |
| FRS-0056 | lance | [版本与清单](docs/lance-rest-catalog-design.md) · 按指定版本读取、列举版本，损坏清单不能伪装为空表 | 待复核 | 0/0 | — |
| FRS-0057 | lance | [表标签与版本引用](docs/lance-rest-catalog-design.md) · 核对创建、查询、更新和删除标签时的版本定位 | 待复核 | 0/0 | — |
| FRS-0058 | lance | [协议能力声明](docs/lance-rest-catalog-design.md) · 验证保留接口返回约定的未实现响应，不把数据读写转交 REST 服务 | 待复核 | 0/0 | — |
| FRS-0059 | lance | [批量创建表版本](docs/lance-rest-catalog-design.md) · 定义批量提交、冲突和重试语义后再启用 BatchCreateTableVersions | 待规划 | 0/0 | — |
| FRS-0060 | generic-table | [通用表注册与格式识别](docs/generic-table-design.md) · 分别定义 Parquet、ORC、Lance、Vortex 的只读范围与注册校验 | 待规划 | 0/0 | — |
| FRS-0061 | generic-table | [通用表引擎与控制台](docs/generic-table-design.md) · 按格式声明 Spark 操作和页面入口，验证注销、审计与数据保留 | 待规划 | 0/0 | — |
| FRS-0062 | identity | [登录与认证开关](docs/authorization.md) · 区分认证关闭、静态令牌、客户端凭据及非法身份，验证公开路径 | 待复核 | 0/0 | — |
| FRS-0063 | identity | [令牌签名与会话限制](docs/authorization.md) · 校验签发者、密钥轮换、会话期限和过期拒绝 | 待复核 | 0/0 | — |
| FRS-0064 | identity | [资源继承与管理边界](docs/authorization.md) · 核对目录、库、表、列范围及管理员例外，跨目录无隐式授权 | 待复核 | 0/0 | — |
| FRS-0065 | console-auth | [密码与客户端登录](docs/console-auth.md) · 服务端控制可用方式，验证失败限流及登录成功状态 | 待复核 | 0/0 | — |
| FRS-0066 | console-auth | [OIDC 授权码登录](docs/console-auth.md) · 校验 PKCE、回调状态、签发者和登录失败分类 | 待复核 | 0/0 | — |
| FRS-0067 | console-auth | [登出和路由守卫](docs/console-auth.md) · 失效会话返回登录页，清理本地状态并按配置退出身份提供方 | 待复核 | 0/0 | — |
| FRS-0068 | sso | [身份提供方管理](docs/sso-catalog-identity-design.md) · 校验发现配置、保存及停用，敏感字段只写 | 待复核 | 0/0 | — |
| FRS-0069 | sso | [首次登录与身份绑定](docs/sso-catalog-identity-design.md) · 按外部身份稳定映射主体，重复登录不产生重复主体 | 待复核 | 0/0 | — |
| FRS-0070 | sso | [组到角色同步](docs/sso-catalog-identity-design.md) · 验证入组、退组、缺失声明和保留人工角色 | 待复核 | 0/0 | — |
| FRS-0071 | storage | [允许位置与存储策略](docs/catalog-storage-auth-design.md) · 校验 URI 边界、存储配置关联和访问范围，区分同名前缀 | 待复核 | 0/0 | — |
| FRS-0072 | storage | [凭据来源识别](docs/catalog-storage-auth-design.md) · 区分目录、存储配置、环境和缺失配置，展示来源且不泄露凭据 | 待复核 | 0/0 | — |
| FRS-0073 | storage | [静态凭据管理](docs/catalog-storage-auth-design.md) · 验证加密保存、脱敏查询、更新保留和禁用 | 待复核 | 0/0 | — |
| FRS-0074 | storage | [存储认证表单与读写预检](docs/catalog-storage-auth-design.md) · 按存储类型检验可用方式，读成功写失败时独立显示原因 | 待复核 | 0/0 | — |
| FRS-0075 | vending | [存储提供方与降权](docs/credential-vending-design.md) · 逐项核对 S3、OSS、Azure、GCS 等提供方的读写动作、路径及有效期，不外推到所有存储 | 待复核 | 0/0 | — |
| FRS-0076 | vending | [服务内部取票](docs/credential-vending-design.md) · 按目录允许位置限定内部票据，不能与用户表级缓存混用 | 待复核 | 0/0 | — |
| FRS-0077 | vending | [引擎取票与刷新](docs/credential-vending-design.md) · 区分 Paimon 请求、Iceberg 委派及刷新、Lance 描述及显式申请 | 待复核 | 0/0 | — |
| FRS-0078 | vending | [受保护表真实对象存储验收](docs/credential-vending-design.md) · 专用 S3 测试桶核对新票拒绝、直连及旧票自然到期，模拟测试不能替代实测 | 待复核 | 0/0 | — |
| FRS-0079 | engine-auth | [令牌交换](docs/engine-token-refresh-design.md) · 按 RFC 8693 请求换票，拒绝非法来源、范围和过期会话 | 待复核 | 0/0 | — |
| FRS-0080 | engine-auth | [长作业续期](docs/engine-token-refresh-design.md) · 覆盖 Paimon 认证提供方、Iceberg 和管理调用的提前续期、并发与失败处理 | 待复核 | 0/0 | — |
| FRS-0081 | spark-sql | [主体与角色 DDL](docs/spark-sql-reference.md) · 校验标识符、创建、修改、删除和凭据展示 | 待复核 | 0/0 | — |
| FRS-0082 | spark-sql | [角色和资源 DCL](docs/spark-sql-reference.md) · 通过 SQL 装配角色，核对 GRANT、REVOKE 和 SHOW 与管理接口一致 | 待复核 | 0/0 | — |
| FRS-0083 | spark-sql | [策略 SQL](docs/spark-sql-reference.md) · 验证策略定义、查看和移除，非法语句不产生副作用 | 待复核 | 0/0 | — |
| FRS-0084 | spark-sql | [扩展加载与路由](docs/spark-sql-extension.md) · 验证多扩展组合、目录解析、异常转换及普通 Spark SQL 透传 | 待复核 | 0/0 | — |
| FRS-0085 | spark-connector | [Paimon 实表读写](docs/spark-paimon-rest-e2e.md) · Spark 3.5 和 4.1 分别建库建表、写入、查询并核对元数据 | 待复核 | 0/0 | — |
| FRS-0086 | spark-connector | [Iceberg 实表读写](docs/spark-iceberg-rest-e2e.md) · 两版本分别经 REST Catalog 完成 DDL、写入和快照读取 | 待复核 | 0/0 | — |
| FRS-0087 | spark-connector | [Lance 实表读写](docs/spark-lance-rest-e2e.md) · 两版本核对客户端建表、读写、维护语句和不支持操作 | 待复核 | 0/0 | — |
| FRS-0088 | flink | [Flink 连接 Paimon](docs/flink-rest-catalog.md) · 按支持的版本验证 metastore 配置、主键表及读写 | 待复核 | 0/0 | — |
| FRS-0089 | flink | [Flink 连接 Iceberg](docs/flink-rest-catalog.md) · 按支持的版本验证 catalog-type、命名空间及 SQL 读写 | 待复核 | 0/0 | — |
| FRS-0090 | console | [控制台托管与连接自检](docs/console.md) · 验证静态资源、前端路由回退、服务地址变更和连接诊断 | 待复核 | 0/0 | — |
| FRS-0091 | console | [目录创建与编辑](docs/console.md) · 基于服务端元数据渲染选项，编辑不回传不可变格式 | 待复核 | 0/0 | — |
| FRS-0092 | console | [三格式目录浏览](docs/console.md) · 分格式加载库表与详情，核对 Lance 命名空间和 Iceberg 入口 | 待复核 | 0/0 | — |
| FRS-0093 | console | [授权管理与候选对象](docs/console.md) · 分别验证角色分配和各目录的库表列选择 | 待复核 | 0/0 | — |
| FRS-0094 | console | [列表自动刷新](docs/console.md) · 分页和筛选变化后丢弃过期响应，离开页面停止轮询 | 待复核 | 0/0 | — |
| FRS-0095 | console-catalog | [目录配置及并发编辑](docs/console-catalog-detail.md) · 查看概览和存储，修改默认属性时检测并发冲突 | 待复核 | 0/0 | — |
| FRS-0096 | console-catalog | [只读仓库文件浏览](docs/console-catalog-detail.md) · 验证下钻、分页、路径越界和无权限响应 | 待复核 | 0/0 | — |
| FRS-0097 | console-table | [表详情与操作保护](docs/console-table-detail.md) · 按表类型展示结构、分区、快照、配置和可用操作，危险操作需确认 | 待复核 | 0/0 | — |
| FRS-0098 | console-table | [表文件和数据访问](docs/console-table-detail.md) · 检查快照文件列表、数据访问配置与受保护表下载限制 | 待复核 | 0/0 | — |
| FRS-0099 | preview | [预览读取器](docs/table-data-preview-design.md) · Paimon 与 Iceberg 分别验证类型转换、空表及不支持格式提示 | 待复核 | 0/0 | — |
| FRS-0100 | preview | [分区过滤与采样](docs/table-data-preview-design.md) · 核对默认分区、显式分区、列过滤和采样限额 | 待复核 | 0/0 | — |
| FRS-0101 | preview | [游标和读取上限](docs/table-data-preview-design.md) · 验证续页一致性、篡改游标拒绝和达到扫描预算时的截断提示 | 待复核 | 0/0 | — |
| FRS-0102 | preview | [预览策略执行](docs/table-data-preview-design.md) · 受限主体读取时先应用行列策略，隐藏列不进入输出 | 待复核 | 0/0 | — |
| FRS-0103 | data-policy | [策略主体与条件解析](docs/row-filter-column-mask-design.md) · 按用户和角色展开条件，校验表达式引用和返回类型 | 待复核 | 0/0 | — |
| FRS-0104 | data-policy | [隐藏列与访问路径](docs/row-filter-column-mask-design.md) · 验证投影、过滤、连接、聚合和视图路径，未覆盖的连接器单列风险 | 待复核 | 0/0 | — |
| FRS-0105 | data-policy | [标签绑定管理](docs/row-filter-column-mask-design.md) · 验证模板参数、通配范围、冲突处理及删除后重算 | 待复核 | 0/0 | — |
| FRS-0106 | data-policy | [属性驱动策略分发](docs/row-filter-column-mask-design.md) · 定义主体与资产属性匹配、冲突和解释能力，区别于已有标签脱敏 | 待规划 | 0/0 | — |
| FRS-0107 | sensitive-data | [探测与分类分级](docs/sensitive-data-design.md) · 验证名称、注释、样本和校验器的评分、阈值与自动应用白名单 | 待复核 | 0/0 | — |
| FRS-0108 | sensitive-data | [受限采样](docs/sensitive-data-design.md) · 限制列、行数和结果留存，检查报告和日志不返回原始敏感值 | 待复核 | 0/0 | — |
| FRS-0109 | sensitive-data | [扫描计划和执行路由](docs/sensitive-data-design.md) · 校验事件、手动和定时触发，以及进程内和集群执行选择 | 待复核 | 0/0 | — |
| FRS-0110 | sensitive-data | [扫描回调](docs/sensitive-data-design.md) · 校验运行身份、回调结果与重复上报 | 待复核 | 0/0 | — |
| FRS-0111 | sensitive-data | [血缘传播与人工优先](docs/sensitive-data-design.md) · 验证传播范围、人工否决和删除标签后的抑制 | 待复核 | 0/0 | — |
| FRS-0112 | sensitive-data | [分类结果消费](docs/sensitive-data-design.md) · 按权限查询标签、筛选发现并查看关联脱敏策略 | 待复核 | 0/0 | — |
| FRS-0113 | lineage | [Spark 读写关系采集](docs/lineage-design.md) · 按引擎版本核对 INSERT、MERGE、覆盖写入和目录标识 | 待复核 | 0/0 | — |
| FRS-0114 | lineage | [列依赖解析](docs/lineage-design.md) · 验证别名、表达式、子查询、集合运算和无法归因时的降级 | 待复核 | 0/0 | — |
| FRS-0115 | lineage | [异步上报与故障隔离](docs/lineage-design.md) · 上报超时不影响主作业，重试保留运行标识 | 待复核 | 0/0 | — |
| FRS-0116 | lineage | [上下游图与列可见性](docs/lineage-design.md) · 限制方向、深度和预算，过滤隐藏列及不可见资产 | 待复核 | 0/0 | — |
| FRS-0117 | lineage | [历史查询和清理](docs/lineage-design.md) · 按表分页追溯运行，过期清理保留累计关系 | 待复核 | 0/0 | — |
| FRS-0118 | lineage | [视图原始引用](docs/lineage-design.md) · 区分 SQL 引用视图与展开后的底表关系 | 待规划 | 0/0 | — |
| FRS-0119 | lineage | [Flink 血缘采集](docs/lineage-design.md) · 明确定义支持的语句、字段映射和降级边界 | 待规划 | 0/0 | — |
| FRS-0120 | preview | [列投影和历史快照](docs/table-data-preview-design.md) · 宽表仅读所选列，历史快照不能回退到最新数据 | 待规划 | 0/0 | — |
| FRS-0121 | preview | [统计裁剪和超时降级](docs/table-data-preview-design.md) · 核对 Parquet 文件跳过、分区变换和超时截断提示 | 待规划 | 0/0 | — |
| FRS-0122 | data-quality | [完整性与有效性](docs/data-quality-design.md) · 按列类型校验表达式，保留 SQL NULL 的未知语义 | 待复核 | 0/0 | — |
| FRS-0123 | data-quality | [运行申请与单次授权](docs/data-quality-design.md) · 校验管理员与表权限，运行令牌不得跨运行回写 | 待复核 | 0/0 | — |
| FRS-0124 | data-quality | [逐规则统计与质量结论](docs/data-quality-design.md) · 区分执行状态、质量结论、主表和隔离提交，核对失败率分母 | 待复核 | 0/0 | — |
| FRS-0125 | data-quality | [批量写入与响应丢失](docs/data-quality-design.md) · Spark 两版本按格式验证 FLAG、DROP、FAIL、隔离及对账，提交后超时不重复写 | 待复核 | 0/0 | — |
| FRS-0126 | data-quality | [巡检派发与控制台](docs/data-quality-design.md) · 固定版本、未配置执行器、接收超时、重试、计划启停及详情逐一验收 | 待复核 | 0/0 | — |
| FRS-0127 | data-quality | [扩展规则维度](docs/data-quality-design.md) · 明确一致性、准确性等规则的基准数据和无法判定条件 | 待规划 | 0/0 | — |
| FRS-0128 | data-quality | [流式幂等与自动对账](docs/data-quality-design.md) · 按稳定批次识别重放，缺少提交证据时禁止盲目重写 | 待规划 | 0/0 | — |
| FRS-0129 | data-quality | [质量告警](docs/data-quality-design.md) · 区分执行失败和质量不达标，按表、规则和窗口去重 | 待规划 | 0/0 | — |
| FRS-0130 | execution-cluster | [集群类型与探活](docs/catalog-execution-cluster-design.md) · 自建 Kubernetes、EKS、AKS 分别核对认证、探活及失败反馈 | 待复核 | 0/0 | — |
| FRS-0131 | execution-cluster | [扫描策略与参数控制](docs/catalog-execution-cluster-design.md) · 校验执行方式、并发、超时、Spark 参数白名单及目录列表摘要 | 待复核 | 0/0 | — |
| FRS-0132 | table-optimization | [维护动作与格式适配](docs/table-optimization.md) · 分别验证 Paimon、Iceberg 小文件合并、快照过期和孤儿清理 | 待复核 | 0/0 | — |
| FRS-0133 | table-optimization | [手动与定时批次](docs/table-optimization.md) · 合并到期表、限制并发、查询表级结果及失败原因 | 待复核 | 0/0 | — |
| FRS-0134 | table-optimization | [优化任务执行](docs/table-optimization.md) · 核对 Spark 任务提交、回调授权、超时、取消及控制台详情 | 待复核 | 0/0 | — |
| FRS-0135 | table-optimization | [Lance 维护](docs/lance-table-optimization-design.md) · 核对 OPTIMIZE、VACUUM 参数和前后统计，拒绝不适用的操作 | 待复核 | 0/0 | — |
| FRS-0136 | coordination | [多实例调度](docs/optimization-multi-instance-design.md) · 多副本同时调度时限定批次唯一性，故障接管后核对实际作业 | 待复核 | 0/0 | — |
| FRS-0137 | coordination | [租约与失效接管](docs/lease-fencing-idempotency-design.md) · 按数据库时间申请、续约、释放，旧持有者失效后停止推进 | 待复核 | 0/0 | — |
| FRS-0138 | coordination | [外部副作用幂等](docs/lease-fencing-idempotency-design.md) · 验证事务提交与外部提交之间崩溃、重放和投递结果收敛 | 待复核 | 0/0 | — |
| FRS-0139 | audit | [领域事件与监听](docs/event-framework.md) · 验证订阅范围、事务成功与回滚行为、监听器异常隔离 | 待复核 | 0/0 | — |
| FRS-0140 | audit | [审计字段及敏感信息](docs/event-framework.md) · 核对主体、请求、资源和事件内容，凭据和敏感值不入日志 | 待复核 | 0/0 | — |
| FRS-0141 | audit | [增量读取和分页](docs/event-framework.md) · 验证游标续读、按条件翻页及事件控制台筛选 | 待复核 | 0/0 | — |
| FRS-0142 | metrics | [指标采集与暴露](docs/metrics-design.md) · 按 HTTP、业务、持久化及缓存维度核对 Prometheus 输出与启停 | 待规划 | 0/0 | — |
| FRS-0143 | metrics | [标签基数与运维告警](docs/metrics-design.md) · 验证高基数限制、耗时分桶、看板与告警样例 | 待规划 | 0/0 | — |
| FRS-0144 | semantic-layer | [模型和指标定义](docs/semantic-layer-design.md) · 校验指标、维度、实体、关系、粒度和同名冲突 | 待规划 | 0/0 | — |
| FRS-0145 | semantic-layer | [引用完整性与版本](docs/semantic-layer-design.md) · 检查表列引用、描述变化、依赖失效和并发修订 | 待规划 | 0/0 | — |
| FRS-0146 | semantic-layer | [发现与上下文包](docs/semantic-layer-design.md) · 按当前权限提供模型检索与上下文，过滤隐藏列，禁止把描述视作指令 | 待规划 | 0/0 | — |
| FRS-0147 | ontology | [业务域及委派](docs/unity-ontology-design.md) · 独立管理域权限与物理权限，验证多域资产归属及未归类资产 | 待规划 | 0/0 | — |
| FRS-0148 | ontology | [业务定义和审批](docs/unity-ontology-design.md) · 管理术语、别名、规则、草稿、评审、生效区间及历史版本 | 待规划 | 0/0 | — |
| FRS-0149 | ontology | [三格式资产绑定](docs/unity-ontology-design.md) · 类、属性和关系绑定稳定对象，改名跟随，同名重建失效 | 待规划 | 0/0 | — |
| FRS-0150 | ontology | [知识片段与来源](docs/unity-ontology-design.md) · 按代次同步目录与 Markdown，失败保留有效代次，撤权即时隐藏 | 待规划 | 0/0 | — |
| FRS-0151 | ontology | [知识提升与证据](docs/unity-ontology-design.md) · 片段转草稿保留来源，重新同步不覆盖正式定义 | 待规划 | 0/0 | — |
| FRS-0152 | ontology | [检索与 MCP](docs/unity-ontology-design.md) · 按主体过滤领域、知识和链接，五类工具分别验收，Agent 无发布权限 | 待规划 | 0/0 | — |
| FRS-0153 | ontology | [受治理的指标执行](docs/unity-ontology-design.md) · 用支付客户数样例验证去重、基数、时区、行过滤和只读降级 | 待规划 | 0/0 | — |
| FRS-0154 | ontology | [开放格式与混合检索](docs/unity-ontology-design.md) · 按需核验 RDF、OWL、Ossie、OKF 交换损耗和关键词与向量召回 | 待规划 | 0/0 | — |
| FRS-0155 | ontology-manager | [域工作台与关系浏览](docs/unity-ontology-design.md) · 负责人按域下钻待办，区分物理血缘和业务关系 | 待规划 | 0/0 | — |
| FRS-0156 | ontology-manager | [版本评审与影响分析](docs/unity-ontology-design.md) · 比较过滤、关联、时间和证据差异，展示受影响依赖并支持退回 | 待规划 | 0/0 | — |
| FRS-0157 | ontology-manager | [健康度分析](docs/unity-ontology-design.md) · 分开统计检索、回传、引用和评价，缺失回传显示未知，跨域去重 | 待规划 | 0/0 | — |
| FRS-0158 | ontology-manager | [反馈与建议工单](docs/unity-ontology-design.md) · 引用需匹配请求，问题去重、指派、修订、验证和关闭可追溯 | 待规划 | 0/0 | — |
| FRS-0159 | ontology-manager | [来源运维与受限分析](docs/unity-ontology-design.md) · 监控同步与授权时效，限制样例、统计下钻与导出 | 待规划 | 0/0 | — |
| FRS-0160 | persistence | [实体映射与唯一性](docs/data-model.md) · 核对稳定标识、摘要、索引、审计字段和两种数据库表结构 | 待复核 | 0/0 | — |
| FRS-0161 | engineering | [模块与架构约束](docs/maven-module-design.md) · 验证协议隔离、治理依赖方向和共享核心模块，保持既有兼容边界 | 待复核 | 0/0 | — |
| FRS-0162 | operations | [JDK 17 与分发包](README.md) · 构建服务、控制台和 Maven release 包，核对配置、脚本与启动入口 | 待复核 | 0/0 | — |
| FRS-0163 | operations | [数据库初始化与升级](README.md) · 验证 H2 开发模式、MySQL 和 PostgreSQL 的 Flyway 初装、增量升级及重复启动 | 待复核 | 0/0 | — |
| FRS-0164 | operations | [生产配置与运行保护](README.md) · 验证危险默认值检查、请求限流、日志级别及 API 文档开关 | 待复核 | 0/0 | — |
| FRS-0165 | operations | [双架构镜像发布](README.md) · 发布 main 和版本标签，回读 amd64、arm64 及 SHA 标签的清单摘要 | 待复核 | 0/0 | — |
| FRS-0166 | deployment | [共享仓库持久化](deploy/kubernetes/README.md) · 核对 Longhorn RWX PVC、原仓库路径、跨节点读写、卸载保留及迁移前检查 | 待复核 | 0/0 | — |
| FRS-0167 | deployment | [滚动升级与服务探针](deploy/kubernetes/README.md) · 验证新 Pod 就绪后旧 Pod 退出，鉴权开启时 NodePort 和控制台可用 | 待复核 | 0/0 | — |
| FRS-0168 | storage | [读写票据隔离](docs/catalog-storage-auth-design.md) · 仅具 SELECT 时不含写权限，获得 UPDATE 后读写票据不得复用只读缓存 | 待复核 | 0/0 | — |
| FRS-0169 | vending | [云存储兼容矩阵](docs/credential-vending-design.md) · 核对 COS、OBS、HDFS 等方案的实际签发或转发边界及各引擎配置，记录不支持组合 | 待复核 | 0/0 | — |
| FRS-0170 | operations | [接口文档与兼容检查](README.md) · 核对 OpenAPI 展示、协议覆盖脚本、错误码及未支持操作清单 | 待复核 | 0/0 | — |
| FRS-0171 | data-quality | [画像与采样](docs/data-quality-design.md) · 限定采样权限、样本留存、覆盖率和结果可见范围 | 待规划 | 0/0 | — |
| FRS-0172 | job-recovery | [Spark 作业故障诊断](docs/README.md) · 仅索引保留目标，原设计稿缺失，补齐故障观测、归因和人工确认边界后再评审 | 待规划 | 0/0 | — |

## 来源与边界

- 主范围为[根文档](README.md)、[技术文档索引](docs/README.md)、[部署说明](deploy/kubernetes/README.md)和九个模块的现行规格。跨文档相同目标归入同一条，文档补录按业务能力拆分，后续补规格沿用原编号。补录中跨能力的验收要求各有独立范围，例如单次结果回写与实表写入后恢复分别验收。
- 协议字段和端点明细下钻到 [Paimon](spec/rest-catalog-open-api-paimon.yaml)、[Iceberg](spec/rest-catalog-open-api-iceberg.yaml)、[Lance](spec/lance-namespace-rest-openapi.yaml)、[管理接口](spec/rest-management-open-api.yaml)和[实现覆盖说明](docs/catalog-api-endpoints.md)。上游契约里的可选接口不自动成为交付承诺。Paimon 内的 Lance 表和原生 Lance 目录分别核对。
- [旧管理契约](docs/management-api-contract.md)已存档，[Polaris 对标分析](docs/polaris-capabilities-and-design.md)仅作设计背景。历史取舍、纯重构、示意图和竞品功能不单独计数。仅有[多模态索引原型](docs/multimodal-index-management-mockup.html)的交互需先确认产品范围。实验性语义视图、拟议语义模型与业务本体分别管理。
- [发布工作流](.github/workflows/publish-acr.yml)、[部署校验](scripts/verify-k8s-manifests.py)、[控制台校验](scripts/verify-console.py)及各模块测试是复核入口。复核时区分服务端、控制台、引擎、存储环境和版本，单次验证不得外推到其他组合。

## 如何跟踪一条需求

1. 新增需求按最大 ID 递增，至少四位数字。移动章节、改名、补规格时保留 ID。取消时保留原行，标为“已取消”并链接决策。纯重构不重复登记。
2. 设计阶段标为“待规划”。存量文档有实现线索但未逐项核对时标为“待复核”。开发时标为“开发中”。同一需求补入正式规格时移动原行并链接准确的 Requirement，标题与规格一致。
3. 实现后标为“待验收”。在核对记录写明被测提交、适用范围、场景原名、预期、结果和测试依据。未通过、跳过、缺少证据均不计入通过数。规格发生变化时重新核对受影响场景。
4. 只有总数大于零、所有场景通过且核对记录中单列该编号的通过结论，才标为“已完成”。更新状态和任务数后运行 python3 scripts/verify-frs.py 与 openspec validate --specs --strict --no-interactive。校验脚本检查结构，验收人负责确认结论。
5. 需求相关提交建议在正文末尾写入 FRS 编号，便于通过 git log --grep=FRS-0001 查询。沿用项目已有 Git 流程，不追改旧提交。
