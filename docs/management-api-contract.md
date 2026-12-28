# Polaris Management API 契约基线（存档）

> **本文件已不是当前契约。** 管理接口已切换到 Paimon 官方的
> REST Management API（`spec/rest-management-open-api.yaml`），权限项、资源类型
> 与授权链路全部按官方定义落地，catalog role 整层移除。
>
> 保留本文件只为两件事：一是 catalog / principal / principal role 这三组**服务端扩展
> 端点**的形状来源，二是历史对照。阅读服务端实际行为请以
> `docs/authorization.md` 与 `docs/management-api-overview.md` 为准；
> 本文件里出现的 catalog role、grants、64 项 privilege 都已不存在。

本文档由 Polaris 的 `polaris-management-service.yml` 直接生成（**该规格文件已从仓库移除**，
本文是它的快照），表格内容与规格逐字一致，不含人工推断。当前脚本生成 [Paimon 管理契约](paimon-management-contract.md)。
§4.5 末尾有一处标为「实现侧说明」的段落，是本文件唯一的非规格内容。

- 规格来源：Apache Polaris `polaris-management-service.yml`（`main` 分支；**已从本仓库移除**）
- 规模：**17 个路径、33 个 operation、56 个 schema**
- 服务基址：`{scheme}://{host}/api/management/v1`（规格 `servers[0].url`）

> 说明：规格将管理服务与 catalog 服务分成两份文档，但由同一进程承载。
> 本实现据此在同一进程内同时暴露 `/api/management/v1/**`（本文档）与 `/v1/**`（LakeHouse Catalog）。

## 1. 端点清单

| # | 方法 | 路径 | 请求体 | 主要响应 |
| --- | --- | --- | --- | --- |
| 1 | GET | `/catalogs` | — | `200` Catalogs |
| 2 | POST | `/catalogs` | `CreateCatalogRequest` | `201` Catalog, `404`, `409` |
| 3 | GET | `/catalogs/{catalogName}` | — | `200` Catalog, `404` |
| 4 | PUT | `/catalogs/{catalogName}` | `UpdateCatalogRequest` | `200` Catalog, `404`, `409` |
| 5 | DELETE | `/catalogs/{catalogName}` | — | `204`, `404` |
| 6 | GET | `/principals` | — | `200` Principals, `404` |
| 7 | POST | `/principals` | `CreatePrincipalRequest` | `201` PrincipalWithCredentials |
| 8 | GET | `/principals/{principalName}` | — | `200` Principal, `404` |
| 9 | PUT | `/principals/{principalName}` | `UpdatePrincipalRequest` | `200` Principal, `404`, `409` |
| 10 | DELETE | `/principals/{principalName}` | — | `204`, `404` |
| 11 | POST | `/principals/{principalName}/rotate` | — | `200` PrincipalWithCredentials, `404` |
| 12 | POST | `/principals/{principalName}/reset` | `ResetPrincipalRequest` | `200` PrincipalWithCredentials, `404` |
| 13 | GET | `/principals/{principalName}/principal-roles` | — | `200` PrincipalRoles, `404` |
| 14 | PUT | `/principals/{principalName}/principal-roles` | `GrantPrincipalRoleRequest` | `201`, `404` |
| 15 | DELETE | `/principals/{principalName}/principal-roles/{principalRoleName}` | — | `204`, `404` |
| 16 | GET | `/principal-roles` | — | `200` PrincipalRoles, `404` |
| 17 | POST | `/principal-roles` | `CreatePrincipalRoleRequest` | `201` PrincipalRole |
| 18 | GET | `/principal-roles/{principalRoleName}` | — | `200` PrincipalRole, `404` |
| 19 | PUT | `/principal-roles/{principalRoleName}` | `UpdatePrincipalRoleRequest` | `200` PrincipalRole, `404`, `409` |
| 20 | DELETE | `/principal-roles/{principalRoleName}` | — | `204`, `404` |
| 21 | GET | `/principal-roles/{principalRoleName}/principals` | — | `200` Principals, `404` |
| 22 | GET | `/principal-roles/{principalRoleName}/catalog-roles/{catalogName}` | — | `200` CatalogRoles, `404` |
| 23 | PUT | `/principal-roles/{principalRoleName}/catalog-roles/{catalogName}` | `GrantCatalogRoleRequest` | `201` |
| 24 | DELETE | `/principal-roles/{principalRoleName}/catalog-roles/{catalogName}/{catalogRoleName}` | — | `204`, `404` |
| 25 | GET | `/catalogs/{catalogName}/catalog-roles` | — | `200` CatalogRoles |
| 26 | POST | `/catalogs/{catalogName}/catalog-roles` | `CreateCatalogRoleRequest` | `201` CatalogRole, `404` |
| 27 | GET | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}` | — | `200` CatalogRole, `404` |
| 28 | PUT | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}` | `UpdateCatalogRoleRequest` | `200` CatalogRole, `404`, `409` |
| 29 | DELETE | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}` | — | `204`, `404` |
| 30 | GET | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/principal-roles` | — | `200` PrincipalRoles, `404` |
| 31 | GET | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | — | `200` GrantResources |
| 32 | PUT | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | `AddGrantRequest` | `201`, `404` |
| 33 | POST | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | `RevokeGrantRequest` | `201`, `404` |

31/33 个 operation 声明了 `403`（无权限）响应；上表为节省篇幅略去该列。

未声明 `403` 的是 GET `/catalogs/{catalogName}/catalog-roles`、GET `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants`——两个只读端点，规格只给出了 `200`。
这属于规格侧遗漏，实现侧仍照常鉴权（见 §4.5）。

## 2. 权限枚举

权限按资源层级分组。同名权限在多个枚举中重复出现，表示它在该层级同样有效
（例如 `CATALOG_MANAGE_ACCESS` 在五组中都有，因此可在任一层级授予）。

### Catalog 级

`CatalogPrivilege`，58 项：

