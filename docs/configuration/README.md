# 服务端配置参考

[文档首页](../README.md) · [生产环境变量](../operations/README.md#生产配置) · [对象存储接入](../integration/object-storage.md) · [Realm 部署](../realm-provisioning.md)

下表按 [RestServerProperties.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/RestServerProperties.java) 的字段列出 `lakehouse.rest` 配置。默认值取自[随包 application.yml](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application.yml)，部署时可由环境配置或启动参数覆盖。`[]` 在路径中表示列表元素，映射按一个配置项列出。Java 字段初始值只在没有外部绑定时适用。

例如，认证、授权和 OIDC 在 Java 中初始为关闭，随包配置均开启。部署前请替换开发账号、管理员名单、存储加密密钥和 OIDC 本机地址。已有密文的数据库应按密钥轮换流程迁移。

各运行环境的覆盖值见[服务端配置文件](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources)。

## 目录与认证

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.default-prefix` | `paimon` | `GET /v1/config` 未指定 warehouse 时的 prefix |
| `lakehouse.rest.default-warehouse` | `file:///tmp/paimon-warehouse` | 默认仓库位置 |
| `lakehouse.rest.auto-create-catalog` | `true` | 未登记 prefix 是否自动登记 |
| `lakehouse.rest.default-catalog-format` | `PAIMON` | 新建目录未指定格式时采用的表格式，可选 PAIMON、ICEBERG、LANCE。已有目录保持原格式。 |
| `lakehouse.rest.path-template` | `{warehouse}/{database}.db/{table}` | 表路径模板 |
| `lakehouse.rest.default-page-size` | `100` | 默认分页大小 |
| `lakehouse.rest.max-page-size` | `1000` | 分页大小上限 |
| `lakehouse.rest.auth.enabled` | `true`（服务端 application.yml） | 是否要求数据接口带 Bearer 令牌（`/v1/**`、`/api/catalog/v1/**`、`/api/management/v1/**`） |
| `lakehouse.rest.auth.role-scope-enabled` | `false` | OAuth 按角色签发令牌。共享主体需按任务收窄权限时开启，专用主体已有合适权限时可保持关闭。需同时启用认证和授权。见[角色范围与客户端授权上限](../frs/role-scope.md)。 |
| `lakehouse.rest.auth.principal` | `anonymous` | 认证关闭或未带令牌时使用的主体名 |
| `lakehouse.rest.auth.tokens` | 空 | 允许的静态令牌列表（给机器用）；**配置了才会在登录页出现「静态令牌」页签** |
| `lakehouse.rest.auth.token-principals` | 空 | 静态令牌 → 主体名映射；未登记时退化为「令牌即主体名」（审计列放不下的长度会记摘要） |
| `lakehouse.rest.auth.access-token.ttl` | `1h` | 单张访问令牌的默认有效期。 |
| `lakehouse.rest.auth.access-token.issuer` | `paimon-rest` | 令牌的签发者 iss。 |
| `lakehouse.rest.auth.access-token.max-session` | `0s` | 整条续期链的最长时长，0 表示不限。超时后拒绝换票，已有令牌仍按各自期限到期。 |
| `lakehouse.rest.auth.access-token.signing-key` | 空 | HS256 签名密钥，Base64 且解码后 ≥32 字节；**留空则每次启动随机生成**（多实例互不认、重启掉线），生产必须配 |
| `lakehouse.rest.auth.access-token.signing-key-id` | 空 | 上面那把钥匙的标识，写进令牌头部当 `kid`。**留空则头部不写 `kid`**（单密钥部署不需要）；配了它才能做到「轮换不停服」，见 9.1「轮换签名密钥」 |
| `lakehouse.rest.auth.access-token.verify-only-keys` | 空 | 只验不签的旧钥匙 `kid → Base64`。**只在轮换窗口里配**，旧票全部到期后删掉 |
| `lakehouse.rest.auth.console.required` | `true` | 浏览器进控制台是否必须先登录。**只作用于控制台界面与 `/api/console/v1/**`，不是安全边界** |
| `lakehouse.rest.auth.console.password.enabled` | `true` | 允许用配置里的用户名 + 密码换访问令牌 |
| `lakehouse.rest.auth.console.password.users` | `admin: admin` | 控制台账号表（明文，可写 `${ENV_VAR}`）；**生产必须改**，启动日志会告警 |
| `lakehouse.rest.auth.console.password.principals` | `admin: root`（Java 初始为空） | 账号名 → 主体名映射；未登记时两者同名。自带配置映射到服务管理员 `root`，使本地开发能看到 catalog 列表；**生产要删掉这行**（详见 [`console-auth.md`](../console-auth.md) §9） |
| `lakehouse.rest.auth.console.password.rate-limit.enabled` | `true` | 启用该登录方式的失败限速。 |
| `lakehouse.rest.auth.console.password.rate-limit.window` | `1m` | 失败次数统计窗口。 |
| `lakehouse.rest.auth.console.password.rate-limit.max-failures` | `5` | 一个窗口允许的失败次数。Java 初始值为 10。 |
| `lakehouse.rest.auth.console.client-credentials.enabled` | `true` | 允许用主体 `clientId` / `clientSecret` 换访问令牌 |
| `lakehouse.rest.auth.console.client-credentials.rate-limit.enabled` | `true` | 启用该登录方式的失败限速。 |
| `lakehouse.rest.auth.console.client-credentials.rate-limit.window` | `1m` | 失败次数统计窗口。 |
| `lakehouse.rest.auth.console.client-credentials.rate-limit.max-failures` | `10` | 一个窗口允许的失败次数。 |
| `lakehouse.rest.credential.realm-roots` | `{}` | 按实例与域分配允许的存储根 URI 列表。键为 `<实例 UUID>-<Realm ID>`。托管域缺少根路径时拒绝签发。 |
| `lakehouse.rest.credential.ttl-seconds` | `3600` | 数据访问令牌有效期 |
| `lakehouse.rest.credential.providers` | `["s3-token", "azure-sas", "oss-sts"]` | 凭据签发器列表。GCS 需显式加入 `gcs-downscope`。关闭前检查依赖目录，已声明角色的目录不能靠禁用签发器恢复长期密钥转发。 |
| `lakehouse.rest.credential.cache-expire-ratio` | `0.15` | 临时凭据缓存保留比例。非正数回退到 0.15，超过 1 按 1 计算。 |
| `lakehouse.rest.credential.session-tags` | `false` | AssumeRole 时带 `lh:principal` / `lh:scope` / `lh:access`。**开启前**角色信任策略要放行 `sts:TagSession` |
| `lakehouse.rest.credential.retry-attempts` | `3` | 云侧**限流**时的尝试次数（含第一次）。权限错 / 网络错不重试 |
| `lakehouse.rest.credential.retry-backoff-millis` | `200` | 限流重试的首次退避，之后翻倍，单次上限 2s |
| `lakehouse.rest.credential.throttle-cooldown-seconds` | `10` | 重试耗尽的冷却：这段时间该 provider 直接 503、不再打云。连续失败翻倍（上限 6 倍），一次成功清零 |
| `lakehouse.rest.credential.require-catalog-signer` | `false` | 开启时要求目录自带签发身份，不能回退到服务进程的工作负载身份。 |

## 控制台 OIDC 登录

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.auth.console.oidc.enabled` | `true` | 启用外部身份提供方登录，详见[控制台认证](../console-auth.md)。 |
| `lakehouse.rest.auth.console.oidc.issuer-uri` | `http://localhost:8081/realms/master` | 签发者地址，服务端从此处发现登录端点和公钥地址。 |
| `lakehouse.rest.auth.console.oidc.client-id` | `lakehouse-rest-catalog` | 身份提供方登记的公开客户端标识。 |
| `lakehouse.rest.auth.console.oidc.redirect-uri` | `http://localhost:8080/console/auth/callback` | 登录回调地址，须与客户端登记值一致。 |
| `lakehouse.rest.auth.console.oidc.post-logout-redirect-uri` | `http://localhost:8080/console/login` | 登出后的浏览器返回地址。 |
| `lakehouse.rest.auth.console.oidc.scope` | `openid profile email` | 请求的身份范围，以空格分隔。 |
| `lakehouse.rest.auth.console.oidc.principal-claim` | `sub` | 作为主体标识的声明。 |
| `lakehouse.rest.auth.console.oidc.audience` | 空字符串 | 预期受众，留空时不额外限制 aud。 |
| `lakehouse.rest.auth.console.oidc.metadata-cache-ttl` | `10m` | 发现文档缓存时间。 |
| `lakehouse.rest.auth.console.oidc.jwks-cache-ttl` | `1h` | 验签公钥集缓存时间。 |
| `lakehouse.rest.auth.console.oidc.clock-skew` | `60s` | 校验令牌有效时间时允许的时钟偏差。 |
| `lakehouse.rest.auth.console.oidc.group-claim` | `groups` | 用户组声明。 |
| `lakehouse.rest.auth.console.oidc.display-name-claim` | `email` | 显示名来源，不用于授权。 |
| `lakehouse.rest.auth.console.oidc.sync-mode` | `on-login` | 登录时同步组与角色。 |
| `lakehouse.rest.auth.console.oidc.auto-provision` | `true` | 首次登录时自动创建主体。 |
| `lakehouse.rest.auth.console.oidc.allow-adopt-local` | `false` | 允许接管同名本地主体，默认禁止。 |
| `lakehouse.rest.auth.console.oidc.allowed-email-domains` | `[]` | 允许的邮箱域名，空列表表示不限。 |
| `lakehouse.rest.auth.console.oidc.default-roles` | `[]` | 单点登录用户的基线角色。 |

## 预置目录与仓库访问

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.initial-catalog.prefix` | `paimon` | 预置目录前缀，留空则不预置。 |
| `lakehouse.rest.initial-catalog.warehouse` | `file:///tmp/paimon-warehouse` | 预置目录的仓库位置，与默认仓库分别配置。 |
| `lakehouse.rest.initial-catalog.format` | 空字符串 | 留空继承 default-catalog-format，仅创建时生效。 |
| `lakehouse.rest.initial-catalog.databases[].name` | `default` | 预置数据库名。 |
| `lakehouse.rest.initial-catalog.databases[].options` | `{owner: paimon}` | 预置数据库的属性映射。 |
| `lakehouse.rest.file-browser.enabled` | `true` | 允许授权用户浏览仓库。关闭不影响引擎读写。 |
| `lakehouse.rest.file-browser.max-entries` | `1000` | 单次目录列举返回的条目上限。 |
| `lakehouse.rest.storage-probe.per-minute` | `6` | 每个主体在滑动 60 秒窗口内的探测上限，失败也计数。 |

## 表元数据物化

将 Schema 写入 Paimon 表目录的流程见 [Spark 接入示例](../spark-paimon-rest-e2e.md) 第 4 节。

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.table-metadata.enabled` | `true` | 建表 / 改表 / 回滚 schema 时是否写 `<table>/schema/schema-<n>`，以及提交 / 回滚快照时是否写 `<table>/snapshot/snapshot-<n>`。关掉只对「服务端刻意不持有仓库写权限」的部署有意义：此时用 REST catalog 读写仍正常（读路径也走服务端），但绕开服务端直接看仓库是一张没有元数据的表 |
| `lakehouse.rest.table-metadata.fail-on-error` | `false` | 物化失败时是否让请求失败（500 且事务回滚）。默认尽力而为，只记 WARN；打开后建表与提交快照会因仓库不可写而直接失败，适合「宁可建不出表，也不要有表写着写着写不进去」的部署 |
| `lakehouse.rest.table-metadata.purge-on-drop` | `false` | `DROP TABLE` 时是否连表目录一起删。默认只删元数据、保留数据；关着时「删表 → 同名重建」会撞 `Schema in filesystem exists, creation is not allowed.`，需手工清目录或把这一项打开。只删非外部表 |

仓库在对象存储上时，服务端自己也需要对应 scheme 的 FileIO 实现
（`paimon-core` 只带 `file` / `hdfs` / `viewfs`），详见上述文档第 4.2 节。

HDFS、腾讯云 COSN、华为云 OBS 的配置项、服务端插件、取票限制及 Spark 3.5 / 4.1 加载结果见[存储兼容矩阵](../frs/p0-storage-matrix.md)。

## 管理面授权（RBAC）

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.authorization.enabled` | `true` | 启用接口授权校验，须配合认证。 |
| `lakehouse.rest.authorization.service-admins` | root、admin、开发环境 OIDC 主体 | 服务管理员名单，Java 初始仅含 root。生产环境请覆盖整个列表。 |
| `lakehouse.rest.authorization.bootstrap-principal` | `root` | 启动时预置的引导主体；留空则不预置 |
| `lakehouse.rest.authorization.bootstrap-principal-role` | `service_admin` | 启动时预置的引导角色链 |

管理面启动时会预置：引导主体、引导 principal role，以及各 catalog 的 `catalog_admin` 角色。
没有这条引导链，全新部署里没有任何主体能创建第一个主体。

## 存储认证与访问边界

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.storage.authentication.allow-static-credentials` | `true` | 默认允许按存储策略使用静态凭据。禁止长期密钥直发时设为 false。 |
| `lakehouse.rest.storage.authentication.allow-legacy-identity-import` | `false` | 默认禁止旧管理客户端导入缺少身份信息的历史元数据，仅在迁移无凭据记录时按需开启。 |
| `lakehouse.rest.storage.authentication.allow-workload-identity` | `false` | 默认禁止使用平台工作负载身份。启用后仍须配置对应云的身份来源与授权范围。 |
| `lakehouse.rest.storage.authentication.allow-custom-endpoint` | `false` | 默认禁止自定义存储端点。开启后仍须匹配端点白名单。 |
| `lakehouse.rest.storage.authentication.allow-http-endpoint` | `false` | 默认禁止自定义端点使用明文 HTTP，受信内网确需兼容时才开启。 |
| `lakehouse.rest.storage.authentication.require-session-policy` | `true` | 默认要求角色会话附带权限策略，禁止客户端自行省略策略。 |
| `lakehouse.rest.storage.authentication.workload-provider` | 空字符串 | AWS 工作负载身份来源，默认留空。可选 IRSA、EKS_POD_IDENTITY 或 EC2。 |
| `lakehouse.rest.storage.authentication.oss-workload-provider` | 空字符串 | 阿里云 OSS 工作负载身份来源，默认留空。可选 ACK_RRSA 或 ECS_RAM。 |
| `lakehouse.rest.storage.authentication.obs-iam-token-file` | 空字符串 | 华为云 OBS 使用的 IAM 令牌文件路径，默认留空。由部署方挂载并轮换。 |
| `lakehouse.rest.storage.authentication.cos-cam-credentials-file` | 空字符串 | 腾讯云 COS 使用的 CAM 临时凭据 JSON 文件路径，默认留空。由部署方挂载并轮换。 |
| `lakehouse.rest.storage.authentication.azure-managed-identity` | `false` | 默认不使用 Azure 托管身份。 |
| `lakehouse.rest.storage.authentication.gke-workload-identity` | `false` | 默认不使用 GKE 工作负载身份。 |
| `lakehouse.rest.storage.authentication.allowed-endpoints` | `[]` | 自定义端点的完整 URL 白名单，默认空列表。地址须包含协议。 |
| `lakehouse.rest.storage.authentication.allowed-sts-endpoints` | `[]` | 自定义 STS 端点白名单，默认空列表。端点还须位于 allowed-endpoints 中。 |
| `lakehouse.rest.storage.authentication.realm-endpoints` | `{}` | 按“实例 UUID-Realm ID”限定可用端点 URL 列表，默认空映射。托管域必须显式授权。 |
| `lakehouse.rest.storage.authentication.role-locations` | `{}` | 平台身份授权标识到允许访问的存储根 URI 列表，默认空映射。角色和路径须成对授权。 |
| `lakehouse.rest.storage.authentication.tenant-roles` | `{}` | 按“实例 UUID-Realm ID”限定可用的角色或授权标识，默认空映射。托管域不继承其他域的授权。 |

自定义 STS 地址须同时满足通用端点、STS 端点及适用的 Realm 限制。启用 HTTP 不会绕过白名单。
`realm-endpoints` 和 `tenant-roles` 使用与 `credential.realm-roots` 相同的键。平台身份还需通过 `role-locations` 授权目标路径，启用 `credential.require-catalog-signer` 时不能依靠平台工作负载身份签发。

## 存储与凭据

部分配置参考 Polaris 1.8.0 的
[Storage & Credentials](https://polaris.apache.org/releases/1.8.0/configuration/configuration-reference/#storage--credentials)
一节。以下使用本服务的配置前缀 `lakehouse.rest`。

> **对象存储凭据不在配置文件里。** AK/SK、Azure 的服务主体（`clientId` / `clientSecret`
> 与 `authority` / `scope`）、GCS 的服务账号 JSON、OSS 要 assume 的 `roleArn` 与
> `stsEndpoint`，全部写在**创建 catalog 的表单**上、落进 `storageConfigInfo`，
> 以 `credential-secret-key` 加密后存库，对外只回 `******`。
> 理由很简单：每个 catalog 的存储配置不一样——一个服务端同时挂生产桶与测试桶时，
> 这两组密钥的签发人、轮转周期、失效方式都不同，塞进同一份 yml 之后只有
> `storageName` 这一个额外字段能区分「这次该用哪把钥匙」，而它只是把
> 「配置在哪个桶」的答案挪了个位置，没有消除「全局配置里躺着别人的密钥」这件事本身。
> 因此下表里只剩加密密钥与连接参数；Terraform / Helm 之类的部署清单里也不要再放凭据。

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.storage.credential-secret-key` | 已配置（开发值） | catalog 自带凭据的落库加密密钥，Base64 且解码后**恰好 32 字节**；留空则关闭凭据落库，见下方说明 |
| `lakehouse.rest.storage.credential-secret-key-previous` | 空 | 上一把加密密钥，只在**轮换期间**配置，仅用于解密旧密文 |
| `lakehouse.rest.storage.clients-cache-max-size` | `100` | 保留项，见下方说明 |
| `lakehouse.rest.storage.max-http-connections` | `20` | 保留项，见下方说明 |
| `lakehouse.rest.storage.read-timeout` | `30s` | 读取超时；正数校验 |
| `lakehouse.rest.storage.connect-timeout` | `10s` | 建连超时；正数校验 |
| `lakehouse.rest.storage.connection-acquisition-timeout` | `10s` | 保留项，见下方说明 |
| `lakehouse.rest.storage.connection-max-idle-time` | `5m` | 保留项，见下方说明 |
| `lakehouse.rest.storage.connection-time-to-live` | `30m` | 保留项，见下方说明 |
| `lakehouse.rest.storage.expect-continue-enabled` | `true` | 保留项，见下方说明 |
| `lakehouse.rest.storage-credential-cache.max-entries` | `10000` | 已下发凭据的复用上限，条目按各自过期时间失效 |
| `lakehouse.rest.credential-manager.type` | `default` | `default` 下发凭据；`noop` 不下发，读表接口返回 501 |
| `lakehouse.rest.file-io.type` | `default` | 本部署接入的存储实现：`default`/`s3`/`azure`/`gcs`/`obs`/`oss`/`cosn`/`local` |

凭据字段按存储类型分布在 `storageConfigInfo` 上（写路径加密、读路径打码）：

| 存储类型 | 凭据字段 | 备注 |
| --- | --- | --- |
| `S3` / `OBS` / `OSS` / `COS` | `accessKeyId` + `secretAccessKey` | 没配签发材料时它就是要转发给引擎的数据面凭据；S3 配了 `roleArn` 之后它是服务端 `AssumeRole` 时的**调用方身份**，OSS 同理 |
| `AZURE` | `tenantId` + `clientId` + `clientSecret`（另可给 `authority` / `scope`） | 服务主体**只用于签发**，永远不当数据面凭据下发 |
| `GCS` | `serviceAccountJson` | 服务账号密钥 JSON，服务端自签 JWT 换 access token 再 downscope；**只用于签发** |
| `OSS`（追加） | `roleArn` + `stsEndpoint` | 阿里云 RAM STS：`roleArn` 是上限，`stsEndpoint` 只在专有云覆盖 |

`OBS` / `OSS` / `COS` 三个存储类型**没有 Polaris 侧的对应项**——Polaris 没有这三个类型，
它在 S3 兼容层上接入华为云、阿里云与腾讯云。本工程单列，是因为三家的 FileIO 各认自己
一套键名（`fs.obs.*` / `fs.oss.*` / `fs.cosn.*`），键名写错不会报错，只会让引擎静默拿不到
凭据。它们的凭据字段与 S3 同形（`accessKeyId` + `secretAccessKey`）——写在 catalog 上，
不写在服务端配置里。

**凭据全部写在 catalog 上**，这是 Polaris 规格之外的扩展：`S3` / `OBS` / `OSS` / `COS`
四种 `storageConfigInfo` 带 `accessKeyId` 与 `secretAccessKey`，`AZURE` 带
`tenantId` + `clientId` + `clientSecret`，`GCS` 带 `serviceAccountJson`。
参照 Polaris 的路径接入不提供 STS 的兼容 S3 存储（MinIO、Ceph RGW、Ozone、FlashBlade 等）
要写 `stsUnavailable: true`，此时服务端不再**向云申请**临时凭据；但 catalog 上那份长期密钥
仍会转发给引擎——「不去换票」与「不发用户填的钥匙」是两件事，两者同时出现不冲突。

- `accessKeyId` 可读可写，但**响应里是打码值 `******`**（六个星号），不是原文。
  打码而不是省略：省略了就分不清「没配凭据」与「配了但看不到」，而这两种在 `PUT` 里含义不同。
  真实 ID 只在库内与下发通道里出现。
- `******` 同时是**「未修改」哨兵**：写入口收到它就沿用库里那份。三种组合各有确定语义——
  `******` + 省略/空密钥 = 两个字段都不动（「只改个名字」的保存走这条，控制台每次提交都是这个形态）；
  `******` + 新密钥 = 沿用库里的 ID、只换密钥（**唯一**能表达「只轮换密钥」的组合）；
  库里没有原值却给了 `******` → 400（没有可指向的钥匙），`******` 出现在 `secretAccessKey` 位同样 400。
  **它不等于空串**：打码是「有值但不告诉你」，空串是「这里不要值了」，混用会静默删掉还能用的凭据。
- `secretAccessKey` **只写不读**。落库前用 AES-GCM（AES-256）加密，任何响应都不回显，
  因此 `PUT` 省略它表示**保持原值**而不是清空——这是规格 `PUT`「整体替换」语义的唯一例外，
  否则每次改 `endpoint` 都得重新贴一遍密钥。
- 想清除已配的凭据，显式提交一对空串（控制台表单里有「移除已保存的凭据」按钮），
  之后该 catalog 不再下发任何密钥，引擎走自己的凭据链。只给其中一个会返回 400：
  有密钥没 ID、换 ID 不带新密钥、空 ID 配非空密钥，都无法区分是笔误还是有意为之。
- `storageName` 仍留在 DTO 上（老客户端可以原样回传），但它**不参与凭据解析**，
  早先指向的「具名密钥」配置面已经删掉。控制台表单**不再渲染这个字段**，`build()`
  也会把它从提交体里删掉——留一个没有含义的输入框会让人以为「填了它就能不填密钥」。
- 未配 `credential-secret-key` 时**拒绝保存**静态凭据（400，错误信息给出生成命令
  `openssl rand -base64 32`），而不是明文落库；取值不是 Base64 或解码后不是 32 字节则启动即失败。
  轮换该密钥要注意：旧密文用新密钥解不开，读取该 catalog 的凭据会以 500 明确失败，
  不会静默退回服务端配置，需要重新提交一次凭据。

标为「保留项」的设置会在启动时校验，目前不影响 HTTP 客户端行为。

`lakehouse.rest.file-io.type` 决定 catalog 允许的 `storageType`：`default` 接受全部七种，
`s3`/`azure`/`gcs`/`obs`/`oss`/`cosn` 只接受对应云存储加 `FILE`，`local` 只接受 `FILE`。
不接受本部署没有实现的存储类型时，创建或修改 catalog 直接返回 400，而不是让错误
推迟到引擎第一次读写时才以文件系统异常暴露。`FILE` 在所有取值下都保留，它是本地的退路。

`lakehouse.rest.credential-manager.type=noop` 适合引擎自带云凭据的部署。
关掉下发之后，引擎的凭据来源只剩一个，排查权限问题时不必再去猜
「到底用了服务端给的那份还是它自己那份」。

### 各存储后端的凭据键

数据访问凭据下发按 catalog 的存储类型分派，各类型产出的键：

| storageType | 下发的键 | 密钥来源 |
| --- | --- | --- |
| `S3` | `s3.access-key-id`、`s3.secret-access-key`、`s3.access-key`、`s3.secret-key`、`s3.region`、`s3.endpoint`、`s3.path-style-access` | `stsUnavailable` → `s3-token` 签发 → catalog 上的 AK/SK → 环境凭据链 |
| `AZURE` | `azure.tenant-id`、`azure.account`、`azure.hierarchical`、`azure.multi-tenant-app-name`、`azure.consent-url`（启用 `azure-sas` 时另加 `adls.sas-token*`） | 只发定位元数据；服务主体**永远不下发** |
| `GCS` | `gcs.service-account`（启用 `gcs-downscope` 时另加 `gcs.oauth2.token`、`gcs.oauth2.token-expires-at`） | 只发定位信息；`serviceAccountJson` **永远不下发** |
| `OBS` | `fs.obs.access.key`、`fs.obs.secret.key`、`fs.obs.endpoint` | catalog 上的 AK/SK → 环境凭据链 |
| `OSS` | `fs.oss.accessKeyId`、`fs.oss.accessKeySecret`、`fs.oss.endpoint`（启用 `oss-sts` 时另加 `fs.oss.securityToken`） | catalog 上的 AK/SK（有 `roleArn` 则先拿去换票） |
| `COS` | `fs.cosn.userinfo.secretId`、`fs.cosn.userinfo.secretKey`、`fs.cosn.bucket.region`、`fs.cosn.bucket.endpoint_suffix`、`fs.cosn.useHttps` | catalog 上的 AK/SK；**没有临时令牌那一列** |
| `FILE` | 自包含令牌（`accessKeyId`/`securityToken`/`expiration`/`tablePath`） | 服务端自签，文件系统本身不校验 |

`OBS` 与 `OSS` 都是兼容 S3 协议的对象存储，但**键名族互不通用，也都不认 `s3.*`**：
Paimon 的 `paimon-obs` 与 `paimon-oss` 是两个独立的 FileIO。两家的命名风格还不一致——
华为是点分隔小写（`fs.obs.access.key`），阿里是驼峰（`fs.oss.accessKeyId`）；
连「临时凭据的令牌」都不同名（`session.token` 对 `securityToken`）。
本工程只在 OSS 上签发临时凭据（`oss-sts`），所以 `securityToken` 会出现，
而 `fs.obs.session.token` 从不出现——catalog 上的凭据是长期的，没有令牌可发。
这些差异来自各自的 Hadoop FileSystem（`hadoop-huaweicloud` 与 `hadoop-aliyun`），不是笔误，
改「统一」会让其中一侧静默失效：引擎只是拿不到凭据，然后在第一次读数据时以看似无关的文件系统异常失败。

`COS` 走的是**腾讯云原生的 COSN**（`paimon-cosn`，FileIO 取值 `cosn`），不是 S3 兼容层。
它的三条约束值得单独记住：

- **两个键名的大小写是例外**。Hadoop 的 `Configuration` 会把键名小写化，COSN 靠一张只有两项的
  白名单还原——`fs.cosn.userinfo.secretId` 与 `fs.cosn.userinfo.secretKey`。写成
  `secretID` 之类的拼法不会报错，只会让 AK 变成空串，然后在读数据时报认证失败。
  因此这两项有专门的断言（`cosVendsItsOwnKeyFamilyWithExactCase`）。
- **`fs.cosn.useHttps` 的缺省方向与别人相反**。COSN 自己不写这个键时是**明文**（缺省 `false`），
  所以服务端必须显式下发 `true`，只在本工程判 `useHttps == false` 时才发 `false`。
- **`appId` 不是下发键**。COS 的桶名形如 `<bucket>-<appid>`，没有独立的配置项，
  它只用来在建 catalog 时校验 `allowedLocations` 的桶名后缀——填错时第一次读表才 404，
  而报错只说文件不存在，很难往「appId 写错了」上想。

临时凭据在 COS 上**不可用，这是上游能力边界**：`org.apache.hadoop.fs.cosn.auth` 下只有
`SimpleCredentialsProvider` 与 `EnvironmentVariableCredentialsProvider`，
没有能消费 sessionToken 的实现；`CosNConfigKeys` 里也没有任何令牌项。
往 `fs.cosn.credentials.provider` 填一个不存在的类会在 FileIO 初始化时失败，
因此本工程不下发这个键，也不给 COS 造一条「服务端签了、引擎不认」的签发路径——
`credential.providers` 里没有任何 provider 会接手 COS，这不是遗漏，是能力边界的写法。

COS 还只在 **Paimon 面**成立：Iceberg 的 `HadoopFileIO` 不消费下发的 `config`，
Lance 是 Rust 没有 COSN 实现。要在 Iceberg 上读 COS 里的数据，得另建一个 `S3` catalog
指向 COS 的 S3 兼容端点（那时用的是 `s3.*` 键族，与这里互不相干）。

`endpointInternal`、`stsEndpoint`、`roleArn`、`externalId`、`userArn` 一律不下发：
前者规格明确写了客户端看不到，后三者是服务端去换临时凭据的材料。
下发的键名写错不会报错，只会让引擎静默拿不到凭据，因此每种类型都有断言键名本身的测试。

**S3 是唯一要下发两套密钥键名的一族**，因为两个消费方叫法不同：
规格（Polaris / Iceberg）叫 `s3.access-key-id` / `s3.secret-access-key`，
Paimon 叫 `s3.access-key` / `s3.secret-key`，两边互不认识。
只给规格键名时，Paimon 的 `paimon-s3` 会把 `s3.access-key-id` 翻译成
`fs.s3a.access-key-id`——Hadoop 里没有这个键，它的镜像表只认
`fs.s3a.access.key` / `fs.s3a.secret.key`，于是密钥被**静默丢弃**，
引擎退回默认凭据链并报 `NoAuthWithAWSException: No AWS Credentials provided by ...`。
这个异常类来自插件的隔离类加载器，Spark 上报时序列化不到 driver，
最终在用户面前只剩一句 `UnknownReason`。同时下发两套，两边才都能用。

仍可用 S3 类型接入华为云、阿里云与腾讯云：三家都提供 S3 兼容端点，把 `endpoint` 指向该端点即可。
代价是拿不到厂商原生的临时凭据键与凭据提供器配置，且多依赖一层协议转换。

Azure 只下发定位元数据是个明确的缺口：Polaris 的 `polaris.storage.*` 里没有 Azure 账户密钥这一项，
它靠服务进程自身的 Azure 标识签 SAS，而本工程没有那层标识。硬造一个签名错误的 SAS
比不给更糟，因此这里传租户与账户，由引擎用它自己的身份换取访问权。

### 静态凭据停用与恢复

启用管理 API 认证后，服务管理员可在目录详情的凭据来源区域切换状态。先读取目录的 `entityVersion`，再调用
`PUT /api/management/v1/catalogs/{catalogName}/credentials/state`，请求示例为 `{"currentEntityVersion":3,"enabled":false}`。
恢复时使用最新版本并传 `true`。普通用户和未认证身份返回 403，版本冲突返回 409，需重新读取并确认。无已存凭据的目录不支持切换。

`staticCredentialsEnabled=false` 表示保留原密文并停用。停用期间不能更新存储配置，不能使用保存的密钥预检、下发或执行服务端文件操作。状态变更递增目录版本，提交后清理本机缓存。其他实例按版本隔离票据，取票前后读取已提交版本。数据库连接池需为独立版本查询预留连接。升级时应先完成 V14 和所有实例更新，再使用停用功能。

目录事件 `catalog.credentials.disabled` 和 `catalog.credentials.restored` 可通过数据库审计监听器留存。停用不会中断已打开的文件流，也不能收回已发出的长期密钥或短票。紧急止损需在存储侧轮换或撤销权限。

**作废入口**：`POST /api/management/v1/catalogs/{catalogName}/credentials/revoke`
（判 `CATALOG:ALTER`）清掉该 catalog 的凭据缓存，下一次读表重新签发。回执里写明
`alreadyIssuedStillWork: true`——**已经发出去的票到期前仍然有效**，四家云都没有
按 token 吊销的 API。要真正缩短泄露窗口只有三条路：调小 `credential.ttl-seconds`、
轮换 catalog 上那把钥匙、或在云侧按条件（时间段 / 来源身份 / VPC 端点）拒绝。
详见 [`docs/credential-vending-design.md`](../credential-vending-design.md) §8 的 P2-3。

## 执行客户端、优化与事件

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.execution-client-cache.max-entries` | `32` | 单实例可借用的 KubernetesClient 条目上限，超限按 LRU 淘汰。 |
| `lakehouse.rest.execution-client-cache.idle-timeout` | `10m` | 最后一次归还后的空闲期限。详见[客户端缓存验收](../frs/kubernetes-client-cache.md)。 |
| `lakehouse.rest.optimization.scheduler-enabled` | `true` | 自动调度开关，关闭后仍可手动触发优化。 |
| `lakehouse.rest.optimization.scan-interval` | `1m` | 到期优化任务的检查间隔。 |
| `lakehouse.rest.optimization.dispatch-interval` | `10s` | 优化任务提交和跟踪间隔。 |
| `lakehouse.rest.event.outbox-enabled` | `false` | 启用事件发件箱异步投递。 |
| `lakehouse.rest.event.outbox-interval` | `10s` | 启用后轮询待投递事件的间隔。 |
| `lakehouse.rest.event.outbox-retention-days` | `7` | 已确认事件保留天数。 |

## 敏感识别与传播

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.sensitivity.seed-builtin-types` | `true` | 初始化内置敏感类型。 |
| `lakehouse.rest.sensitivity.scan.execution` | `IN_PROCESS` | 默认执行位置，IN_PROCESS 表示进程内执行。 |
| `lakehouse.rest.sensitivity.scan.max-concurrent` | `2` | 进程内并发扫描任务上限。 |
| `lakehouse.rest.sensitivity.scan.max-tables-per-scan` | `5000` | 单次扫描的表数上限。 |
| `lakehouse.rest.sensitivity.scan.sample-size` | `2000` | 每张表默认采样行数。 |
| `lakehouse.rest.sensitivity.scan.max-sample-size` | `10000` | 单表采样行数上限。 |
| `lakehouse.rest.sensitivity.scan.allow-metadata-on-spark` | `false` | 允许纯元数据扫描下推到 Spark。 |
| `lakehouse.rest.sensitivity.propagation.max-depth` | `5` | 沿列血缘传播的最大跳数，可按目录覆盖。 |
| `lakehouse.rest.sensitivity.propagation.confidence-decay` | `0.9` | 每传播一跳乘以该系数。 |
| `lakehouse.rest.sensitivity.schedule.tick` | `1m` | 扫描计划到期检查间隔。 |
| `lakehouse.rest.sensitivity.schedule.dispatch-interval` | `10s` | 扫描派发间隔。 |

## 血缘与行列策略

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `lakehouse.rest.lineage.enabled` | `true` | 接收血缘上报，关闭后仍可查询历史。 |
| `lakehouse.rest.lineage.run-retention-days` | `90` | 运行记录保留天数，清理不删除血缘边。 |
| `lakehouse.rest.lineage.max-runs-per-batch` | `50` | 单次上报的运行记录上限。 |
| `lakehouse.rest.lineage.max-columns-per-target` | `2000` | 单目标的列级边上限，超出后仅保留表级边并标记截断。 |
| `lakehouse.rest.lineage.max-depth` | `5` | 血缘图遍历深度上限。 |
| `lakehouse.rest.lineage.max-nodes` | `500` | 单次图查询返回节点上限。 |
| `lakehouse.rest.lineage.cleanup-cron` | `0 30 3 * * *` | 过期运行记录清理计划，默认每天 03:30。 |
| `lakehouse.rest.policy.enabled` | `true` | 允许写入行过滤与列脱敏策略，关闭后仍可读取并执行已有策略。 |
