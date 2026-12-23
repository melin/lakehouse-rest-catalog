# Lakehouse Catalog Realm 多租户与外部平台授权设计

> P0-A 已提供独立单域、实例发现和 V22 迁移。详见[当前行为](../openspec/specs/realm/spec.md)与[验收记录](frs/realm.md)。以下 LC-DP/3 是目标契约，[P0-B 单域服务端](frs/role-scope.md)支持角色子集和受管客户端，[P0-D 专属库模式](frs/realm-directory.md) 支持域运维、数据隔离和本域认证。共享进程、托管域 OIDC 和平台联验尚未交付。DataPeak 配套文档为 `docs/integration/lakehouse-catalog.md`。

**首要目标是让 Spark 和 Flink 能独立使用目录。** 同一服务允许外部平台通过受限客户端接入。Catalog 管理 Realm、应用、主体、角色、数据资源和委托，不托管企业组织模型。

## 现状与设计取舍

参见[身份认证与换票](console-auth.md)、[数据授权](authorization.md)和[三格式支持矩阵](frs/format-support-matrix.md)。当前目录前缀和角色名在实例内唯一，服务管理员按实例判定。本方案将实例内的身份和数据边界下沉到 Realm，现有实例升级后先保持单域。

借鉴 Apache Polaris 的[角色范围解析](https://github.com/apache/polaris/blob/28634d9a1505550ab6e267cd5ee91533c25e266b/runtime/service/src/main/java/org/apache/polaris/service/auth/internal/broker/TokenRequestValidator.java)和[激活角色计算](https://github.com/apache/polaris/blob/28634d9a1505550ab6e267cd5ee91533c25e266b/runtime/service/src/main/java/org/apache/polaris/service/auth/DefaultAuthenticator.java)。客户端上限、受管委托、直接授权收窄及策略保护由本项目另行设计，不恢复 Catalog Role 层级。

## 部署架构

**Catalog 独立部署，Realm 是实例内的安全域。** 一个实例可承载多个 Realm，每个 Realm 管理自己的主体、角色、应用、物理目录、策略和存储授权。每个物理目录只属于一个 Realm。独立 Spark、Flink 和第三方应用无需安装 DataPeak 或理解它的组织模型。

```mermaid
flowchart LR
  DP[DataPeak 管理 Workspace Binding] -->|目标域地址和身份引用| CE[CyberEngine-Next]
  CE --> RT[受管 Spark / Flink]
  RT -->|受限短票| A[a.catalog.example]
  SP[独立 Spark / Flink] -->|独立身份| B[b.catalog.example]
  subgraph LC[同一套 Catalog 服务]
    A --> RA[Realm A]
    B --> RB[Realm B]
    RA -->|realm_id A| DB[(元数据库)]
    RB -->|realm_id B| DB
  end
  RA --> SA[A 的存储身份与路径]
  RB --> SB[B 的存储身份与路径]
```

图示为目标共享模式。独立部署也使用相同的域内鉴权链路。部署选择如下。

| 模式 | 路由和隔离 | 开放条件 |
|---|---|---|
| 独立单域 | 安装时建立固定的 `DEFAULT` 域，旧地址和协议保持不变，显式错误域仍拒绝 | 默认模式，客户端无需新增参数 |
| DataPeak 首版托管 | 每租户独立服务，可多副本。隔离逻辑库、账号、密钥、存储身份、K8s Namespace、ServiceAccount 和网络 | 遵循 DataPeak FRS-0110。高隔离需求继续选专属实例 |
| BYOC / 私有化 | 通过 HTTPS 或私网登记既有服务。客户侧保管长期密钥、原始数据、结果和日志 | 核验归属、服务身份和能力，无需开通到 DataPeak 的反向通道 |
| 显式多域 | 多租户共享服务进程与元数据库，每租户在该实例独占一个 Realm，各域独立入口、密钥引用、存储权限和任务配额 | 全部隔离验收通过并经运营方显式启用。共享进程、数据库管理员及实例故障仍属于共同风险 |

同一租户的研发、生产、分析 Workspace 可绑定同域内不同目录，也可共享同一物理表。空间权限差异由绑定、客户端上限、委托及目录授权表达。禁止按空间自动创建 Realm。计算按租户、空间与信任等级隔离，Driver 不跨域或空间复用，未验证前也不跨主体复用。

## Realm 的解析和隔离

参考 Apache Polaris [生产配置](https://polaris.apache.org/in-dev/unreleased/configuration/configuring-polaris-for-production/)、[默认解析器](https://github.com/apache/polaris/blob/28634d9a1505550ab6e267cd5ee91533c25e266b/runtime/service/src/main/java/org/apache/polaris/service/context/DefaultRealmContextResolver.java)与[上下文配置](https://github.com/apache/polaris/blob/28634d9a1505550ab6e267cd5ee91533c25e266b/runtime/service/src/main/java/org/apache/polaris/service/context/RealmContextConfiguration.java)。Polaris 的默认解析器按配置校验域名标识，可要求提供请求头，允许省略时取配置列表首项。以下固定默认域、独立域入口和令牌绑定是本项目的设计选择。

1. **先确定目标域。** 同一域的 OAuth、OIDC 登录与回调、控制台、管理 API、三格式读写和存储取票使用同一入口。共享部署推荐为每个域分配 HTTPS 主机名，入口按[专属库路由契约](frs/realm-gateway.md)校验 TLS 和已登记的主机映射，清除外部转发头，由经过认证的网关注入唯一的内部域头（可配置为 `Polaris-Realm`）。后端禁止绕过网关。缺失、重复、未知、冲突的路由一律拒绝，不按首项或客户端参数猜测域。单域仅允许省略路由，不能用伪造头切换域。
2. **在域内认证。** 将入口映射为不可变的 `RealmContext(instanceId, realmId, realmRevision)`。域名仅用于路由，稳定 ID 不可复用。首次取票只在目标域查 clientId、主体和密钥。OIDC 按域校验 issuer、audience、state 和 subject 映射，控制台会话限定当前主机。认证失败不遍历其他域，不提供匿名域列表。
3. **每次访问重新核对。** Catalog 签发的访问票绑定 `realm_id`、实例受众和域修订。按已解析域选取可信密钥，验签后核对域、状态和修订，再计算角色与对象权限。换票、刷新、委托、回调和存储凭据不得切换域。其他域签发的票即使同名同角色也无效。缺少域声明的历史票只在原单域升级窗口内兼容，开启多域前全部失效。
4. **隔离管理权限。** 实例运维身份经独立管理入口创建域、指定初始域管理员、暂停、恢复和归档。域管理员仅管理本域资源。实例运维角色不自动获得域内数据读取权。域策略与签名、凭据加密密钥按域配置，禁止跨域取用。拒绝跨域授权、跨域血缘关联和存储根路径重叠。

例如 A、B 均有 `trade_reader` 和 `warehouse.ods.orders`。使用 A 的地址及客户端申请 `scope=PRINCIPAL_ROLE:trade_reader` 只能读 A 的授权表。换到 B 的地址继续使用 A 的票，在查询表之前即拒绝。修改 scope、prefix、workspaceId 或表 ID 都不能改变 Realm。

## 双方接入契约 LC-DP/3（草案）

本稿替代 LC-DP/2 草案，版本号用于两份设计对齐，不是已上线 API 版本。基线为 Lakehouse Catalog `1617e9c` 和 DataPeak ADR-009。未受管客户端首次省略 scope 仍按 ALL 处理。单域授权的实际接口及边界见 [P0-B](frs/role-scope.md)。共享 Realm、用户委托和平台联验仍在计划中。 能力缺失时禁用需要该能力的受管入口，不得用全权令牌替代。

### 职责与信任边界

| 系统 | 负责 | 不承担 |
|---|---|---|
| DataPeak | 租户与空间成员、Workspace Binding、逻辑名、使用上限、绑定修订、发布审批、执行身份选择 | 单方面授予目录数据权限 |
| Lakehouse Catalog | Realm、独立主体、Principal Role、OAuth Client 授权上限、票据和本地撤销状态、对象授权、行列策略、凭据与审计 | 空间成员、逻辑映射、绑定 CRUD、在线反向鉴权 |
| CyberEngine-Next | 按目标快照创建会话、隔离执行、传递受限票据与执行策略 | 持有用户完整密钥、按提交参数自行提权 |

平台只向目录提交通用客户端和授权引用。Catalog 不保存 Workspace Binding 副本，不以 workspaceId、bindingRevision、可伪造请求头或 SQL 别名作为放行依据。空间信息只用于平台管理和可选审计关联。普通请求、取票、换票、缓存命中和后台作业均不回调 DataPeak。

### 已有入口与复用范围

| 用途 | 现有入口 | 接入限制 |
|---|---|---|
| 数据目录 | Paimon、Iceberg 使用 `/v1/config`、`/v1/{prefix}/…`，Lance 使用 `/lance/v1/…` | 单个物理目录固定格式。保留 Iceberg 多级 Namespace 与 Lance 父目录，不把别名拼入底层对象路径 |
| 身份和授权 | `/api/management/v1/` 下的 principals、principal-roles、group-mappings、catalogs、policies，`/v1/{prefix}/permissions/{scopes,grant,revoke}` | 目录维护主体、数据权限与行列策略。OIDC 首次供给与 API 换票分开验证 |
| 令牌 | `POST /api/catalog/v1/oauth/tokens` | 现有客户端凭据及令牌交换可复用，现有换票沿用原主体，不能据此假定已支持外部空间委托 |
| 预览与管理 | `POST /api/console/v1/tables/{tableId}/preview`、`/console/` | 已有控制台入口，三格式分别验收。管理跳转走 SSO，不传长期密钥。控制台接口不作为稳定开放契约 |
| 质量 | `/api/management/v1/catalogs/{catalog}/quality/` 下的 rules、runs、schedules 和 `PUT runs/{id}/result` | 规则、运行申请和结果归目录，单次回写授权、幂等与计划归属须联验 |
| 血缘 | `POST /api/management/v1/lineage/runs`，同前缀查询 runs、tables、columns、column-edges | 使用实际运行快照，旧记录没有快照时明确不可用，不能以累计列边代替 |

### P0 角色范围与 OAuth Client 上限

沿用 `POST /api/catalog/v1/oauth/tokens`。参考 Polaris 的角色激活方式，scope 用空格分隔，可通过表单编码发送。下表定义本项目的扩展规则，不代表 Polaris 的全部行为。

| 请求 | 约定 |
|---|---|
| `PRINCIPAL_ROLE:trade_reader` | 仅激活该角色，角色名在当前 Realm解析为稳定 ID |
| `PRINCIPAL_ROLE:trade_reader PRINCIPAL_ROLE:shared_reader` | 激活两个角色，相同项去重。任一项不存在、未授予或超出客户端上限，整次拒绝 |
| 单独的 `PRINCIPAL_ROLE:ALL` | 兼容既有独立客户端。受管客户端禁止 ALL，ALL 与指定角色混用一律拒绝 |
| 首次取票省略 scope | 旧独立客户端保持默认值。受管客户端必须显式指定非空角色，禁止自动选全；新受限客户端默认不得使用 ALL |
| 换票或续期省略 scope | 继承原票角色上界，禁止回到 ALL。显式请求只能再缩小。原授权被撤销、修订失效或主体停用则拒绝 |
| 非法前缀、空角色、非法组合或越界 | OAuth 返回 `invalid_scope`。无效或已撤销的委托票据返回 `invalid_grant`，响应不泄露其他主体信息 |

1. 域管理员在本域为受限客户端配置独立的 clientId、允许的角色 ID 集合、可用授权方式、允许的主体、有效期上限、状态和策略修订。空集合表示不授权。管理端和运行端分离，运行客户端不能修改自身上限。DataPeak 只能在预授予的委托范围内收窄或撤销，扩大上限须目录侧授权。
2. 请求角色必须全部属于「主体当前角色 ∩ 客户端允许角色 ∩ 有效委托范围 ∩ 原票范围」。首次签发没有原票约束。受管令牌只激活明确请求的角色，不能通过改用另一客户端、续期、角色重建或修改受众扩大范围。角色权限变更后重验，扩大授权须重新审批并签发。
3. `client_credentials` 仅代表所认证的服务主体。个人委托须认证客户端并校验可信 subject_token、目标受众及已供给的主体映射；不得凭用户名代签。续期保持主体、客户端、授权引用与会话截止时间。OAuth 响应以 scope 回显实际激活的角色。
4. Catalog 每次访问在本地校验签名、发行方、realm_id、域修订、目标实例与受众、主体、clientId、有效期、授权 ID 和策略修订。再计算当前有效角色和对象权限。受限访问不叠加主体直授、管理员捷径或未激活角色的允许项。强制拒绝、隐藏列、行过滤、脱敏及 ABAC 仍按完整身份与策略校验，不能通过少选角色绕过。
5. 同一客户端内角色可以组合，必须验证组合后的实际权限。角色只能间接表达对象和动作范围。无法准确表达只读、单目录或条件限制时，拆分角色、客户端与会话，或拒绝接入。禁止将多个空间的角色合入同一票据。资源级 Scope 仅保留为后续评估项。

### 拟议管理接口

路径相对于 `/api/management/v1`。以下均为 Catalog 本地接口，只接受获授权的集成身份。无 Workspace API 或平台反查接口。

| 接口 | 输入与预期行为 |
|---|---|
| `GET /server-info` | 仅返回当前入口的 instanceId、realmId、realmRevision、realmMode（SINGLE / MULTI）、version、契约版本、roleScope、clientRoleLimit、delegationRevocation 及按格式、引擎和存储划分的能力。登记与发布前复查 |
| `GET /oauth-clients/{id}/policy`、`PUT /oauth-clients/{id}/policy` | 查询或按预期修订设置角色上限、主体限制、授权方式、最大期限、状态。返回 policyRevision，不返回密钥 |
| `PUT /delegations/{id}`、`GET /delegations/{id}`、`DELETE /delegations/{id}` | 创建、核对或撤销通用委托。记录 clientId、principalId、角色 ID、有效期、修订和状态。撤销保留终态，旧请求不能复活 |
| `POST /authorization/check` | 输入受限授权引用、对象 ID 或完整命名空间和动作，返回逐项 allowed、reason 和授权修订。禁止任意代查。预检不产生授权，执行时重验 |
| `POST /tables/{tableId}/preview` | 在同一受限身份下传入列、行数、快照及游标，按当前可见范围返回。每页重验，禁止失败后改用全权客户端 |

管理写操作携带 Idempotency-Key，按实例、域、调用方、动作、对象和键去重。同键异载荷返回 409，条件修订不匹配返回 412，超时先回查。认证失败返回 401，无权返回 403，越界对象统一隐藏为 404。本地授权状态不可确认时拒绝并返回 503。OAuth 入口使用 OAuth 错误格式。

### 撤权、故障和运行关联

DataPeak 在成员、绑定或任务身份失权时，先在本地拒绝新访问、派发与凭据领取，清除该作用域缓存，在同一事务写入 Outbox。主动向目录撤销相关委托，按授权 ID 重试和对账。目录提交撤销后各副本用权威修订拒绝旧票访问、续期与取票，缓存通知仅加速失效。无关空间的独立委托不受影响。

**平台禁用、目录撤销、存储旧票失效是三个时间点。** 平台无法送达撤销时标记“撤销处理中”，不得宣称全链路即时失效。受管委托设置不可由执行器自行延长的最晚截止时间，访问票及新发存储票不得越过委托上限。若存储最短期限不兼容，拒绝该路径。已签发存储票按后端实际撤销或自然到期记录。要求零传播窗口的场景在满足要求前不开放。

DataPeak 宕机时，独立客户端继续按目录本地授权工作。受管运行只能在既有委托期限和当前有效授权内继续；超过期限需平台重新批准。若绑定涉及共享角色，优先撤销对应委托，不能删除共享角色或其他空间的独立权限。

以 `(tenantId, workspaceId, runId, attempt)` 作为平台运行键。平台关联 instanceId、realmId、taskId、taskVersion、releaseId、各目录 bindingRevision、executionPrincipal、engineServiceId、jobCode、catalogRunId、clientId、delegationId 与 traceId。目录以稳定主体、授权引用和追踪号记录审计，不依赖平台业务键判权。回调核对签发范围、目标和尝试号，重复事件幂等，内容冲突拒绝，未知关联待核对。

## Catalog 内部实现边界

### 域生命周期与存量升级

- CONTROL 管理面提供 `PUT /api/operations/v1/realms/{realmKey}`、`GET` 同路径和 `PATCH` 状态变更。创建按请求号幂等，核对入口、密钥引用、存储范围和初始管理员后从 PROVISIONING 转为 ACTIVE。变更校验预期修订，状态与审计同事务持久化。DataPeak 常规集成身份无此权限。
- ACTIVE → PAUSED 时递增域修订，各副本在签发、访问和任务提交前核对权威状态，状态不明拒绝。停止新派发，撤销委托，隔离运行中任务并核对已签存储票到期时间。恢复到 ACTIVE 使用新修订和新票。归档前先暂停、排空、备份并核对存储引用。ARCHIVED 保留审计和标识，不自动删除物理文件。
- P0-D 以独立进程和数据库账号隔离业务库，域内保留单域表结构。后续如要支持共享业务库，元数据以 `realms(id, realm_key, state, revision, …)` 为根。域内表持有非空 realm_id，唯一约束覆盖域与 prefix、主体名、角色名或 clientId 等业务键，关联通过 `(realm_id, object_id)` 等复合外键校验同域。保留原全局对象 ID。列表、计数、批量更新、原生 SQL、按 ID 查询和删除都在数据库查询中限定域，禁止先全局分页再过滤。
- MySQL、PostgreSQL 在 V21 基线后新增 Flyway 迁移。先建默认域并增列，旧副本仅可写默认域。分批回填并核对数量、孤立引用、重复键及索引计划。全部副本升级且停止旧写入后复核增量，收紧非空与外键，移除隐式默认值，最后替换全局唯一约束。单域升级保留原管理员在默认域的权限，实例运维身份单独供给。
- 启用共享前备份并演练恢复，校验所有副本、异步工作进程及连接器均支持域隔离，关闭历史票兼容，轮换数据库账号并撤销旧版本连接权限。仅在单域且旧约束仍兼容时允许回退旧程序。出现多域数据后禁止直接降级或合并到默认域，须停写后用支持多域的版本恢复并核对增量。

### 后台执行与存储

独立部署已支持[FRS-0190 存储根分配与短期凭据](frs/realm-storage.md)。部署方应向各独立实例提供一致的根分配清单，分别配置签名与加密密钥。M08 已覆盖本机 MinIO 的实际存储操作。M18 仅验证存储根及票据隔离，M19 仅验证委托失效与票据期限。[FRS-0192、0193](frs/realm-work.md) 已验证专属库版本。下述共享域后台模型仍需平台联验。

任务、租约、Outbox、回调票、审计、限流和去重记录均带域标识。调度器按域配额领取，工作线程从持久化任务重建上下文，校验域修订、租约代次和对象归属，结束时清除上下文。缺域不得执行。清理前核对规范化存储根、有效引用及本域存储身份，无法确认则停止。日志记录域 ID、调用身份、结果和追踪号，禁止记录票据或密钥。

### 颁发与鉴权

- 在 ClientCredentialsService 与 TokenExchangeService 共用范围解析和子集检查，AccessTokenService 保留有效角色 ID、客户端、委托引用、修订与会话期限。RequestContext 传递不可变授权上下文。不得只写 JWT 字段而继续按全部角色计算。
- AuthorizationService 将允许项与强制约束分开。受限令牌仅从激活角色取得允许项，受限角色没有相应动作时直接拒绝。按完整身份评估强制策略，不能借角色选择移除限制。对无法安全拆分的管理员或直授权限，拒绝受限访问。
- 例如主体同时拥有研发读写与生产只读角色。研发客户端只允许研发角色。即使调用者手工指定生产 prefix、变更 Lance 父路径或使用已知表 ID，目录也要按同一上下文拒绝。无法隔离普通客户端或直接存储凭据时，不对外承诺空间隔离。
- 将 /v1/config、目录枚举、分页总数、按 ID 直查、DDL、管理接口、预览、历史版本和三个协议的存储取票纳入统一检查。签发前校验规范化路径、操作和有效期。禁止给无法执行强制策略的客户端签发可绕过策略的原始文件访问凭据。

### 缓存、后台任务与兼容

缓存、预览游标、会话和续期链按实例、域及其修订、主体、客户端、角色集合、委托及授权修订隔离；凭据另区分物理路径、动作和期限。修订变化后重验，不能仅等待缓存过期。定时任务、质量回写、扫描和维护恢复时重新加载授权，清理线程上下文，旧租约不得覆盖新尝试。共享表清理检查物理归属与历史引用。

既有独立安装无需配置平台。受管访问须显式启用，并限制可进入受管数据路径的客户端及身份，禁止无约束替代入口。滚动升级期间，旧副本若不能执行角色限制，禁止开启受限签发。回退前停止新签发、撤销受限委托并隔离不兼容的旧副本，禁止将未知范围解释成 ALL。

## 开发计划和开放条件

| 阶段 | 主责与交付 | 验收门槛 |
|---|---|---|
| P0-A 独立接入 | Catalog 建立默认 Realm、统一域上下文和存量迁移，保留原客户端行为，提供 Helm、实例发现和能力声明。DataPeak 登记专属或 BYOC 实例 | M01、M02、M20。无需 DataPeak 即可接入 Spark、Flink |
| P0-B 受限身份 | Catalog 同批完成 Role Scoped Token、OAuth Client 上限、换票不扩权、强制策略、委托撤销和凭据隔离 | M03～M08。仅能解析 scope 时不得声明支持 |
| P0-C 存储凭据保护与平台接入 | [FRS-0190](frs/realm-storage.md) 已在独立部署验收。 DataPeak 实现空间绑定、委托同步、目标发布及校准。目录补预检与预览契约。CyberEngine-Next 贯通执行身份和续期 | M09～M14。按端到端证据逐项开放，能力不足保持关闭 |
| P0-D 多域隔离（含共享开放前必需的 P1 项） | Catalog 已覆盖专属库域管理、数据和本地认证。[可信网关、专属库版本门禁](frs/realm-gateway.md)已验，[专属库任务与配额](frs/realm-work.md)已验，外部平台与实际执行集群联验另计。DataPeak 验证域登记和绑定 | M15～M21，M01～M14 中适用项在共享环境复测。未通过时仅开放单域专属部署 |
| P1 通用集成增强 | 评估资源级 Scope、独立存储位置与凭据授权、事件和运行诊断 | 以角色无法表达的真实场景决定范围，禁止放宽 P0 |

P0-A 至 P0-C 可在单域交付，P0-D 单独控制共享实例开放。涉及既有数据结构或公开协议的变更，实施前另行提交规格、升级与回退方案。

## Realm 需求追踪

两个项目独立编号。以下为 LC-DP/3 计划，联合用例允许覆盖多个需求，不能替代逐场景验收。M20 的双库迁移由 Catalog 单独负责。P1 的后台任务隔离与审计配额必须在开放共享部署前完成。

| 项目 | 需求 | 优先级 | 联合验收 |
|---|---|---|---|
| Catalog | FRS-0184 Realm 生命周期 | P0 | M16、M19 |
| Catalog | FRS-0185 Realm 路由与默认域 | P0 | M01、M02、M15 |
| Catalog | FRS-0186 Realm 数据隔离 | P0 | M06、M13、M17 |
| Catalog | FRS-0187 Realm 身份认证 | P0 | M05、M16、M19 |
| Catalog | FRS-0188 角色范围令牌 | P0 | M03、M04、M05、M06 |
| Catalog | FRS-0189 客户端授权上限与委托 | P0 | M03、M04、M07、M10、M12 |
| Catalog | FRS-0190 Realm 存储凭据保护 | P0 | M08、M18、M19 |
| Catalog | FRS-0191 默认域存量迁移 | P0 | M01、M20 |
| Catalog | FRS-0192 Realm 后台任务隔离 | P1 | M12、M14、M18、M19 |
| Catalog | FRS-0193 Realm 审计与配额 | P1 | M07、M14、M19、M21 |
| DataPeak | FRS-0110 租户服务隔离 | P0 | M01、M02、M15～M19、M21 |
| DataPeak | FRS-0215 Realm 登记与归属 | P0 | M02、M15、M21 |
| DataPeak | FRS-0216 空间绑定的域约束 | P0 | M09、M10、M11、M12、M21 |
| DataPeak | FRS-0217 受限客户端与角色令牌 | P0 | M03、M04、M05、M06、M08、M16 |
| DataPeak | FRS-0218 域撤权与运行隔离 | P0 | M07、M08、M12、M13、M14、M17、M18、M19 |

## 联合验收矩阵

下表为联合计划。单域独立验证结果见 [P0-A](frs/realm.md) 与 [P0-B](frs/role-scope.md)，未覆盖部分继续待验。准备企业 A、B 的两个独立实例，另备一个含 A、B 两域的共享实例，均创建同名目录。A 配置研发、受保护生产及分析空间，B 仅给同一用户只读角色。另备普通用户、生产 SA、独立客户端和受限客户端。MySQL、PostgreSQL 分别验证安装与升级。按 Paimon、Iceberg、Lance 及 Spark 3.5/4.1、Flink 1.20/2.3 已声明的组合验证，不支持的组合验证明确拒绝。

| 编号 | 操作 | 预期与证据 |
|---|---|---|
| M01 | 不安装 DataPeak，直接使用 Spark、Flink 和旧客户端取票、读写、续期 | 无空间参数和平台网络请求，独立客户端原行为不变 |
| M02 | 重试实例供给，尝试跨企业复用域名、同名主体、令牌和表 ID | 专属实例或同一实例内同一域不能登记给两租户，错受众和越界访问拒绝，低版本能力可识别 |
| M03 | 申请单角色、多角色、重复项、空值、ALL 混用及未授予角色 | 核对回显 scope 和实际可读写对象，非法请求整体拒绝 |
| M04 | 主体兼有研发和生产权限，用研发客户端申请生产角色、ALL 或省略 scope | 上限生效；普通票、伪造主体和管理入口不能绕过限制 |
| M05 | 原票省略范围续期、主动缩小、请求扩权、更换客户端、角色同名重建 | 只继承或收窄；旧授权不可恢复，委托截止时间不延长 |
| M06 | 使用直授、管理员、少选脱敏角色及跨范围缓存访问同一表 | 无额外权限；行过滤、隐藏列、脱敏及 ABAC 始终有效，核对真实结果 |
| M07 | 两副本预热后撤权、模拟通知丢失及平台离线 | 记录平台冻结、目录确认和旧票拒绝时间；受限委托到期停止，独立应用及其他有效委托不受影响 |
| M08 | 只读票写入、跨路径申请凭据和直读、撤权后刷新旧票 | 无写凭据或越界文件；用真实存储记录旧票自然到期或实际撤销，模拟证据单列 |
| M09 | 两空间同名 warehouse、多目录联查、Iceberg 多级路径和同名字面量 | 检查计划与物理 ID，字面量不变，映射缺失或权限组合过宽阻断 |
| M10 | 绑定响应丢失、重复同步、同键异内容、审批后变更修订 | 回查后幂等恢复，冲突显式失败，旧发布阻断，旧响应不得复活委托 |
| M11 | 当前空间及跨空间发布、跨企业发布、自审、回滚 | 双端授权有效才生效，跨企业和违规自审拒绝，回滚走新单 |
| M12 | 本人调试、专用 SA 失权、重跑、Flink 恢复、跨空间借用 Driver | 不回退身份，恢复重验，隔离会话、日志及结果 |
| M13 | 预览游标、导出、SQL、已开放的 Python/JAR 路径和历史血缘 | 复查当前授权，结果与策略一致，无权限时拒绝，旧快照缺失明确提示 |
| M14 | 重放质量、扫描和血缘回调，模拟维护接管、并发写入 | 同次幂等、伪造拒绝、有效文件受保护，按运行与委托引用关联审计 |
| M15 | 单域省略路由，多域缺失、重复、伪造或冲突头，直连后端 | 仅合法入口可达目标域，无默认回退或域枚举，三协议初次发现与续期均覆盖 |
| M16 | 同名客户端、主体及角色跨域取票，交换旧票、OIDC 回调和控制台会话 | 校验发行方、域、受众及修订，跨域失败，域管理员和实例运维身份无隐式跨域读权 |
| M17 | 两域同名目录、表和策略，交叉使用 ID、游标、缓存、授权及血缘 | 列表及总数仅含本域，越界对象不可见，写入和跨域关联失败，核对数据库记录 |
| M18 | 交错执行扫描、质量、维护，复用线程、重放回调、抢占租约，申请重叠存储根 | 无跨域派发、去重冲突或误删，真实存储验证越界读写及刷新拒绝 |
| M19 | 双副本暂停、丢失通知、恢复和归档，重放旧票和旧任务 | 旧修订不恢复，其他域正常，核对停止派发、存储票到期和审计记录 |
| M20 | 双库空库安装、V21 有数据升级、混合副本、回填中断和备份恢复 | 原 ID、权限及数据一致，约束拒绝跨域引用，部署门禁阻止旧程序连接多域库，记录锁等待与恢复耗时 |
| M21 | 两租户登记同实例不同域，重复登记同域、篡改绑定、切换入口后恢复作业 | 仅通过隔离验收的共享部署允许不同域，同域冲突与目标漂移阻断，核对发布及执行快照 |

证据记录双方提交号、引擎和连接器、数据库与存储版本、脱敏请求、实际结果、运行 ID、追踪号和撤权时间线。未执行、跳过或仅静态检查均不计入业务验收通过数。