- `SEMANTIC_MODEL_LIST`、`SEMANTIC_MODEL_CREATE`、`SEMANTIC_MODEL_READ`、`SEMANTIC_MODEL_WRITE`
- `SEMANTIC_MODEL_DROP`、`SEMANTIC_MODEL_FULL_METADATA`、`SEMANTIC_MODEL_MANAGE_GRANTS_ON_SECURABLE`、`CATALOG_MANAGE_ACCESS`
- `CATALOG_MANAGE_CONTENT`、`CATALOG_MANAGE_METADATA`、`CATALOG_READ_PROPERTIES`、`CATALOG_WRITE_PROPERTIES`
- `NAMESPACE_CREATE`、`TABLE_CREATE`、`VIEW_CREATE`、`NAMESPACE_DROP`
- `TABLE_DROP`、`VIEW_DROP`、`NAMESPACE_LIST`、`TABLE_LIST`
- `VIEW_LIST`、`NAMESPACE_READ_PROPERTIES`、`TABLE_READ_PROPERTIES`、`VIEW_READ_PROPERTIES`
- `NAMESPACE_WRITE_PROPERTIES`、`TABLE_WRITE_PROPERTIES`、`VIEW_WRITE_PROPERTIES`、`TABLE_READ_DATA`
- `TABLE_WRITE_DATA`、`NAMESPACE_FULL_METADATA`、`TABLE_FULL_METADATA`、`VIEW_FULL_METADATA`
- `POLICY_CREATE`、`POLICY_WRITE`、`POLICY_READ`、`POLICY_DROP`
- `POLICY_LIST`、`POLICY_FULL_METADATA`、`CATALOG_ATTACH_POLICY`、`CATALOG_DETACH_POLICY`
- `TABLE_ASSIGN_UUID`、`TABLE_UPGRADE_FORMAT_VERSION`、`TABLE_ADD_SCHEMA`、`TABLE_SET_CURRENT_SCHEMA`
- `TABLE_ADD_PARTITION_SPEC`、`TABLE_ADD_SORT_ORDER`、`TABLE_SET_DEFAULT_SORT_ORDER`、`TABLE_ADD_SNAPSHOT`
- `TABLE_SET_SNAPSHOT_REF`、`TABLE_REMOVE_SNAPSHOTS`、`TABLE_REMOVE_SNAPSHOT_REF`、`TABLE_SET_LOCATION`
- `TABLE_SET_PROPERTIES`、`TABLE_REMOVE_PROPERTIES`、`TABLE_SET_STATISTICS`、`TABLE_REMOVE_STATISTICS`
- `TABLE_REMOVE_PARTITION_SPECS`、`TABLE_MANAGE_STRUCTURE`

### Namespace 级

`NamespacePrivilege`，56 项：

- `SEMANTIC_MODEL_LIST`、`SEMANTIC_MODEL_CREATE`、`SEMANTIC_MODEL_READ`、`SEMANTIC_MODEL_WRITE`
- `SEMANTIC_MODEL_DROP`、`SEMANTIC_MODEL_FULL_METADATA`、`SEMANTIC_MODEL_MANAGE_GRANTS_ON_SECURABLE`、`CATALOG_MANAGE_ACCESS`
- `CATALOG_MANAGE_CONTENT`、`CATALOG_MANAGE_METADATA`、`NAMESPACE_CREATE`、`TABLE_CREATE`
- `VIEW_CREATE`、`NAMESPACE_DROP`、`TABLE_DROP`、`VIEW_DROP`
- `NAMESPACE_LIST`、`TABLE_LIST`、`VIEW_LIST`、`NAMESPACE_READ_PROPERTIES`
- `TABLE_READ_PROPERTIES`、`VIEW_READ_PROPERTIES`、`NAMESPACE_WRITE_PROPERTIES`、`TABLE_WRITE_PROPERTIES`
- `VIEW_WRITE_PROPERTIES`、`TABLE_READ_DATA`、`TABLE_WRITE_DATA`、`NAMESPACE_FULL_METADATA`
- `TABLE_FULL_METADATA`、`VIEW_FULL_METADATA`、`POLICY_CREATE`、`POLICY_WRITE`
- `POLICY_READ`、`POLICY_DROP`、`POLICY_LIST`、`POLICY_FULL_METADATA`
- `NAMESPACE_ATTACH_POLICY`、`NAMESPACE_DETACH_POLICY`、`TABLE_ASSIGN_UUID`、`TABLE_UPGRADE_FORMAT_VERSION`
- `TABLE_ADD_SCHEMA`、`TABLE_SET_CURRENT_SCHEMA`、`TABLE_ADD_PARTITION_SPEC`、`TABLE_ADD_SORT_ORDER`
- `TABLE_SET_DEFAULT_SORT_ORDER`、`TABLE_ADD_SNAPSHOT`、`TABLE_SET_SNAPSHOT_REF`、`TABLE_REMOVE_SNAPSHOTS`
- `TABLE_REMOVE_SNAPSHOT_REF`、`TABLE_SET_LOCATION`、`TABLE_SET_PROPERTIES`、`TABLE_REMOVE_PROPERTIES`
- `TABLE_SET_STATISTICS`、`TABLE_REMOVE_STATISTICS`、`TABLE_REMOVE_PARTITION_SPECS`、`TABLE_MANAGE_STRUCTURE`

### Table 级

`TablePrivilege`，28 项：

- `CATALOG_MANAGE_ACCESS`、`TABLE_DROP`、`TABLE_LIST`、`TABLE_READ_PROPERTIES`
- `TABLE_WRITE_PROPERTIES`、`TABLE_READ_DATA`、`TABLE_WRITE_DATA`、`TABLE_FULL_METADATA`
- `TABLE_ATTACH_POLICY`、`TABLE_DETACH_POLICY`、`TABLE_ASSIGN_UUID`、`TABLE_UPGRADE_FORMAT_VERSION`
- `TABLE_ADD_SCHEMA`、`TABLE_SET_CURRENT_SCHEMA`、`TABLE_ADD_PARTITION_SPEC`、`TABLE_ADD_SORT_ORDER`
- `TABLE_SET_DEFAULT_SORT_ORDER`、`TABLE_ADD_SNAPSHOT`、`TABLE_SET_SNAPSHOT_REF`、`TABLE_REMOVE_SNAPSHOTS`
- `TABLE_REMOVE_SNAPSHOT_REF`、`TABLE_SET_LOCATION`、`TABLE_SET_PROPERTIES`、`TABLE_REMOVE_PROPERTIES`
- `TABLE_SET_STATISTICS`、`TABLE_REMOVE_STATISTICS`、`TABLE_REMOVE_PARTITION_SPECS`、`TABLE_MANAGE_STRUCTURE`

