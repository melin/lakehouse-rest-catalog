# 单域角色范围令牌与客户端授权上限

适用于 FRS-0188 和 FRS-0189。目录独立签发、验证和撤销。当前一个 OAuth client 关联一个服务主体。为受管任务创建专用主体，不要复用控制台管理员、静态令牌、OIDC 用户或其他登录身份。

## 何时启用

`lakehouse.rest.auth.role-scope-enabled` 默认关闭。它控制 OAuth 客户端能否按角色申请令牌，普通 RBAC 和 Realm 隔离可以独立使用。

- **保持关闭**。本地开发、只使用静态令牌，或 Spark、Flink 作业各有专用服务主体且权限已经合适时，无需额外指定角色。
- **建议开启**。多个任务共享服务主体，需要按任务选择角色，或接入平台需要设置客户端授权上限、签发短期委托时启用。先确认取票方能传递 scope 和策略要求的委托 ID。

例如，服务主体同时拥有 `reader` 和 `writer`。开启后，查询任务可以申请 `scope=PRINCIPAL_ROLE:reader`，读写任务可以申请 `scope=PRINCIPAL_ROLE:reader PRINCIPAL_ROLE:writer`。角色名必须与实际分配的角色一致。

**如果查询任务不能获得写权限**，给它配置只允许 reader 的专用客户端，或由平台保管共享客户端密钥并强制每次取票提供受限委托。仅让任务自行填写 scope 无法强制限权。

| 首次使用 client_credentials 取票 | 省略 scope 或申请 `PRINCIPAL_ROLE:ALL` | 指定角色 |
| --- | --- | --- |
| 关闭，未绑定策略 | 沿用主体原有权限 | 拒绝 |
| 开启，未绑定策略 | 沿用主体原有权限 | 只能选择已分配的角色 |
| 开启，已绑定策略 | 拒绝 | 须符合有效策略和委托要求 |
| 关闭，已绑定策略 | 拒绝 | 拒绝 |

## 启用和回退

1. 备份数据库。全部副本升级到支持角色范围校验的版本，数据库至少完成 V23 迁移，共享数据库、签名密钥和配置。新增表 `lakehouse_oauth_binding` 保存策略、委托和请求回执，不存客户端密钥或访问令牌。
2. 保持认证和授权开启，设置 `lakehouse.rest.auth.role-scope-enabled=true`。该开关默认关闭。管理员读取 `GET /api/management/v1/server-info`，核对各副本实例 ID 一致且 roleScope、clientRoleLimit、delegationRevocation 都为 true。
3. 旧版本不了解客户端上限。完成全副本切换后再配置受管客户端。关闭开关会拒绝受限票和新的角色申请，已绑定客户端不能借此恢复 ALL。降级前先停用受管主体、撤销委托并等待旧凭据失效。保留 V23 表与回执，禁止通过删除绑定解除限制。

## 管理流程

下列路径均相对 `/api/management/v1`。使用已认证服务管理员身份，写入时携带 `Idempotency-Key`。同一操作者、动作、对象与请求键的内容必须一致。冲突返回 409，修订不匹配返回 412。并发冲突后先回查再决定是否重试。

1. 通过既有管理接口为服务主体分配角色。查询 `GET /oauth-clients/{clientId}/roles`，使用返回的 principalId 和 rolesById 中的稳定 ID。
2. 向 `PUT /oauth-clients/{clientId}/policy` 提交下列 JSON，使用实际 ID。首次 expectedRevision 为 0，后续从同路径 GET 读取 policyRevision。每次修改都会使旧票和旧委托失效。停用时设置 enabled 为 false。角色成员或授权记录变化后需要重新核准上限。

```json
{"principalId":"svc-id","roleIds":["reader-id"],"maxTtlSeconds":900,"allowExchange":true,"requireDelegation":true,"enabled":true,"expectedRevision":0}
```

3. 通过 `PUT /delegations/{id}` 创建委托，提交 clientId、principalId、roleIds、policyRevision 和 expiresAt。期限使用 Unix 秒，必须在未来且不超过策略上限（1 至 86400 秒）。委托 ID 不可复用。GET 回查，DELETE 终止。重放创建请求会返回当前撤销状态。
4. 向 `POST /v1/oauth/tokens` 或 `/api/catalog/v1/oauth/tokens` 提交 client_credentials、客户端凭据、`scope=PRINCIPAL_ROLE:reader` 和 `delegation_id`。多个角色用空格分隔，最多 32 个不同角色。任一角色不合法则整次拒绝。受管客户端首次不得省略范围或申请 ALL。未绑定客户端保留原默认值。
5. token-exchange 使用 subject_token，省略 scope 继承原范围，显式指定只能收窄。续期不延长原授权截止时间。受限票使用独立发行方，绑定实例、域、主体、角色与授权修订。仅用于数据协议和读取策略解析结果，不能用于管理授权。对象允许项仅来自激活角色，行列策略仍使用完整主体身份。

## 验收边界

RoleScopeTests 覆盖角色集合、直授隔离、管理入口、真实表的行过滤和脱敏策略解析、同名重建、策略及授权变化、委托期限、重放和失效。TokenExchangeTests 和 DefaultRealmTests 覆盖原客户端与默认开关。

每次本地令牌认证都读取数据库，撤销约束提交后开始的新请求。已在执行的操作和外部已签发的存储凭据不会被追回。受限请求拒绝返回静态密钥或超过授权截止时间的临时密钥。本机 MinIO 的后续验证见 [P0-C](realm-storage.md)。共享多域、用户代办、DataPeak 联合发布、跨引擎结果与任务恢复、真实云存储撤权仍需分别验收，见[联合矩阵](../multi-tenancy-design.md)。

JDK 17 使用 `mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true package` 完成构建，复用控制台静态资源。上游 5 项通过，服务端 1066 项中 1059 项通过，0 失败，0 错误。跳过的 7 项来自 RemoteSensitivityLiveTests、CoordinationLiveTests、RealmMigrationLiveTests、GovernanceMigrationLiveTests。本轮额外执行的双库双副本 HTTP 验收见下文，未重跑历史版本升级套件。

## 双副本复验步骤

使用 JDK 17 和 prod 配置，分别在 MySQL 8.0、PostgreSQL 16 的临时空库启动两个独立 JVM。首个副本执行 V1 至 V23，第二个副本打开同库，核对实例 ID。以下步骤不依赖平台回调或缓存通知。

1. A 创建专用服务主体与无数据权限的 reader 角色并分配。B 查询稳定 ID。A 写入只允许 reader 的策略，上限 600 秒，允许换票且必须委托。
2. 分别对两个不同委托在 A、B 重放相同创建请求，截止时间为当前时间加 450 秒。相同请求成功，改动截止时间并沿用请求键返回 409。
3. A 分别取票，B 分别换票并访问 `/v1/paimon/databases`。两个请求均通过认证，因角色未授予 LIST 返回 403。允许 LIST 的正向用例见 RoleScopeTests。
4. A 撤销第二条委托后，B 首次使用其换发票返回 401，换票返回 400 invalid_grant。B 重复撤销和重放原创建请求均得到 revoked=true。第一条委托继续换票成功。

| 数据库 | 两副本结果 | 发出 DELETE 至收到 B 首次 401 |
| --- | --- | ---: |
| MySQL 8.0 | 通过 | 196 ms |
| PostgreSQL 16 | 通过 | 969 ms |

单次观测包含两次 HTTP 往返、数据库事务和本机调度。测试未测量传播延迟分布，不能据此承诺撤销 SLA。