### View 级

`ViewPrivilege`，6 项：

- `CATALOG_MANAGE_ACCESS`、`VIEW_DROP`、`VIEW_LIST`、`VIEW_READ_PROPERTIES`
- `VIEW_WRITE_PROPERTIES`、`VIEW_FULL_METADATA`

### Policy 级

`PolicyPrivilege`，8 项：

- `CATALOG_MANAGE_ACCESS`、`POLICY_READ`、`POLICY_DROP`、`POLICY_WRITE`
- `POLICY_LIST`、`POLICY_FULL_METADATA`、`POLICY_ATTACH`、`POLICY_DETACH`

### Semantic model 级

`SemanticModelPrivilege`，6 项：

- `CATALOG_MANAGE_ACCESS`、`SEMANTIC_MODEL_READ`、`SEMANTIC_MODEL_WRITE`、`SEMANTIC_MODEL_DROP`
- `SEMANTIC_MODEL_FULL_METADATA`、`SEMANTIC_MODEL_MANAGE_GRANTS_ON_SECURABLE`

## 3. 资源模型

### 3.1 主体与角色

| schema | 父类 | 字段 |
| --- | --- | --- |
| `Principal` | — | `name` \*: string; `clientId`: string; `properties`: object; `createTimestamp`: integer; `lastUpdateTimestamp`: integer; `entityVersion`: integer |
| `PrincipalWithCredentials` | — | `principal` \*: `Principal`; `credentials` \*: object |
| `PrincipalRole` | — | `name` \*: string; `federated`: boolean; `properties`: object; `createTimestamp`: integer; `lastUpdateTimestamp`: integer; `entityVersion`: integer |
| `CatalogRole` | — | `name` \*: string; `properties`: object; `createTimestamp`: integer; `lastUpdateTimestamp`: integer; `entityVersion`: integer |

`\*` 表示 required。

### 3.2 请求体

| schema | 父类 | 字段 |
| --- | --- | --- |
| `CreateCatalogRequest` | — | `catalog` \*: `Catalog` |
| `UpdateCatalogRequest` | — | `currentEntityVersion`: integer; `properties`: object; `storageConfigInfo`: `StorageConfigInfo` |
| `CreatePrincipalRequest` | — | `principal`: `Principal`; `credentialRotationRequired`: boolean |
| `UpdatePrincipalRequest` | — | `currentEntityVersion` \*: integer; `properties` \*: object |
| `ResetPrincipalRequest` | — | `clientId`: string; `clientSecret`: string |
| `CreatePrincipalRoleRequest` | — | `principalRole`: `PrincipalRole` |
| `UpdatePrincipalRoleRequest` | — | `currentEntityVersion` \*: integer; `properties` \*: object |
| `GrantPrincipalRoleRequest` | — | `principalRole`: `PrincipalRole` |
| `CreateCatalogRoleRequest` | — | `catalogRole`: `CatalogRole` |
| `UpdateCatalogRoleRequest` | — | `currentEntityVersion` \*: integer; `properties` \*: object |
| `GrantCatalogRoleRequest` | — | `catalogRole`: `CatalogRole` |
| `AddGrantRequest` | — | `grant`: `GrantResource` |
| `RevokeGrantRequest` | — | `grant`: `GrantResource` |

### 3.3 授权载体 GrantResource

`GrantResource` 是以 `type` 为判别字段的多态联合，规格给出了显式 `discriminator.mapping`：

| `type` | 具体 schema | 定位字段 | 权限字段类型 |
| --- | --- | --- | --- |
| `catalog` | `CatalogGrant` | — | `CatalogPrivilege` |
| `namespace` | `NamespaceGrant` | `namespace`: array<string> | `NamespacePrivilege` |
| `table` | `TableGrant` | `namespace`: array<string>; `tableName`: string | `TablePrivilege` |
| `view` | `ViewGrant` | `namespace`: array<string>; `viewName`: string | `ViewPrivilege` |
| `policy` | `PolicyGrant` | `namespace`: array<string>; `policyName`: string | `PolicyPrivilege` |
| `semantic-model` | `SemanticModelGrant` | `namespace`: array<string>; `semanticModelName`: string | `SemanticModelPrivilege` |

各类别要求定位字段与权限字段同时存在（规格 `required`）；`type` 来自父类且为必填。

### 3.4 catalog 与存储配置

| schema | 父类 | 字段 |
| --- | --- | --- |
| `Catalog` | — | `type` \*: enum(`INTERNAL`, `EXTERNAL`); `name` \*: string; `properties` \*: object; `createTimestamp`: integer; `lastUpdateTimestamp`: integer; `entityVersion`: integer; `storageConfigInfo` \*: `StorageConfigInfo` |
| `PolarisCatalog` | `Catalog` | — |
| `ExternalCatalog` | `Catalog` | `connectionConfigInfo`: `ConnectionConfigInfo` |
| `StorageConfigInfo` | — | `storageType` \*: enum(`S3`, `GCS`, `AZURE`, `FILE`); `allowedLocations`: array<string>; `storageName`: string |
| `AwsStorageConfigInfo` | `StorageConfigInfo` | `roleArn`: string; `externalId`: string; `userArn`: string; `currentKmsKey`: string; `allowedKmsKeys`: array<string>; `encryptionKeys`: array<string>; `decryptionKeys`: array<string>; `region`: string; `endpoint`: string; `stsEndpoint`: string; `stsUnavailable`: boolean; `endpointInternal`: string; `pathStyleAccess`: boolean; `kmsUnavailable`: boolean |
| `AzureStorageConfigInfo` | `StorageConfigInfo` | `tenantId` \*: string; `multiTenantAppName`: string; `consentUrl`: string; `hierarchical`: boolean |
| `GcpStorageConfigInfo` | `StorageConfigInfo` | `gcsServiceAccount`: string |
| `HuaweiObsStorageConfigInfo` | `StorageConfigInfo` | `endpoint`: string; `stsUnavailable`: boolean — **非规格子类型，本工程扩展** |
| `AliyunOssStorageConfigInfo` | `StorageConfigInfo` | `endpoint`: string; `stsUnavailable`: boolean — **非规格子类型，本工程扩展** |
| `FileStorageConfigInfo` | `StorageConfigInfo` | — |
| `ConnectionConfigInfo` | — | `connectionType` \*: enum(`ICEBERG_REST`, `HADOOP`, `HIVE`, `BIGQUERY`); `uri`: string; `authenticationParameters`: `AuthenticationParameters`; `serviceIdentity`: `ServiceIdentityInfo`; `properties`: object |
| `AuthenticationParameters` | — | `authenticationType` \*: enum(`OAUTH`, `BEARER`, `SIGV4`, `IMPLICIT`, `GCP`) |

`StorageConfigInfo.storageType` 是存储实现的判别字段（`S3` / `GCS` / `AZURE` / `FILE`）；
`ConnectionConfigInfo.connectionType` 是外部连接实现的判别字段
（`ICEBERG_REST` / `HADOOP` / `HIVE` / `BIGQUERY`）。

上表 `StorageConfigInfo` 一行的 `enum` 是**规格原文**，只列规格声明的四个取值。
本实现另外支持 `OBS`（华为云）、`OSS`（阿里云）与 `COS`（腾讯云），它们是扩展而非规格内容，
因此不混进那一行——表格与规格保持可机械核对的一致，差异集中记在下方取舍里。
同理，`S3` / `OBS` / `OSS` / `COS` 各自的字段列表也是规格原文（`COS` 除外，它整套是本工程定义的）；
本工程加的凭据字段——`S3`/`OBS`/`OSS`/`COS` 的 `accessKeyId` + `secretAccessKey`、
`AZURE` 的 `clientId` + `clientSecret` + `authority` + `scope`、`GCS` 的 `serviceAccountJson`、
`OSS` 的 `roleArn` + `stsEndpoint`，以及 `S3` 上的 `noInlinePolicy`——
同样不进表格，只记在下方取舍里。

**七种存储配置均已实现**：`S3` / `AZURE` / `GCS` 的类型专属字段会原样保存并回读，
`AZURE` 的 `tenantId` 按其 `required` 校验（缺失返回 400）。
七点实现取舍：

- `AwsStorageConfigInfo` 中已废弃的 `currentKmsKey` / `allowedKmsKeys` 不接收也不返回，
  统一用 `encryptionKeys` / `decryptionKeys`；传入会被静默忽略。
- 落在本类型之外的字段（例如 `storageType` 为 `FILE` 却带 `roleArn`）同样被静默忽略，
  而不是报 400——全站都依赖 Spring 默认的宽松绑定，单独收紧会造成行为不一致。
- `PUT /catalogs/{catalogName}` 的 `storageConfigInfo` 是**整体替换**：
  请求里未出现的类型专属字段会被清空，不是「保持不变」。
- `OBS` / `OSS` 两个取值超出规格的 `enum`，是本工程为华为云 OBS 与阿里云 OSS 加的扩展
  （`COS` 是第三个，见下一条）。
  规格把这两家云归入「兼容 S3 协议的对象存储」，靠自定义 `endpoint` 接入；
  单列它们是为了让凭据下发产出厂商原生的 `fs.obs.*` / `fs.oss.*` 键族——这两套键与 `s3.*`
  互不通用，混用会静默失效。**影响面仅限管理 API 的按类型分派逻辑**：引擎只是把
  `storageConfigInfo` 原样透传，不解析 `storageType`，因此 REST Catalog 协议不受影响。
  两个子类型的 `endpoint` 都不是必填项：判断依据是引擎侧是否已在 `core-site.xml` 里
  配好对应端点，服务端无从得知，硬判会把合法配置拒之门外。
- `COS` 是本工程为腾讯云加的扩展类型，与 `OBS` / `OSS` 有一处本质差别：**它不靠 S3 兼容层**，
  而是 COSN（`cosn://` + `fs.cosn.*`）。字段是 `allowedLocations` / `storageName` / `endpoint`
  （COSN 的 `endpoint_suffix`，不是 S3 端点）/ `bucketRegion` / `appId` / `useHttps` /
  `stsUnavailable` / `accessKeyId` / `secretAccessKey`。两处特有校验：`appId` 与位置里的桶名
  必须对得上（桶名是 `<bucket>-<appid>`），否则建 catalog 成功、第一次读表才 404；
  `useHttps` 缺省按 `true` 处理。目录中不保存会话令牌。启用 [CAM 角色](#p22-腾讯云-cos-cam-角色)时填写 `roleArn`，平台负责换票。
- **凭据字段一律写在 catalog 上**（规格里没有这个位置：Polaris 只从服务端配置取密钥）。
  服务端配置那一层已整个删除，因此这些字段是凭据的唯一存放处：
  - `S3` / `OBS` / `OSS` / `COS`：`accessKeyId` + `secretAccessKey`；
  - `AZURE`：`clientId` + `clientSecret`，另可给 `authority` / `scope` 表达云环境
    （留空取公有云缺省 `https://login.microsoftonline.com` / `https://storage.azure.com/.default`），
    中国云要显式填；
  - `GCS`：`serviceAccountJson`（服务账号密钥文件全文）；
  - `OSS`：另加 `roleArn` + `stsEndpoint`（阿里云 RAM STS 的目标角色与端点，
    专有云可覆盖 `https://sts.aliyuncs.com`）。

  读写语义与其他字段不同，六点：
  1. **密钥只写不读**（`secretAccessKey` / `clientSecret` / `serviceAccountJson`），
     落库前用 AES-GCM 加密，任何响应都不回显，因此 `PUT` 省略它表示保持原值——
     这是上面「整体替换」的**唯一例外**；要清除需显式提交空串。
  2. **带 id 的字段回显为 `******`**（`accessKeyId` / `clientId`）。省略了就分不清
     「没配凭据」与「配了但看不到」，而这两种在 `PUT` 里含义不同：前者什么都不给，
     后者要回一个哨兵。
  3. **GCS 没有 id 那一栏，所以星号打在 `serviceAccountJson` 上。**「已保存」这个信息
     必须有地方承载，否则一个配了服务账号的 catalog 与没配的看起来完全一样。
  4. **`******` 是「未修改」哨兵**：写入口收到它就沿用库里那份。
     `******` + 省略/空密钥 = 两个字段都不动（「只改个名字」的保存走这条）；
     `******` + 新密钥 = 沿用库里的 id、只换密钥；库里没有原值却给了 `******` 返回 400
     （没有可指向的钥匙），`******` 出现在密钥位同样 400。
     **它不等于空串**：打码是「有值但不告诉你」，空串是「这里不要值了」，混用会静默删凭据。
  5. 只有密钥没有 id 或反之返回 400。**与 `storageName` 不互斥**——后者现在只是标签，
     不参与凭据解析（早先它指向服务端配置里的具名密钥，那时两者互斥）。
  6. **配了 `roleArn`（S3）或 OSS 的 `roleArn` 时，这对 AK/SK 是服务端据以 assume 的身份**，
     不是转发给引擎的钥匙；没有 `roleArn` 才是「直接发给引擎」。因此两者可以同时出现。

  加密密钥由 `lakehouse.rest.storage.credential-secret-key` 提供，未配置时保存这类凭据
  返回 400（fail-closed，不明文落库）。打码只覆盖 catalog 的 `storageConfigInfo`；
  执行集群那套凭据（`ExecutionClusterDtos`）的 `accessKeyId` 仍回显，是另一条契约。

- `AwsStorageConfigInfo` 另带一个 `noInlinePolicy`（boolean，本工程扩展，规格里没有）：
  为 `true` 时服务端签发临时凭据的 `AssumeRole` 不带 inline session policy，供 VAST 这类
  「收到 `Policy` 就回 501」的 S3 兼容实现使用；代价是票退回角色自身权限、**无法按表收窄**。
  缺省/`null` = 带 policy（照旧收窄）。**与 `stsUnavailable` 同时为 `true` 返回 400**：
  后者表示「根本不申请临时凭据」，两者同时出现时前者永不生效。
  它同样不进上面那张规格表格——理由与 `accessKeyId` 那对相同。

`ConnectionConfigInfo` 仍只按 Iceberg REST 形态处理。

## 4. 响应形状与状态码

本节同样由规格机械推导。单列一节的原因：这里是实现侧最容易踩空的地方——
**规格对单个资源的读取与更新直接返回裸对象，只有 principal 的创建、重置、轮换返回包装对象**。
多剥一层不会引发解析错误，只会静默地把 `entityVersion` 读成 `0`，
随后任何携带 `entityVersion` 的写操作都会因版本不匹配被拒。

### 4.1 成功响应逐 operation 对照

编号与 §1 一致：共 33 行，覆盖 33 个 operation 的全部 2xx 响应。

| # | 方法 | 路径 | 码 | 响应 schema | 形状 | 顶层字段 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | GET | `/catalogs` | `200` | `Catalogs` | 命名数组 | `catalogs`: array<`Catalog`> |
| 2 | POST | `/catalogs` | `201` | `Catalog` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 3 | GET | `/catalogs/{catalogName}` | `200` | `Catalog` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 4 | PUT | `/catalogs/{catalogName}` | `200` | `Catalog` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 5 | DELETE | `/catalogs/{catalogName}` | `204` | — | 空 | — |
| 6 | GET | `/principals` | `200` | `Principals` | 命名数组 | `principals`: array<`Principal`> |
| 7 | POST | `/principals` | `201` | `PrincipalWithCredentials` | 包装对象 | `principal`: `Principal`; `credentials`: object |
| 8 | GET | `/principals/{principalName}` | `200` | `Principal` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 9 | PUT | `/principals/{principalName}` | `200` | `Principal` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 10 | DELETE | `/principals/{principalName}` | `204` | — | 空 | — |
| 11 | POST | `/principals/{principalName}/rotate` | `200` | `PrincipalWithCredentials` | 包装对象 | `principal`: `Principal`; `credentials`: object |
| 12 | POST | `/principals/{principalName}/reset` | `200` | `PrincipalWithCredentials` | 包装对象 | `principal`: `Principal`; `credentials`: object |
| 13 | GET | `/principals/{principalName}/principal-roles` | `200` | `PrincipalRoles` | 命名数组 | `roles`: array<`PrincipalRole`> |
| 14 | PUT | `/principals/{principalName}/principal-roles` | `201` | — | 空 | — |
| 15 | DELETE | `/principals/{principalName}/principal-roles/{principalRoleName}` | `204` | — | 空 | — |
| 16 | GET | `/principal-roles` | `200` | `PrincipalRoles` | 命名数组 | `roles`: array<`PrincipalRole`> |
| 17 | POST | `/principal-roles` | `201` | `PrincipalRole` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 18 | GET | `/principal-roles/{principalRoleName}` | `200` | `PrincipalRole` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 19 | PUT | `/principal-roles/{principalRoleName}` | `200` | `PrincipalRole` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 20 | DELETE | `/principal-roles/{principalRoleName}` | `204` | — | 空 | — |
| 21 | GET | `/principal-roles/{principalRoleName}/principals` | `200` | `Principals` | 命名数组 | `principals`: array<`Principal`> |
| 22 | GET | `/principal-roles/{principalRoleName}/catalog-roles/{catalogName}` | `200` | `CatalogRoles` | 命名数组 | `roles`: array<`CatalogRole`> |
| 23 | PUT | `/principal-roles/{principalRoleName}/catalog-roles/{catalogName}` | `201` | — | 空 | — |
| 24 | DELETE | `/principal-roles/{principalRoleName}/catalog-roles/{catalogName}/{catalogRoleName}` | `204` | — | 空 | — |
| 25 | GET | `/catalogs/{catalogName}/catalog-roles` | `200` | `CatalogRoles` | 命名数组 | `roles`: array<`CatalogRole`> |
| 26 | POST | `/catalogs/{catalogName}/catalog-roles` | `201` | `CatalogRole` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 27 | GET | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}` | `200` | `CatalogRole` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 28 | PUT | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}` | `200` | `CatalogRole` | 裸对象 | 资源自身字段（见 §3.1 / §3.4） |
| 29 | DELETE | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}` | `204` | — | 空 | — |
| 30 | GET | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/principal-roles` | `200` | `PrincipalRoles` | 命名数组 | `roles`: array<`PrincipalRole`> |
| 31 | GET | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | `200` | `GrantResources` | 命名数组 | `grants`: array<`GrantResource`> |
| 32 | PUT | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | `201` | — | 空 | — |
| 33 | POST | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | `201` | — | 空 | — |

形状判定规则（对本节全部行成立）：

- **空**：`204`，响应未声明 `content`。
- **命名数组**：顶层只有一个字段，且其类型是数组，字段名由规格指定。
- **裸对象**：顶层同时含 `name` 与 `entityVersion`，资源自身就是响应体。
- **包装对象**：顶层字段不含资源身份字段，需要再取一层才是资源。

### 4.2 包装对象只有 3 处

| 方法 | 路径 | 码 | 响应 schema | 顶层字段 |
| --- | --- | --- | --- | --- |
| POST | `/principals` | `201` | `PrincipalWithCredentials` | `principal`: `Principal`; `credentials`: object |
| POST | `/principals/{principalName}/rotate` | `200` | `PrincipalWithCredentials` | `principal`: `Principal`; `credentials`: object |
| POST | `/principals/{principalName}/reset` | `200` | `PrincipalWithCredentials` | `principal`: `Principal`; `credentials`: object |

`credentials` 在规格里是内联匿名对象 `{clientId, clientSecret}`，没有对应的具名 schema，
实现时按该形状直接映射即可，不必在规格里找一个叫 `PrincipalCredential` 的类型。

### 4.3 命名数组的容器字段

共 5 个列表响应，容器字段名由规格给定，且**并不统一**：

| 响应 schema | 容器字段 | 元素类型 | 元素 schema |
| --- | --- | --- | --- |
| `Catalogs` | `catalogs` | array<`Catalog`> | `Catalog` |
| `Principals` | `principals` | array<`Principal`> | `Principal` |
| `PrincipalRoles` | `roles` | array<`PrincipalRole`> | `PrincipalRole` |
| `CatalogRoles` | `roles` | array<`CatalogRole`> | `CatalogRole` |
| `GrantResources` | `grants` | array<`GrantResource`> | `GrantResource` |

注意 `roles` 被复用：同一个容器字段名下元素类型并不相同（`CatalogRole` 与 `PrincipalRole`）。
因此不能只按字段名反序列化，必须结合请求路径决定元素类型。

### 4.4 成功码：POST 不必然是 201

全部 33 个成功响应的码分布：

- `200`：19 次
- `201`：8 次
- `204`：6 次

| 方法 | 路径 | 成功码 | 响应 schema |
| --- | --- | --- | --- |
| POST | `/catalogs` | `201` | `Catalog` |
| POST | `/principals` | `201` | `PrincipalWithCredentials` |
| POST | `/principals/{principalName}/rotate` | `200` ← 非 201 | `PrincipalWithCredentials` |
| POST | `/principals/{principalName}/reset` | `200` ← 非 201 | `PrincipalWithCredentials` |
| POST | `/principal-roles` | `201` | `PrincipalRole` |
| POST | `/catalogs/{catalogName}/catalog-roles` | `201` | `CatalogRole` |
| POST | `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` | `201` | — |

上表 7 个 POST 里，2 个返回 `200`：`/principals/{principalName}/rotate`、`/principals/{principalName}/reset`。
其余 POST 返回 `201`。按「写操作一律 201」的惯例写客户端，会在这两个端点上把成功误判为失败。

### 4.5 错误码分布与规格遗漏

| 码 | 声明的 operation 数 | 含义 |
| --- | --- | --- |
| `403` | 31 / 33 | 调用者无权限 |
| `404` | 27 / 33 | 资源不存在 |
| `409` | 5 / 33 | 重名或 `entityVersion` 冲突 |

声明 `409` 的 5 个 operation：POST `/catalogs`、PUT `/catalogs/{catalogName}`、PUT `/principals/{principalName}`、PUT `/principal-roles/{principalRoleName}`、PUT `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}`。

`403` 未覆盖全部 operation：GET `/catalogs/{catalogName}/catalog-roles`、GET `/catalogs/{catalogName}/catalog-roles/{catalogRoleName}/grants` 只声明了 `200`。
这两个端点同属「列出某个 catalog 下的角色」与「列出某个角色的授权」，
规格漏写了错误响应，不是有意开放。

**实现侧说明（非规格内容）**：本实现对上述两个端点与同组其余端点一致地要求
`CATALOG_MANAGE_ACCESS`，即按「规格未声明也鉴权」的失败关闭方向处理，
见 `CatalogRoleController` 与 `docs/authorization.md`。


## Catalog 存储认证

新控制台先调用 `GET /api/console/v1/storage-capabilities`。按当前部署的存储类型和 methods 中的 storageType 过滤，enabled 为 false 时显示 reason。credentialSources 是角色签名来源，requiredFields 为认证字段。选择 ACCESS_KEY 签名还需提供 accessKeyId 与 secretAccessKey。可用身份随请求租户变动，不要跨租户缓存响应。

管理 API 在 storageConfigInfo 内接受 storageVendor、authMethod、credentialSource。S3 厂商为 AWS、MINIO、CEPH、VAST 或 OTHER，其他存储厂商标识与 storageType 相同。认证方式分别为 ACCESS_KEY、ASSUME_ROLE、SERVICE_PRINCIPAL、SERVICE_ACCOUNT、MANAGED_IDENTITY、WORKLOAD_IDENTITY、OBS_AGENCY、NONE。角色签名来源为 ACCESS_KEY 或 WORKLOAD_IDENTITY，其余方式省略来源。GCS 服务账号方式需要 serviceAccountJson，Azure 服务主体方式需要 tenantId、clientId 和 clientSecret。编辑沿用原密钥时保留 ID 掩码，切换厂商、认证方式或来源后重新提交凭据。只改描述时省略整个 storageConfigInfo。

部署示例（上线前按环境收紧授权，免密和自定义端点默认关闭）

```yaml
lakehouse:
  rest:
    storage:
      authentication:
        allow-static-credentials: true
        allow-legacy-identity-import: false
        allow-workload-identity: false
        workload-provider: IRSA
        role-locations:
          "[arn:aws:iam::123456789012:role/team]":
            - s3://warehouse/team/
        tenant-roles:
          "[实例UUID-域ID]":
            - arn:aws:iam::123456789012:role/team
        allow-custom-endpoint: false
        allowed-endpoints:
          - https://minio.example.org
        allowed-sts-endpoints:
          - https://minio.example.org
        realm-endpoints:
          "[实例UUID-域ID]":
            - https://minio.example.org
        allow-http-endpoint: false
        require-session-policy: true
```

平台身份需启用 s3-token、允许平台签名、配置角色及以斜线结束的授权前缀。受管域还要配置域授权与已有 realm-roots。未配置 tenant-roles 时，默认域可使用部署清单，受管域不能继承。配置映射后，每个域都要显式授权。workload-provider 只允许 EKS_POD_IDENTITY、IRSA、EC2，须在相应运行环境验证后开放。角色链会话上限按一小时处理。MinIO 等端点需同时开启自定义端点及精确地址白名单。服务端无法签发角色凭据时拒绝请求，旧版本可能在此情况下转发长期密钥。

**自定义端点升级提示**。启用前先盘点现有 Catalog 的 endpoint、endpointInternal 和 stsEndpoint。部署清单中的地址包含协议、主机及端口，须与目录逐字匹配，不支持通配符。使用自定义 STS 时必须同时加入 allowed-endpoints 与 allowed-sts-endpoints。受管域还需要在 realm-endpoints 下列出相同地址。配置了域映射时默认域也需明确列出，后台任务缺失域上下文时拒绝使用自定义端点。官方 AWS S3 默认地址不需要自定义授权。云平台身份的原有限制继续生效。

单域内网 MinIO 或 RustFS 的示例如下。仅对隔离内网显式启用 HTTP，线上优先使用 HTTPS。这里假定 S3 与 STS 共用端口。若签发器不同，分别填写两个来源，第二份清单只列签发器。保留现有会话降权策略。

```yaml
lakehouse:
  rest:
    storage:
      authentication:
        allow-custom-endpoint: true
        allow-http-endpoint: true
        allowed-endpoints: ["http://s3.internal:9000"]
        allowed-sts-endpoints: ["http://s3.internal:9000"]
```

先更新各实例配置再启用对应目录。撤销授权后，使用旧配置取票、打开文件以及仅修改目录属性均会受限，管理员仍可将存储配置改为已授权地址。已签发的云端票据遵循云端有效期。应用只校验来源，DNS、代理及实际网络出口仍需部署方限制。

默认拒绝通过旧 API 新建或切换到既无显式认证方式又无凭据的云存储类型。仅在受控导入历史配置时临时启用 lakehouse.rest.storage.authentication.allow-legacy-identity-import，导入完成立即关闭。此开关不授予角色，也不改写已有记录。

升级前将管理 API 的脱敏目录列表逐页交给 `python3 scripts/catalog-auth-preflight.py --providers s3-token,oss-sts < catalogs.json`，按实际签发器修改参数。工具不联网，不输出凭据。逐项复核历史身份、端点、权限收窄和签发能力，先整改再升级。控制台依次选择存储类型、区域、位置和认证方式，先测试读取，再按需勾选写入验证。测试只证明当前服务端探测的结果，长作业需另测续期。

### P1 平台身份

下表的认证方式只在部署开启、签发器可用、当前域具有相应前缀授权时生效。平台身份均默认关闭。请求中的 storageVendor 与 storageType 相同。无需配置凭据加密主密钥，也不要提交旧密钥或掩码。

| 存储 | authMethod | credentialSource | 目录配置 |
| --- | --- | --- | --- |
| OSS | ASSUME_ROLE | WORKLOAD_IDENTITY | roleArn、官方 OSS endpoint、oss:// 目录。禁止自定义 STS。能力响应的 ossWorkloadProvider 表示部署选用的签名来源。 |
| AZURE | MANAGED_IDENTITY | 省略 | 仅一个 abfss:// 容器下的目录，使用公有云 dfs.core.windows.net 地址。省略租户、应用和密钥。 |
| GCS | WORKLOAD_IDENTITY | 省略 | gs:// 桶下的目录，省略 gcsServiceAccount 和 serviceAccountJson。 |

下例汇总可用配置项。实际部署只打开所在环境对应的身份，并保留原先仍需使用的签发器。设置 require-catalog-signer=true 会停用平台身份。凭据管理器不能为 noop。

```yaml
lakehouse:
  rest:
    credential:
      providers: [s3-token, oss-sts, azure-sas, gcs-downscope]
      require-catalog-signer: false
    storage:
      authentication:
        allow-workload-identity: true
        oss-workload-provider: ACK_RRSA
        azure-managed-identity: true
        gke-workload-identity: true
        role-locations:
          "[acs:ram::1234567890123456:role/team]": ["oss://warehouse/team/"]
          "[AZURE_MANAGED_IDENTITY]": ["abfss://data@acct.dfs.core.windows.net/team/"]
          "[GKE_WORKLOAD_IDENTITY]": ["gs://warehouse/team/"]
```

role-locations 的键分别为目标 RAM 角色或固定的身份标识。受管域还要在 tenant-roles 中为实例和域分配同一键，并在 credential.realm-roots 中限制路径。目录前缀以斜线结束。启用前先检查权限，再测试读取，最后在隔离目录验证写入。

- ACK_RRSA 读取 ALIBABA_CLOUD_ROLE_ARN、ALIBABA_CLOUD_OIDC_PROVIDER_ARN 和 ALIBABA_CLOUD_OIDC_TOKEN_FILE，先取得源角色的临时身份。ECS_RAM 使用加固模式读取实例 RAM 角色。两者都需要源角色能扮演单独的目标角色，目标角色需信任源角色。引擎只收到目标角色的限权会话。参见[阿里云 OIDC](https://www.alibabacloud.com/help/en/ram/developer-reference/api-sts-2015-04-01-assumerolewithoidc)与[ECS 元数据](https://www.alibabacloud.com/help/en/ecs/user-guide/view-instance-metadata)。
- Azure 使用 VM 系统分配的托管身份，通过 IMDS 获取 Azure Storage 访问令牌，再申请用户委托密钥。需要分层命名空间、生成委托密钥的权限和目标目录数据权限。引擎仅获得目录 SAS。参见[托管身份](https://learn.microsoft.com/en-us/entra/identity/managed-identities-azure-resources/how-managed-identities-work-vm)与[委托密钥](https://learn.microsoft.com/en-us/rest/api/storageservices/get-user-delegation-key)。
- GKE 部署应启用 GKE 元数据服务，将 Kubernetes 服务账号绑定到有目标桶权限的 IAM 服务账号。先确认 Pod 拿到预期身份，避免在可访问节点身份的环境开启。服务端通过 Google STS 限制对象和列表前缀，只下发交换后的访问令牌。参见[GKE 工作负载身份](https://docs.cloud.google.com/kubernetes-engine/docs/concepts/workload-identity)与[访问边界](https://docs.cloud.google.com/iam/docs/downscoping-short-lived-credentials)。

### P2.1 华为云 OBS 委托

适用于 Paimon 和 Iceberg 目录。现有 OBS 访问密钥模式不变。委托默认关闭，需要带 `-Pobs-agency` 的服务端构建、允许平台身份、启用签发器、可读的 IAM 用户令牌文件和本域授权。Lance 不支持此方式。

下面是单域示例。部署时保留其他目录仍需使用的签发器，用真实委托方账号 ID、委托名称和目录替换示例值。受管域还要把同一授权键加入对应的 tenant-roles 并配置 credential.realm-roots。

```yaml
lakehouse:
  rest:
    credential:
      providers: [s3-token, oss-sts, azure-sas, gcs-downscope, obs-agency]
      require-catalog-signer: false
    storage:
      authentication:
        allow-workload-identity: true
        obs-iam-token-file: /run/secrets/lakehouse/obs-iam-token
        role-locations:
          "[obs:0123456789abcdef0123456789abcdef:lakehouse-reader]":
            - obs://warehouse/team/
```

`storageConfigInfo` 示例

```json
{
  "storageType": "OBS",
  "storageVendor": "OBS",
  "authMethod": "OBS_AGENCY",
  "domainId": "0123456789abcdef0123456789abcdef",
  "agencyName": "lakehouse-reader",
  "allowedLocations": ["obs://warehouse/team/data/"],
  "endpoint": "obs.cn-north-4.myhuaweicloud.com"
}
```

- 账号 ID 限 32 位小写十六进制，委托名称限 1 至 64 位英文字母、数字、点、短横线、下划线。授权键为 `obs:<domainId>:<agencyName>`。每个目录只配置一个非桶根路径。禁止自定义端点、长期密钥、credentialSource 和禁用 STS。
- 运维方将具备委托操作权限的 IAM 用户令牌以纯文本只读挂载，在过期前原子替换。服务端每次签发都重读文件，不负责续签源令牌。文件不可用或 IAM 拒绝时禁止回退到其他身份。不要把令牌放进目录或浏览器。
- 使用[华为云 IAM 委托临时访问密钥接口](https://support.huaweicloud.com/intl/en-us/api-iam/iam_04_0101.html)。委托本身只授予所需的 OBS 权限。临时策略对其他云服务不生效，避免复用含非 OBS 权限的委托。服务端请求 900 至 3600 秒的会话，以返回的到期时间为准。只读票限定对象读取、桶元数据和指定目录列举，写票增加对象写入、删除与分段操作。
- 关闭授权可以阻止新的请求和服务端缓存复用。已经下发的会话仍需按云端机制撤销或等待过期。回滚前暂停相关作业并处理委托目录，旧版本无法解析此类型。

### P2.2 腾讯云 COS CAM 角色

默认关闭。使用 `-Pcos-cam` 构建服务端，开启平台身份，保留现有签发器并追加 `cos-cam`。下面为单域配置示例。受管域还需在对应的 `tenant-roles` 中列出同一个角色 ARN 并配置 `credential.realm-roots`。源身份只授予扮演目标角色的权限，目标角色只授予必要的 COS 目录权限。

```yaml
lakehouse.rest:
  credential:
    providers: [s3-token, oss-sts, azure-sas, gcs-downscope, obs-agency, cos-cam]
    require-catalog-signer: false
  storage.authentication:
    allow-workload-identity: true
    cos-cam-credentials-file: /run/secrets/lakehouse/cos-session.json
    role-locations:
      "[qcs::cam::uin/12345678:roleName/lakehouse-reader]":
        - cosn://warehouse-1250000000/team/
```

部署方只读挂载[腾讯云实例角色临时身份](https://cloud.tencent.com/document/product/213/47668)的 JSON 文件，顶层包含 `TmpSecretId`、`TmpSecretKey`、`Token` 和整数秒时间戳 `ExpiredTime`。部署方在到期前原子替换文件。每次换票重读文件，服务端不访问实例元数据。请勿把文件内容放进 Catalog。能力接口检查文件可读性，签发时再校验内容和有效期。

`storageConfigInfo` 示例

```json
{
  "storageType": "COS",
  "storageVendor": "COS",
  "authMethod": "CAM_ROLE",
  "roleArn": "qcs::cam::uin/12345678:roleName/lakehouse-reader",
  "bucketRegion": "ap-guangzhou",
  "endpoint": "cos.ap-guangzhou.myqcloud.com",
  "allowedLocations": ["cosn://warehouse-1250000000/team/data/"]
}
```

- 角色 ARN 可用角色名或数字角色 ID，须精确匹配管理员授权。桶名末尾为 APPID，角色所属账号 UIN 来自 ARN。只允许一个非桶根目录、对应区域的官方 HTTPS 端点。禁止混填静态密钥、签名来源、禁用 STS 或自定义端点。当前未接入要求 ExternalId 的角色。
- 平台按 [TC3 签名](https://cloud.tencent.com/document/api/213/30654)调用 [AssumeRole](https://cloud.tencent.com/document/api/1312/48197)，请求 900 至 3600 秒的会话。使用实际返回的过期时间。只读票允许指定前缀的对象读取和[按前缀列举](https://cloud.tencent.com/document/practice/436/71307)，写票追加上传、删除和分段操作。拒签、缺少令牌或身份过期时禁止回退。
- 撤权阻止新请求和服务端缓存复用。已发会话须在云端撤销或等待过期。回滚前先迁移使用该方式的目录。引擎要求和验证范围见[本地复验](integration/object-storage.md#cos-cam-本地复验)。
