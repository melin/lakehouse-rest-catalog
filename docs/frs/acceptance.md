# 需求验收核对记录

[回到需求台账](../../FRS.md) · FRS-0001 至 FRS-0034 的基线提交 [6b7ff91](https://github.com/melin/lakehouse-rest-catalog/commit/6b7ff91)。FRS-0012、FRS-0020 和 FRS-0021 后续依据第二批报告补证，详见该条记录。首批仅将本次 Surefire 报告中有对应断言、执行成功且未跳过的场景计为通过。每行链接到测试类并列明方法。未覆盖的部分保留待验收。

使用 JDK 17，已缓存 Maven 依赖及控制台静态资源。复验命令如下。

~~~bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=AccessTokenServiceTests,AuthorizationTests,CatalogEndpointAuthorizationTests,IcebergRestCatalogApiTests,PaimonRestCatalogApiTests,LanceRestCatalogApiTests,LanceCredentialAccessTests,StorageCredentialCacheTests,DataPolicyApiTests,TagMaskBindingApiTests,MultiFormatGovernanceTests,ExecutionClusterApiTests,QualityRuleContractTests,QualityScheduleTests,LineageApiTests,LineageAuthorizationTests,SensitivityApiTests,SensitivityLifecycleTests,OptimizationApiTests test
~~~

本次定向回归执行 19 个测试类、178 个测试，全部通过。测试用例数和业务验收场景数分别统计。全量测试在 StaticCredentialApiTests 的 S3A 访问重试时中止。未重跑 Spark、Flink、真实云存储和数据库升级矩阵。历史结果仅供定位，不能替代本轮场景通过记录。

### 第二批逐模块复核

FRS-0035 至 FRS-0170 中原标为待复核的 107 项采用 [cf5023f](https://github.com/melin/lakehouse-rest-catalog/commit/cf5023f) 的代码。下列命令分别运行，JDK 17，Maven 使用本地依赖。原文中的复核目标保留在每个编号下。通过只对应同名场景，静态校验只证明所检查的配置或源码。未执行、零用例及跳过均不计通过。

~~~bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false '-Dtest=*Tests,!StaticCredentialApiTests,!CredentialAccessSplitTests,!StorageCredentialApiTests,!StaticCredentialDisabledApiTests,!CredentialRevokeApiTests' test
mvn -o -fae -pl :lakehouse-rest-engine-auth,:lakehouse-rest-optimizer,:lakehouse-rest-spark-3.5,:lakehouse-rest-spark-4.1,:lakehouse-rest-flink-1.20,:lakehouse-rest-flink-2.3 -am -Dsurefire.failIfNoSpecifiedTests=false '-Dtest=*Tests,!*Live*,!*S3*' test
(cd lakehouse-rest-console && npm test)
for check in console iceberg-endpoints lance-endpoints lineage-doc spark-sql-doc k8s-manifests
do
  python3.11 scripts/verify-$check.py
done
~~~

| 范围 | 结果与边界 |
| --- | --- |
| 服务端 | 949 项通过。此前 S3A 访问重试，命令明确排除 5 个凭据相关类。扫描内核 5 项通过，两次构建重复运行，不累计。 |
| 引擎认证、优化器 | 分别通过 30 和 64 项。 |
| Spark 3.5、4.1 | 各 167 项通过、31 项跳过。未运行 Live 与 S3 类。两版本都命中相应方法才计通过。 |
| Flink 1.20、2.3 | 两版 SQL 类均执行 0 项。需接入运行中的服务复验。 |
| 控制台 | Node 160 项通过，源码检查 266 项通过。没有运行浏览器交互验收。 |
| 契约、文档和部署 | Iceberg 16 项、Lance 13 项、血缘 6 项、Spark SQL 28 项及 K8s 清单校验通过。未执行云端发布、存储访问或集群变更。 |

以下记录按 FRS 编号排列。标记为待验收的场景列出补验动作和预期，未将设计中的扩展能力计为已交付。

### 第二批模块复核结果（历史快照）

下表仅统计本批 107 条需求。点击模块查看规格，点击编号查看未完成的验收条件。

| 模块 | 已完成 | 待验收 | 待验收编号 |
| --- | ---: | ---: | --- |
| [catalog-admin](../../openspec/specs/catalog-admin/spec.md) | 1 | 3 | [FRS-0035](#frs-0035)、[FRS-0036](#frs-0036)、[FRS-0037](#frs-0037) |
| [paimon](../../openspec/specs/paimon/spec.md) | 0 | 8 | [FRS-0039](#frs-0039)、[FRS-0040](#frs-0040)、[FRS-0041](#frs-0041)、[FRS-0042](#frs-0042)、[FRS-0043](#frs-0043)、[FRS-0044](#frs-0044)、[FRS-0045](#frs-0045)、[FRS-0046](#frs-0046) |
| [materialization](../../openspec/specs/materialization/spec.md) | 0 | 1 | [FRS-0047](#frs-0047) |
| [iceberg](../../openspec/specs/iceberg/spec.md) | 4 | 2 | [FRS-0052](#frs-0052)、[FRS-0053](#frs-0053) |
| [lance](../../openspec/specs/lance/spec.md) | 3 | 2 | [FRS-0055](#frs-0055)、[FRS-0057](#frs-0057) |
| [identity](../../openspec/specs/identity/spec.md) | 1 | 2 | [FRS-0062](#frs-0062)、[FRS-0064](#frs-0064) |
| [console-auth](../../openspec/specs/console-auth/spec.md) | 1 | 2 | [FRS-0066](#frs-0066)、[FRS-0067](#frs-0067) |
| [sso](../../openspec/specs/sso/spec.md) | 2 | 1 | [FRS-0068](#frs-0068) |
| [storage](../../openspec/specs/storage/spec.md) | 1 | 4 | [FRS-0072](#frs-0072)、[FRS-0073](#frs-0073)、[FRS-0074](#frs-0074)、[FRS-0168](#frs-0168) |
| [vending](../../openspec/specs/vending/spec.md) | 1 | 4 | [FRS-0075](#frs-0075)、[FRS-0077](#frs-0077)、[FRS-0078](#frs-0078)、[FRS-0169](#frs-0169) |
| [engine-auth](../../openspec/specs/engine-auth/spec.md) | 1 | 1 | [FRS-0080](#frs-0080) |
| [spark-sql](../../openspec/specs/spark-sql/spec.md) | 0 | 4 | [FRS-0081](#frs-0081)、[FRS-0082](#frs-0082)、[FRS-0083](#frs-0083)、[FRS-0084](#frs-0084) |
| [spark-connector](../../openspec/specs/spark-connector/spec.md) | 0 | 3 | [FRS-0085](#frs-0085)、[FRS-0086](#frs-0086)、[FRS-0087](#frs-0087) |
| [flink](../../openspec/specs/flink/spec.md) | 0 | 2 | [FRS-0088](#frs-0088)、[FRS-0089](#frs-0089) |
| [console](../../openspec/specs/console/spec.md) | 1 | 4 | [FRS-0090](#frs-0090)、[FRS-0092](#frs-0092)、[FRS-0093](#frs-0093)、[FRS-0094](#frs-0094) |
| [console-catalog](../../openspec/specs/console-catalog/spec.md) | 0 | 2 | [FRS-0095](#frs-0095)、[FRS-0096](#frs-0096) |
| [console-table](../../openspec/specs/console-table/spec.md) | 0 | 2 | [FRS-0097](#frs-0097)、[FRS-0098](#frs-0098) |
| [preview](../../openspec/specs/preview/spec.md) | 1 | 3 | [FRS-0099](#frs-0099)、[FRS-0100](#frs-0100)、[FRS-0101](#frs-0101) |
| [data-policy](../../openspec/specs/data-policy/spec.md) | 2 | 1 | [FRS-0104](#frs-0104) |
| [sensitive-data](../../openspec/specs/sensitive-data/spec.md) | 2 | 4 | [FRS-0107](#frs-0107)、[FRS-0108](#frs-0108)、[FRS-0110](#frs-0110)、[FRS-0112](#frs-0112) |
| [lineage](../../openspec/specs/lineage/spec.md) | 1 | 4 | [FRS-0113](#frs-0113)、[FRS-0114](#frs-0114)、[FRS-0115](#frs-0115)、[FRS-0116](#frs-0116) |
| [data-quality](../../openspec/specs/data-quality/spec.md) | 0 | 5 | [FRS-0122](#frs-0122)、[FRS-0123](#frs-0123)、[FRS-0124](#frs-0124)、[FRS-0125](#frs-0125)、[FRS-0126](#frs-0126) |
| [execution-cluster](../../openspec/specs/execution-cluster/spec.md) | 0 | 2 | [FRS-0130](#frs-0130)、[FRS-0131](#frs-0131) |
| [table-optimization](../../openspec/specs/table-optimization/spec.md) | 1 | 3 | [FRS-0132](#frs-0132)、[FRS-0134](#frs-0134)、[FRS-0135](#frs-0135) |
| [coordination](../../openspec/specs/coordination/spec.md) | 0 | 3 | [FRS-0136](#frs-0136)、[FRS-0137](#frs-0137)、[FRS-0138](#frs-0138) |
| [audit](../../openspec/specs/audit/spec.md) | 0 | 3 | [FRS-0139](#frs-0139)、[FRS-0140](#frs-0140)、[FRS-0141](#frs-0141) |
| [persistence](../../openspec/specs/persistence/spec.md) | 0 | 1 | [FRS-0160](#frs-0160) |
| [engineering](../../openspec/specs/engineering/spec.md) | 1 | 0 | — |
| [operations](../../openspec/specs/operations/spec.md) | 0 | 5 | [FRS-0162](#frs-0162)、[FRS-0163](#frs-0163)、[FRS-0164](#frs-0164)、[FRS-0165](#frs-0165)、[FRS-0170](#frs-0170) |
| [deployment](../../openspec/specs/deployment/spec.md) | 0 | 2 | [FRS-0166](#frs-0166)、[FRS-0167](#frs-0167) |

### P0 修复回归

基于 223692a 的工作区，JDK 17 首轮 180 项通过。追加双向多层血缘与密钥轮换后，重跑 LineageAuthorizationTests 和 ConsoleAuthEndpointTests 共 38 项通过，其中新增 2 项。以下命令为合并复验范围。

~~~bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=SensitivityPushScanTests,ScanCallbackAuthTests,FlywayBaselineTests,ManagementApiTests,IdentityProviderApiTests,IdentityProviderServiceTests,ConsoleAuthOidcConfigTests,ConsoleAuthEndpointTests,OidcServiceTests,TokenExchangeTests,LayerArchitectureTests,GovernanceArchitectureTests,IdentityProviderSettingsTests,LineageAuthorizationTests,LineageApiTests,PaimonPreviewReadTests,IcebergPreviewTableTests,DataPolicyApiTests,PolicyPreviewTests,PermissionManagementTests,ProtocolIsolationTests test
~~~

控制台 npm test 160 项、npm run build 及 verify-console.py 266 项通过。Flyway 在 H2 的 MySQL、PostgreSQL 兼容模式验证，未连接真实数据库。该轮未执行浏览器端到端、外部 IdP 或真实非空 Iceberg 快照验收。后续见 [121965a 真实环境补验与 V12、V13 升级](p0-live-121965a.md)。上表保留第二批历史统计，当前状态以 FRS.md 为准。

## FRS-0001

[authorization · 令牌验证](../../openspec/specs/authorization/spec.md#requirement-令牌验证)

- 场景验收 FRS-0001 · 到达令牌的到期时间 · 通过 · 该令牌即刻失效。 [AccessTokenServiceTests.tokenExpiresExactlyAtTheTtlBoundary](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AccessTokenServiceTests.java)

FRS-0001 通过

## FRS-0002

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0002)。依据见[AuthorizationService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AuthorizationService.java)、[PermissionManagementTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PermissionManagementTests.java)、[AuthorizationTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java)。

[authorization · 授权范围](../../openspec/specs/authorization/spec.md#requirement-授权范围)

- 场景验收 FRS-0002 · 主体只有某列的访问授权 · 通过 · 整表访问被拒绝。 [AuthorizationTests.columnGrantDoesNotAuthorizeTheWholeTable](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java)
- 场景验收 FRS-0002 · 主体通过角色获得某表权限，随后该授权被撤销且无其他授权 · 通过 · 后续判权拒绝该操作。

FRS-0002 通过

## FRS-0003

[authorization · 目录接口授权](../../openspec/specs/authorization/spec.md#requirement-目录接口授权)

- 场景验收 FRS-0003 · 客户端访问公开配置发现端点 · 通过 · 无需数据访问权限即可取得引导配置。 [CatalogEndpointAuthorizationTests.configEndpointStaysPublic](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogEndpointAuthorizationTests.java)
- 场景验收 FRS-0003 · 只有列表权限的用户请求写入 · 通过 · 写请求被拒绝。 [CatalogEndpointAuthorizationTests.listAccessDoesNotAllowWrites](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogEndpointAuthorizationTests.java)

FRS-0003 通过

## FRS-0004

[catalog · 协议与目录匹配](../../openspec/specs/catalog/spec.md#requirement-协议与目录匹配)

- 场景验收 FRS-0004 · 对 Paimon 目录请求 Iceberg 表接口 · 通过 · 返回格式不匹配错误，目录中的表保持原状。 [IcebergRestCatalogApiTests.icebergPathsOnAPaimonCatalogReportTheFormatMismatch](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)

FRS-0004 通过

## FRS-0005

[catalog · 重命名保留位置](../../openspec/specs/catalog/spec.md#requirement-重命名保留位置)

- 场景验收 FRS-0005 · 对已有表执行目录内重命名 · 通过 · 通过新名称读取到原位置，旧名称不再指向这张表。 [IcebergRestCatalogApiTests.renameMovesTheNameWithoutMovingTheData](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)、[PaimonRestCatalogApiTests.renamingATableChangesTheNameButNotTheDataLocation](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

FRS-0005 通过

## FRS-0006

[catalog · Lance 注册生命周期](../../openspec/specs/catalog/spec.md#requirement-lance-注册生命周期)

- 场景验收 FRS-0006 · 调用注册接口时目标路径没有现存数据集 · 通过 · 注册失败。 [LanceRestCatalogApiTests.registerRequiresAnExistingDataset](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java)
- 场景验收 FRS-0006 · 注销已注册的 Lance 数据集 · 通过 · 移除注册并保留底层数据。 [LanceRestCatalogApiTests.deregisterKeepsTheDataAndReleasesTheNamespace](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java)

FRS-0006 通过

## FRS-0007

[credential-vending · 按凭据类型授权](../../openspec/specs/credential-vending/spec.md#requirement-按凭据类型授权)

- 场景验收 FRS-0007 · 调用者具备取票权限和所需表权限，缺少密钥访问权限 · 通过 · 可领取可用的短期票据，转发长期密钥的请求被拒绝。 [LanceCredentialAccessTests.shortLivedTicketNeedsOnlyTheCredentialGrant](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java)、[LanceCredentialAccessTests.storedKeyPairAlsoNeedsTheSecretGrant](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java)

FRS-0007 通过

## FRS-0008

[credential-vending · 缓存隔离与并发](../../openspec/specs/credential-vending/spec.md#requirement-缓存隔离与并发)

- 场景验收 FRS-0008 · 多个调用者同时解析同一未命中的缓存键 · 通过 · 并发调用共用一次签发，失败结果不写入缓存。 [StorageCredentialCacheTests.concurrentMissesMintExactlyOnce](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialCacheTests.java)、[StorageCredentialCacheTests.aFailureIsNotCached](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialCacheTests.java)

FRS-0008 通过

## FRS-0009

[credential-vending · 按目录作废](../../openspec/specs/credential-vending/spec.md#requirement-按目录作废)

- 场景验收 FRS-0009 · 作废前开始的签发在作废后完成 · 通过 · 其结果不写回缓存，其他目录已有缓存仍可使用。 [StorageCredentialCacheTests.aMintThatFinishesAfterARevokeIsNotStored](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialCacheTests.java)、[StorageCredentialCacheTests.revokeDropsBothTableAndCatalogKeysOfOneCatalogOnly](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialCacheTests.java)

FRS-0009 通过

## FRS-0010

[data-policy · 表达式与版本](../../openspec/specs/data-policy/spec.md#requirement-表达式与版本)

- 场景验收 FRS-0010 · 提交非法表达式 · 通过 · 拒绝写入且不产生新策略版本。 [DataPolicyApiTests.invalidExpressionsAreRejectedAndNothingIsStored](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)

FRS-0010 通过

## FRS-0011

[data-policy · 标签脱敏决策](../../openspec/specs/data-policy/spec.md#requirement-标签脱敏决策)

- 场景验收 FRS-0011 · 同一列命中标签模板和显式脱敏 · 通过 · 返回显式规则，并在冲突信息中列出被排除的绑定。 [TagMaskBindingApiTests.explicitMaskWinsAndTheConflictIsReported](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java)
- 场景验收 FRS-0011 · 隐藏列命中标签脱敏 · 通过 · 列继续隐藏，不添加标签脱敏输出。 [TagMaskBindingApiTests.hiddenColumnRefusesTheTagMask](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java)

FRS-0011 通过

## FRS-0012

**P0 · 已有证据通过**　已有两个 Spark 版本的报告同时覆盖策略读取原值和用户谓词比较脱敏值。

仅认定 Spark 求值顺序，不外推到其他连接器。依据见[PolicyInjectionRule](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyInjectionRule.scala)、[PolicySparkTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySparkTests.scala)。

[data-policy · Spark 求值顺序](../../openspec/specs/data-policy/spec.md#requirement-spark-求值顺序)

- 场景验收 FRS-0012 · 用户过滤一个已脱敏的列 · 通过 · 沿用 cf5023f 的 Surefire 报告，Spark 3.5、4.1 的 PolicySparkTests 各 19 项，失败、错误和跳过均为 0。两份 TEST-io.github.melin.lakehouse.rest.spark.PolicySparkTests.xml 均包含 rowFilterSeesOriginalValuesOfMaskedColumns（salary 置空前按原值过滤，得到 ID 2、3）和 userPredicateComparesMaskedValues（按掩码手机号过滤，仅命中 ID 1）。报告来自本地构建目录，未入库。

FRS-0012 通过

## FRS-0013

[data-policy · 按格式校验策略并跟随表身份](../../openspec/specs/data-policy/spec.md#requirement-按格式校验策略并跟随表身份)

- 场景验收 FRS-0013 · 用户对 Iceberg required 列或 Lance 非空列配置置空脱敏 · 通过 · 拒绝发布，已发布的合法策略在跨库改名后仍可按新名称读取，删除或注销后同名新表不继承该策略。 [MultiFormatGovernanceTests.icebergRequiredColumnsAndCrossNamespaceRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)、[MultiFormatGovernanceTests.lanceLatestSchemaAndProtectedRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)

FRS-0013 通过

## FRS-0014

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0014)。依据见[PolicyInjectionRule](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyInjectionRule.scala)、[MultiFormatPolicyLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)、[IcebergCredentialService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)。

[data-policy · Spark 目录别名与受保护表取票](../../openspec/specs/data-policy/spec.md#requirement-spark-目录别名与受保护表取票)

- 场景验收 FRS-0014 · 同一张表通过两个本地目录名读取 · 通过 · 两次查询执行相同的行过滤、列脱敏和隐藏列规则，改写目录标识或撤销 SELECT 后的新查询失败。
- 场景验收 FRS-0014 · 取票成功后管理员发布策略 · 通过 ·  Iceberg 委派加载和 Lance 普通描述均不携带凭据，Iceberg 凭据刷新和 Lance 显式取票返回 403。

Paimon 别名隐藏列问题已修复，[双版本回归](p0-evidence-ce46f31.md#修复回归)覆盖三种格式。

FRS-0014 通过

## FRS-0015

[data-quality · 规则发布与运行快照](../../openspec/specs/data-quality/spec.md#requirement-规则发布与运行快照)

- 场景验收 FRS-0015 · 使用过期 baseVersion 更新规则 · 通过 · 返回冲突，已申请运行的快照保持原版本。 [DataPolicyApiTests.qualityRulePublicationUsesImmutableVersions](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)

FRS-0015 通过

## FRS-0016

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0016)。

[data-quality · 批次判定](../../openspec/specs/data-quality/spec.md#requirement-批次判定)

- 场景验收 FRS-0016 · 一行同时命中 FLAG 与 DROP · 通过 · 两行中一行同时命中两条规则，各失败一次，批次违规、丢弃各一行。
- 场景验收 FRS-0016 · 输入为空 · 通过 · 六组零行巡检返回 NO_DATA，契约测试验证通过率为空。

FRS-0016 通过

## FRS-0017

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0017)。

[data-quality · 运行回写](../../openspec/specs/data-quality/spec.md#requirement-运行回写)

- 场景验收 FRS-0017 · 相同最终结果按不同规则顺序再次提交 · 通过 · 换序重报成功，回读按规则 ID 排序，统计与提交引用保持一致。
- 场景验收 FRS-0017 · 成功结果缺少任一快照规则 · 通过 · 分别省略两条规则中的一条均返回 400，运行保持 QUEUED。
- 场景验收 FRS-0017 · 已确定提交状态的运行收到不同结果 · 通过 · 返回冲突，原结果保留。 [DataPolicyApiTests.qualityRulePublicationUsesImmutableVersions](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)

FRS-0017 通过

## FRS-0018

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0018)。

[data-quality · 自动巡检](../../openspec/specs/data-quality/spec.md#requirement-自动巡检)

- 场景验收 FRS-0018 · 已配置派发且具备权限的管理员以 profile=true 指定格式不匹配或越界的版本号 · 通过 · 管理员已配置派发时，错误前缀、零和超出 Long 范围的版本均返回 400。
- 场景验收 FRS-0018 · 固定版本后追加一行 · 通过 · 原版本读 2 行，追加后新版读 3 行，不存在的版本返回 ERROR，巡检未产生提交。

FRS-0018 通过

## FRS-0019

[data-quality · 多格式质量规则和运行隔离](../../openspec/specs/data-quality/spec.md#requirement-多格式质量规则和运行隔离)

- 场景验收 FRS-0019 · Iceberg 或原生 Lance 表申请普通批次运行并重复提交相同结果，随后改名并在删除或注销后同名重建 · 通过 · 改名后仍只有一条运行记录，同名新表查不到原表的规则和运行历史。 [MultiFormatGovernanceTests.icebergRequiredColumnsAndCrossNamespaceRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)、[MultiFormatGovernanceTests.lanceLatestSchemaAndProtectedRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)

FRS-0019 通过

## FRS-0020

**其余模块 · 已有证据通过**　两版 Spark 的六行输入包含重复键、空键、空时间及未来一秒的时间戳。已有逐规则计数及分流断言。

认定批次规则场景，不扩展到真实存储提交。依据见[QualityEnhancedTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala)、[QualityBatch](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)。

[data-quality · 批内唯一性和时效性](../../openspec/specs/data-quality/spec.md#requirement-批内唯一性和时效性)

- 场景验收 FRS-0020 · 空键或空时间戳 · 通过 · cf5023f 的 Spark 3.5、4.1 本地 Surefire 报告中，QualityEnhancedTests 各 2 项均成功，无跳过。thresholdAndProfileNeverWrite 使用固定时间和 60 秒闭区间，六行中每条规则 3 通过、2 失败、1 未知，批次 5 行违规。routeOnceAndReconcile 确认空键与空时间的记录命中全部三条规则，超时与未来各一行丢弃，仅 ID 4 写入主表。

FRS-0020 通过

## FRS-0021

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0021)。

[data-quality · 写入阻断与隔离](../../openspec/specs/data-quality/spec.md#requirement-写入阻断与隔离)

- 场景验收 FRS-0021 · 边界与重叠违规 · 通过 · 两版 Spark 的 routeOnceAndReconcile 使用阈值 0.5，主表仅 ID 4，隔离 3 行，丢弃 2 行。空键重叠行携带规则 a、b、c。
- 场景验收 FRS-0021 · 隔离写入结果不确定 · 通过 · 同一用例模拟隔离回调抛出 IOException，断言隔离 UNKNOWN、主表 NOT_STARTED。确认隔离引用后再次执行，若重复调用隔离写入则断言失败，主表最终 COMMITTED。此结论限于批次恢复逻辑。
- 场景验收 FRS-0021 · Iceberg 和 Lance 主表提交后丢失响应 · 通过 · 主表提交后响应丢失为 UNKNOWN，核实后仅补主表引用，隔离引用不变，重报无新提交。

FRS-0021 通过

## FRS-0022

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0022)。

[data-quality · 三格式表级巡检计划](../../openspec/specs/data-quality/spec.md#requirement-三格式表级巡检计划)

- 场景验收 FRS-0022 · 修改已被其他管理员更新的计划 · 通过 · 两位管理员使用同一 etag 并发更新，一方成功，另一方收到 409 并刷新最新配置。
- 场景验收 FRS-0022 · 同表已有部署配置 · 通过 · 部署计划标为只读，PUT 和 DELETE 均返回 409。

FRS-0022 通过

## FRS-0023

[data-quality · 定时巡检](../../openspec/specs/data-quality/spec.md#requirement-定时巡检)

- 场景验收 FRS-0023 · 同一窗口内重复触发 · 通过 · 已申请的快照不变，下一窗口才重新选取最新快照。 [QualityScheduleTests.fixesSnapshotOncePerWindowAcrossTicks](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java)

FRS-0023 通过

## FRS-0024

[execution-cluster · 配置读写](../../openspec/specs/execution-cluster/spec.md#requirement-配置读写)

- 场景验收 FRS-0024 · 首次读取尚未配置集群的目录 · 通过 · 返回执行集群资源不存在的 404。 [ExecutionClusterApiTests.readingBeforeConfiguredIs404WithItsOwnResourceType](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java)
- 场景验收 FRS-0024 · 更新自建集群时省略 kubeconfig · 通过 · 沿用已保存的配置，读取响应不回显原文。 [ExecutionClusterApiTests.omittedKubeconfigKeepsTheStoredOneOnUpdate](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java)

FRS-0024 通过

## FRS-0025

[execution-cluster · 并发与解析](../../openspec/specs/execution-cluster/spec.md#requirement-并发与解析)

- 场景验收 FRS-0025 · 提交过期实体版本 · 通过 · 拒绝覆盖新配置。 [ExecutionClusterApiTests.staleEntityVersionIsRejected](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java)
- 场景验收 FRS-0025 · 只请求解析多上下文配置 · 通过 · 返回各上下文解析结果且不保存集群配置。 [ExecutionClusterApiTests.parsesKubeconfigForEveryContextWithoutPersistingIt](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java)

FRS-0025 通过

## FRS-0026

[lineage · 上报幂等](../../openspec/specs/lineage/spec.md#requirement-上报幂等)

- 场景验收 FRS-0026 · 同一次运行按相同内容重报 · 通过 · 累计关系不重复计数。 [LineageApiTests.duplicateRunIsIdempotentAndDoesNotDoubleCount](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java)
- 场景验收 FRS-0026 · 同一运行标识携带不同内容 · 通过 · 返回冲突。 [LineageApiTests.sameRunIdWithDifferentContentIsConflictNotSilentDedup](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java)

FRS-0026 通过

## FRS-0027

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0027)。

[lineage · 运行快照](../../openspec/specs/lineage/spec.md#requirement-运行快照)

- 场景验收 FRS-0027 · INSERT 后执行 MERGE 并再次写入，再查看首次运行 · 通过 · LineageLiveServerTests 按运行 ID 重查 INSERT、MERGE 和追加写入。历史列边不随写入改变，隐藏 amount 后首次运行与 MERGE 均只向受限读者展示可见列。
- 场景验收 FRS-0027 · 查询缺少快照的存量运行 · 通过 · 返回 LEGACY_UNAVAILABLE，禁止用累计列边补齐。 [LineageApiTests.oldRunDoesNotFallBackToCurrentColumnEdges](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java)

FRS-0027 通过

## FRS-0028

[lineage · 来源授权](../../openspec/specs/lineage/spec.md#requirement-来源授权)

- 场景验收 FRS-0028 · 调用者缺少仅在列映射中出现的来源表描述权限 · 通过 · 拒绝该次上报。 [LineageAuthorizationTests.columnLevelSourceWithoutDescribeIsRejected](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageAuthorizationTests.java)

FRS-0028 通过

## FRS-0029

[sensitive-data · 人工复核](../../openspec/specs/sensitive-data/spec.md#requirement-人工复核)

- 场景验收 FRS-0029 · 重复确认同一发现 · 通过 · 标签不重复创建。 [SensitivityApiTests.confirmedFindingBecomesAManualTagAndDecideIsIdempotent](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityApiTests.java)
- 场景验收 FRS-0029 · 拒绝发现后在抑制有效时再次扫描 · 通过 · 同一列的同类结论不会重新出现。 [SensitivityApiTests.rejectedFindingIsSuppressedSoTheNextScanDoesNotBringItBack](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityApiTests.java)

FRS-0029 通过

## FRS-0030

[sensitive-data · 表生命周期](../../openspec/specs/sensitive-data/spec.md#requirement-表生命周期)

- 场景验收 FRS-0030 · 表重命名后查询标签 · 通过 · 标签关联到新表名。 [SensitivityLifecycleTests.renamingATableMovesItsTags](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityLifecycleTests.java)
- 场景验收 FRS-0030 · 删除带标签和识别发现的表 · 通过 · 移除对应标签及发现。 [SensitivityLifecycleTests.droppingATableTakesItsTagsAndFindingsWithIt](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityLifecycleTests.java)

FRS-0030 通过

## FRS-0031

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0031)。

[sensitive-data · 多格式元数据扫描和标签迁移](../../openspec/specs/sensitive-data/spec.md#requirement-多格式元数据扫描和标签迁移)

- 场景验收 FRS-0031 · 进程内元数据扫描读取不到 Lance manifest 或 manifest 损坏 · 通过 · 同一 Lance 目录的缺失、截断和有效清单分别扫描，tablesFailed=2，正常表扫描 1 列。

FRS-0031 通过

## FRS-0032

[table-optimization · 策略解析](../../openspec/specs/table-optimization/spec.md#requirement-策略解析)

- 场景验收 FRS-0032 · 表级设置覆盖目录默认值 · 通过 · 按表级值执行，未覆盖的设置继承目录默认值。 [OptimizationApiTests.catalogDefaultsApplyAndTableOverridesWin](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)
- 场景验收 FRS-0032 · 对 Lance 启用孤儿文件清理 · 通过 · 拒绝该动作。 [OptimizationApiTests.lanceUsesItsOwnKeysAndRefusesOrphan](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)

FRS-0032 通过

## FRS-0033

[table-optimization · 批次重试](../../openspec/specs/table-optimization/spec.md#requirement-批次重试)

- 场景验收 FRS-0033 · 请求优化已在活动批次中的表 · 通过 · 拒绝重复提交。 [OptimizationApiTests.manualRunRejectsTableAlreadyInAnActiveBatch](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)
- 场景验收 FRS-0033 · 部分表执行成功后发起重试 · 通过 · 只提交失败表。 [OptimizationApiTests.partialSuccessThenRetryOnlyFailedTables](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)

FRS-0033 通过

## FRS-0034

[table-optimization · 终态保护](../../openspec/specs/table-optimization/spec.md#requirement-终态保护)

- 场景验收 FRS-0034 · 较早提交代次携带旧围栏值上报 · 通过 · 旧结果无法覆盖当前执行结果。 [OptimizationApiTests.submissionLeaseFencingDropsStaleWriteBack](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)、[OptimizationApiTests.staleReportIsRejectedByFence](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)

- 场景验收 FRS-0034 · 维护回报响应丢失后重试 · 通过 · 接口回归验证相同回报、冲突和过期代次。双版本三格式在回环接收器连续返回 503 后重取清单，未重复维护。 [第三批验收](maintenance-cleanup.md)

FRS-0034 通过

## FRS-0035

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0035)。

[catalog-admin · 目录生命周期](../../openspec/specs/catalog-admin/spec.md#requirement-目录生命周期) · [原始范围](../../docs/management-api-overview.md) · 创建时校验格式、名称、前缀和仓库位置，修改不得切换格式，删除检查依赖。

- 实现与配置 · [ManagementCatalogService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ManagementCatalogService.java)
- 场景验收 FRS-0035 · 创建目录后尝试切换格式或删除目录 · 通过 · 保留原格式并按依赖关系清理目录对象和授权。[ManagementApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) `catalogLifecycleAndVersioning`、`deletionSemantics`、`deletingCatalogCascadesDatabasesAndPermissions`、`catalogFormatDrivesProtocolSelection`
- 场景验收 FRS-0035 · 逐项提交非法名称、重复前缀和仓库地址，核对拒绝原因 · 通过 · 空白名称、保留前缀、空白仓库位置返回 400，目录列表不变。重复前缀返回 409。 `ManagementApiTests.catalogLifecycleAndVersioning`

FRS-0035 通过

## FRS-0036

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0036)。

[catalog-admin · 目录属性与默认值](../../openspec/specs/catalog-admin/spec.md#requirement-目录属性与默认值) · [原始范围](../../docs/management-api-overview.md) · 更新 table-default.* 后仅新表继承，显式属性覆盖默认值。

- 实现与配置 · [ManagementCatalogService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ManagementCatalogService.java)
- 场景验收 FRS-0036 · 目录配置 table-default.* 后创建 Paimon 和 Iceberg 表 · 通过 · 新表采用目录默认值，显式设置优先。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `catalogTableDefaultsApplyToNewPaimonTables` [IcebergRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) `tableDefaultsApplyToNewIcebergTables`
- 场景验收 FRS-0036 · 修改默认值后重读存量表并对照新表 · 通过 · Paimon 旧表不受新默认值影响，显式属性优先。Iceberg 修改默认压缩后，旧表仍为 zstd，新表使用 gzip。 `PaimonRestCatalogApiTests.catalogTableDefaultsApplyToNewPaimonTables`、`IcebergRestCatalogApiTests.tableDefaultsApplyToNewIcebergTables`

FRS-0036 通过

## FRS-0037

**P0 · 已通过**　主体支持独立停用和恢复。保留属性，拒绝停用当前主体，停用期间拒绝密码登录、客户端换票及已有令牌。轮换后已验证新旧密钥换票结果。

依据见[PrincipalService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PrincipalService.java)、[PrincipalEntity](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/PrincipalEntity.java)、[ClientCredentialsService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/ClientCredentialsService.java)。

[catalog-admin · 主体管理与密钥轮换](../../openspec/specs/catalog-admin/spec.md#requirement-主体管理与密钥轮换) · [原始范围](../../docs/management-api-overview.md) · 创建、查询、停用主体及轮换客户端凭据，读取详情不回显秘密。

- 实现与配置 · [PrincipalService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PrincipalService.java)
- 边界 · 停用期间拒绝已有令牌，恢复后未过期的令牌可能再次可用。
- 场景验收 FRS-0037 · 管理员创建主体并签发客户端凭据 · 通过 · 详情隐藏凭据，轮换保留 clientId 并更换密钥。[ManagementApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) `principalLifecycleAndCredentials`
- 场景验收 FRS-0037 · 轮换后验证旧密钥失效，单独核对主体停用能力 · 通过 · 原密钥不可继续使用，查询不显示客户端秘密。 [ConsoleAuthEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java) `rotationRejectsTheOldSecretAndAcceptsItsReplacement`、`suspensionBlocksExistingTokensAndNewLogins`

FRS-0037 通过

## FRS-0038

[catalog-admin · 角色装配与授权查询](../../openspec/specs/catalog-admin/spec.md#requirement-角色装配与授权查询) · [原始范围](../../docs/management-api-overview.md) · 装配主体角色，授予和撤销资源权限，按主体或资源查询结果。

- 实现与配置 · [PrincipalRoleService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PrincipalRoleService.java)
- 场景验收 FRS-0038 · 装配角色并按主体或资源筛选授权 · 通过 · 可列出匹配授权，撤销后查询反映变更。[ManagementApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) `principalRoleLifecycleAndAssignment` [PermissionManagementTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PermissionManagementTests.java) `grantListRevokeRoundTrip`、`listSupportsFiltersAndPagination`、`roleGrantResolvesThroughPrincipalRole`

FRS-0038 通过

## FRS-0039

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0039)。

[paimon · 配置发现与数据库管理](../../openspec/specs/paimon/spec.md#requirement-配置发现与数据库管理) · [原始范围](../../docs/catalog-api-endpoints.md) · 按 warehouse 发现前缀，验证库的分页、修改及级联删除边界。

- 实现与配置 · [DatabaseService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/DatabaseService.java)
- 场景验收 FRS-0039 · 客户端发现目录后修改库属性并删除库 · 通过 · 返回前缀，区分更新、删除和缺失的键，级联清理库内对象。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `configExposesPrefixForClientBootstrap`、`databaseAlterReportsRemovedUpdatedAndMissingKeys`、`databaseDropCascadesToContainedObjects`
- 场景验收 FRS-0039 · 跨页列库并核对边界及目录隔离 · 通过 · 两个目录含同名库。按每页 2 条读取三个库，末页令牌为空，其他目录独有库未混入。 `PaimonRestCatalogApiTests.databasePagesStayInsideCatalog`

FRS-0039 通过

## FRS-0040

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0040)。

[paimon · 表类型与位置](../../openspec/specs/paimon/spec.md#requirement-表类型与位置) · [原始范围](../../docs/catalog-api-endpoints.md) · 区分原生表、格式表、对象表和 Paimon 下的 Lance 表，校验托管与外部路径。

- 实现与配置 · [TableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)
- 场景验收 FRS-0040 · 在 Paimon 目录创建非原生表并指定路径 · 通过 · 保留表类型与客户端指定的位置。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `createTableWithNonPaimonFormats`、`nonPaimonTableHonoursClientPathAsItsLocation`
- 场景验收 FRS-0040 · 逐类对照托管路径、外部路径和越界拒绝结果 · 通过 · 原生表按模板分配位置，注册外部表检查允许路径。Format、Object、Lance 表使用允许的外部位置，越界创建返回 400。 `PaimonRestCatalogApiTests.nonPaimonTableHonoursClientPathAsItsLocation`、`createTableWithNonPaimonFormats`

FRS-0040 通过

## FRS-0041

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0041)。

[paimon · 表结构与快照提交](../../openspec/specs/paimon/spec.md#requirement-表结构与快照提交) · [原始范围](../../docs/catalog-api-endpoints.md) · 验证 schema 演进、快照提交、冲突及重新加载的一致性。

- 实现与配置 · [TableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)
- 场景验收 FRS-0041 · 变更结构、回滚并提交快照 · 通过 · 追加新的 schema 文件并写入快照及最新指针。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `tableLifecycleCoversSchemaChangesSnapshotsAndTags` [TableMetadataMaterializationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TableMetadataMaterializationTests.java) `alteringSchemaAppendsTheNextSchemaFile`、`rollingBackSchemaWritesTheOldContentUnderANewId`、`committingASnapshotWritesTheSnapshotFileAndLatestHint`
- 场景验收 FRS-0041 · 并发提交冲突后重新加载结构和快照 · 通过 · 两个线程以同一基础 UUID 提交快照 2，只有一方成功，重读 UUID 与胜方一致，表结构不变。另验证快照文件和最新指针。 `PaimonRestCatalogApiTests.sameBaseOnlyOneSnapshotWins`、`TableMetadataMaterializationTests`

FRS-0041 通过

## FRS-0042

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0042)。

[paimon · 分区与统计](../../openspec/specs/paimon/spec.md#requirement-分区与统计) · [原始范围](../../docs/catalog-api-endpoints.md) · 按表查询分区，核对变更、过滤和统计结果。

- 实现与配置 · [PartitionService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/PartitionService.java)
- 场景验收 FRS-0042 · 连续提交分区与文件变更 · 通过 · 分区和快照统计按变更累积。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `partitionLifecycleAndStatisticsAccumulate`、`snapshotFileStatisticsAccumulateAcrossCommits`
- 场景验收 FRS-0042 · 带分区过滤条件查询并对照实际命中集合 · 通过 · 按 INT 比较 2 < p ≤ 12 或空值，单页一条依次核对完整命中集及行数。真实客户端请求体经 MockMvc 验证 DATE、INT 多列组合与分区键顺序。非法条件返回 400。 `PaimonRestCatalogApiTests.partitionFilterUsesTypedKeysBeforePagination`、`ManagementApiTests.partitionPredicateRoundTripsThroughRest`

FRS-0042 通过

## FRS-0043

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0043)。

[paimon · 分支与快照标签](../../openspec/specs/paimon/spec.md#requirement-分支与快照标签) · [原始范围](../../docs/catalog-api-endpoints.md) · 验证引用的创建、读取和删除，不与治理标签混用。

- 实现与配置 · [BranchService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/BranchService.java)
- 场景验收 FRS-0043 · 对已有快照创建标签及分支 · 通过 · 按表返回对应的快照引用和分支名。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `tableLifecycleCoversSchemaChangesSnapshotsAndTags`
- 场景验收 FRS-0043 · 删除分支和快照标签，核对治理标签独立保留 · 通过 · 删除分支与快照标签后，两类引用列表为空，同名治理标签仍可按 ID 读取。 `PaimonRestCatalogApiTests.tableLifecycleCoversSchemaChangesSnapshotsAndTags`

FRS-0043 通过

## FRS-0044

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0044)。

[paimon · 消费者进度](../../openspec/specs/paimon/spec.md#requirement-消费者进度) · [原始范围](../../docs/catalog-api-endpoints.md) · 按表保存并读取消费位置，隔离不同消费者。

- 实现与配置 · [ConsumerService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/ConsumerService.java)
- 场景验收 FRS-0044 · 登记、列举并删除消费者 · 通过 · 可列出已登记消费者并在删除后移出列表。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `viewsFunctionsConsumersAndCredentials`
- 场景验收 FRS-0044 · 交替推进两个消费者的位置并验证相互隔离 · 通过 · 交替推进两个消费者，删除其中一条后另一条仍指向快照 9。 `PaimonRestCatalogApiTests.viewsFunctionsConsumersAndCredentials`

FRS-0044 通过

## FRS-0045

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0045)。

[paimon · 视图与函数](../../openspec/specs/paimon/spec.md#requirement-视图与函数) · [原始范围](../../docs/catalog-api-endpoints.md) · 覆盖定义的创建、列举、替换、改名及删除边界。

- 实现与配置 · [ViewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/ViewService.java)、[FunctionService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/FunctionService.java)
- 场景验收 FRS-0045 · 在库内定义视图和函数 · 通过 · 可经相应资源接口查询已登记对象。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `viewsFunctionsConsumersAndCredentials`
- 场景验收 FRS-0045 · 更新视图方言并改名，替换函数定义，删除两类对象后重复请求 · 通过 · 视图改名后旧名 404，新名可更新方言。函数原名更新及删除定义，重建冲突 409，重复删除视图或函数返回 404。函数改名不在当前协议内。 `PaimonRestCatalogApiTests.viewsFunctionsConsumersAndCredentials`

FRS-0045 通过

## FRS-0046

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0046)。

[paimon · 实验性语义视图](../../openspec/specs/paimon/spec.md#requirement-实验性语义视图) · [原始范围](../../docs/catalog-api-endpoints.md) · 按 format 与 content 保存和读取，校验空值与大小，不承诺解析指标。

- 实现与配置 · [SemanticViewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/SemanticViewService.java)
- 场景验收 FRS-0046 · 重复写入语义视图或提交过大内容 · 通过 · 按名称更新 format 和 content，拒绝超限正文，接口只保存定义。[PaimonRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java) `semanticViewsAreUpsertedAndSizeLimited`
- 场景验收 FRS-0046 · 分别提交空格式、空内容和空白字符串 · 通过 · 格式或内容分别为 null、空串、空白时返回 400，原有语义视图内容保持不变。 `PaimonRestCatalogApiTests.semanticViewsAreUpsertedAndSizeLimited`

FRS-0046 通过

## FRS-0047

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0047)。

[materialization · 托管表物化](../../openspec/specs/materialization/spec.md#requirement-托管表物化) · [原始范围](../../docs/spark-paimon-rest-e2e.md) · 引擎建表后校验仓库内 schema、快照及数据文件可读，定位物化失败。

- 实现与配置 · [TableMetadataService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableMetadataService.java)
- 场景验收 FRS-0047 · 创建托管表、登记外表或缺失 FileIO 实现 · 通过 · 托管表写出初始结构与提交的快照，外表文件保持原样，记录物化异常。[TableMetadataMaterializationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TableMetadataMaterializationTests.java) `creatingAnInternalTableWritesSchemaZero`、`registeredExternalTableIsNotTouched`、`committingASnapshotWritesTheSnapshotFileAndLatestHint`、`missingFileIoImplementationIsRecordedInsteadOfFailingTheRequest`
- 场景验收 FRS-0047 · 由真实引擎重开仓库读取数据文件 · 通过 · WarehouseLiveTests 在新 JVM 读取 snapshot/LATEST、快照与 schema 文件，检查分桶数据文件，并通过 REST 重读两行。

FRS-0047 通过

## FRS-0048

[iceberg · 协议发现和命名空间](../../openspec/specs/iceberg/spec.md#requirement-协议发现和命名空间) · [原始范围](../../docs/iceberg-rest-catalog-design.md) · 核对声明的端点、层级命名空间及非空删除限制。

- 实现与配置 · [IcebergNamespaceService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergNamespaceService.java)
- 场景验收 FRS-0048 · 发现协议端点并使用两种分隔符管理多层命名空间 · 通过 · 声明与已实现端点一致，层级可往返，非空命名空间拒绝删除。[IcebergRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) `configDeclaresExactlyTheImplementedEndpoints`、`namespaceLifecycle`、`multiLevelNamespacesRoundTripOnBothSeparators`、`droppingANonEmptyNamespaceIsRefused`

FRS-0048 通过

## FRS-0049

[iceberg · 表注册与卸载](../../openspec/specs/iceberg/spec.md#requirement-表注册与卸载) · [原始范围](../../docs/iceberg-rest-catalog-design.md) · 已有元数据可注册，卸载保留文件，越出允许位置时拒绝。

- 实现与配置 · [IcebergTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)
- 场景验收 FRS-0049 · 注册已有元数据并卸载，另尝试越界位置 · 通过 · 只变更目录条目并保留文件，拒绝越界位置。[IcebergRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) `registerAndUnregisterOnlyTouchTheCatalogEntry`、`locationsOutsideTheAllowedLocationsAreRejected`

FRS-0049 通过

## FRS-0050

[iceberg · 元数据与提交要求](../../openspec/specs/iceberg/spec.md#requirement-元数据与提交要求) · [原始范围](../../docs/iceberg-rest-catalog-design.md) · 读取当前元数据，拒绝过期提交条件，验证更新后快照。

- 实现与配置 · [IcebergTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)
- 场景验收 FRS-0050 · 带提交条件更新表并加载元数据 · 通过 · 执行条件检查，拒绝不满足的更新，快照记录反映提交摘要。[IcebergRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) `tableLifecycleWritesMetadataIntoTheWarehouse`、`commitAppliesUpdatesAndEnforcesRequirements`、`commitSummaryIsProjectedIntoSnapshotRows`

FRS-0050 通过

## FRS-0051

[iceberg · 多表事务](../../openspec/specs/iceberg/spec.md#requirement-多表事务) · [原始范围](../../docs/iceberg-rest-catalog-design.md) · 验证多个更新的前置条件和提交失败时的可见性边界。

- 实现与配置 · [IcebergTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)
- 场景验收 FRS-0051 · 事务同时修改多表且其中一张表条件不满足 · 通过 · 所有表均保留原状态，条件全部满足时一起可见。[IcebergRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) `transactionCommitsAllTablesOrNone`

FRS-0051 通过

## FRS-0052

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0052)。

[iceberg · 视图与函数投影](../../openspec/specs/iceberg/spec.md#requirement-视图与函数投影) · [原始范围](../../docs/iceberg-rest-catalog-design.md) · 按协议测试视图生命周期和只读函数映射，拒绝未支持的操作。

- 实现与配置 · [IcebergViewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergViewService.java)、[IcebergFunctionService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergFunctionService.java)
- 场景验收 FRS-0052 · 管理视图并读取已有函数 · 通过 · 可管理视图定义，按 Iceberg 结构投影函数。[IcebergRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) `viewLifecycle`、`functionsAreProjectOntoTheIcebergShape`
- 场景验收 FRS-0052 · 核对函数只读边界和未支持操作的响应 · 通过 · 视图可管理。函数仅支持列举和加载，对单函数路径 POST、DELETE 均返回 405，重新加载 UUID 不变。 `IcebergRestCatalogApiTests.functionsAreProjectOntoTheIcebergShape`、`viewLifecycle`

FRS-0052 通过

## FRS-0053

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0053)。

[iceberg · 分区与统计展示](../../openspec/specs/iceberg/spec.md#requirement-分区与统计展示) · [原始范围](../../docs/iceberg-rest-catalog-design.md) · 核验分区、快照和元数据统计与实际表一致。

- 实现与配置 · [IcebergPartitions.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPartitions.java)
- 场景验收 FRS-0053 · 按分区汇总当前快照中的数据文件 · 通过 · 按分区返回文件数、字节数和记录数，处理空文件集合。[IcebergPartitionsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPartitionsTests.java) `identityPartitionAggregatesFilesBytesAndRecords`、`dayTransformShowsADateInsteadOfADayCount`、`noFilesMeansNoPartitions`、`multiFieldPartitionKeepsFieldOrderInTheKey`
- 场景验收 FRS-0053 · 切换真实快照并对照控制台与元数据统计 · 通过 · WarehouseLiveTests 逐文件核对 Iceberg 原生清单。控制台 API 客户端切换快照 1、2、1，记录数、文件数和字节数均与选中快照相符。

FRS-0053 通过

## FRS-0054

[lance · 命名空间与标识符](../../openspec/specs/lance/spec.md#requirement-命名空间与标识符) · [原始范围](../../docs/lance-rest-catalog-design.md) · 验证多段标识编码、目录隔离、命名空间增删查和错误模型。

- 实现与配置 · [LanceNamespaceService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceNamespaceService.java)
- 场景验收 FRS-0054 · 通过数组或拼接标识访问命名空间 · 通过 · 按层级解析标识，限制跨目录改名，错误使用 Lance 响应结构。[LanceIdParsingTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceIdParsingTests.java) `honoursACustomDelimiter`、`namespaceTakesOneOrTwoLevelsOnly`、`tableRequiresExactlyThreeLevels`、`rejectsEncodedSlashInsideOneLevel` [LanceRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java) `lanceCatalogIsCreatedAndNamespaceRoundTrips`、`bodyIdAcceptsBothArrayAndJoinedString`、`namespaceErrorsUseTheLanceErrorModel`、`renameStaysInsideTheCatalog`

FRS-0054 通过

## FRS-0055

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0055)。

[lance · 表声明与客户端建表](../../openspec/specs/lance/spec.md#requirement-表声明与客户端建表) · [原始范围](../../docs/lance-rest-catalog-design.md) · 声明返回合法位置，客户端落盘后详细描述能读到实际元数据。

- 实现与配置 · [LanceTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- 场景验收 FRS-0055 · 分别在声明后和写出清单后请求详细描述 · 通过 · 声明返回位置，未落盘时拒绝详细描述，落盘后读取最新清单。[LanceRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java) `declareDescribeAndDropRegistration` [LanceVersionApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java) `detailedMetadataIsRefusedWhileTheTableIsOnlyDeclared`、`detailedMetadataComesFromTheLatestManifest`
- 场景验收 FRS-0055 · 用原生客户端完成建表和数据重读 · 通过 · LanceCatalogLiveTests 使用真实 Lance Spark 客户端建表和落盘，核对详细描述与原生 Dataset 版本、行数及 Spark 读回值。

FRS-0055 通过

## FRS-0056

[lance · 版本与清单](../../openspec/specs/lance/spec.md#requirement-版本与清单) · [原始范围](../../docs/lance-rest-catalog-design.md) · 按指定版本读取、列举版本，损坏清单不能伪装为空表。

- 实现与配置 · [LanceVersionService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceVersionService.java)
- 场景验收 FRS-0056 · 列举并定位指定版本或读取不可解析的清单 · 通过 · 可按顺序列举版本，缺失或损坏时明确报错，删除记录保留文件。[LanceVersionApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java) `listsNativeVersionsInBothDirections`、`describesOneVersionAndReportsMissingOnes`、`createVersionRecordsTheManifestAndRefusesDuplicates`、`deletingVersionRecordsLeavesTheFilesAlone` [LanceManifestReaderTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceManifestReaderTests.java) `malformedBytesAreReportedAsUnreadable`

FRS-0056 通过

## FRS-0057

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0057)。

[lance · 表标签与版本引用](../../openspec/specs/lance/spec.md#requirement-表标签与版本引用) · [原始范围](../../docs/lance-rest-catalog-design.md) · 核对创建、查询、更新和删除标签时的版本定位。

- 实现与配置 · [LanceTagService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTagService.java)
- 边界 · REST 写操作明确不支持，客户端维护与服务端写入分开跟踪。
- 场景验收 FRS-0057 · 分页查询客户端写入的标签并请求标签写操作 · 通过 · 可读取引用版本，服务端拒绝写标签。[LanceTagApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceTagApiTests.java) `listsTheTagsTheClientWroteIntoTheDataset`、`reportsTheVersionATagPointsTo`、`pagesThroughTags`、`tagWritesStayUnsupported`
- 场景验收 FRS-0057 · 通过客户端创建、更新和删除标签后重查版本，服务端写接口当前不支持 · 通过 · 两版 Spark 建表并插入数据，原生 Dataset.tags 创建指向版本 1 的标签，再移动至当前版本。REST 列表与单查一致，删除后列表无标签且单查 404。REST 三个写操作均返回 406、code 0。 `LanceCatalogLiveTests.nativeTagsAreResolvedAfterMoveAndDelete`、`LanceTagApiTests.tagWritesStayUnsupported`

FRS-0057 通过

## FRS-0058

[lance · 协议能力声明](../../openspec/specs/lance/spec.md#requirement-协议能力声明) · [原始范围](../../docs/lance-rest-catalog-design.md) · 验证保留接口返回约定的未实现响应，不把数据读写转交 REST 服务。

- 实现与配置 · [LanceUnsupportedController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceUnsupportedController.java)
- 场景验收 FRS-0058 · 请求预留的数据操作或批量版本创建 · 通过 · 返回 HTTP 406，数据读写由客户端执行。[LanceRestCatalogApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java) `unimplementedOperationsAnswerWith406` [LanceVersionApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java) `batchCreateTableVersionsStaysUnsupported`

FRS-0058 通过

## FRS-0062

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0062)。依据见[ConsoleAuthController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleAuthController.java)、[WebConfig](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/WebConfig.java)、[ConsoleApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java)。

[identity · 登录与认证开关](../../openspec/specs/identity/spec.md#requirement-登录与认证开关) · [原始范围](../../docs/authorization.md) · 区分认证关闭、静态令牌、客户端凭据及非法身份，验证公开路径。

- 实现与配置 · [TokenAuthenticationService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TokenAuthenticationService.java)
- 场景验收 FRS-0062 · 匿名访问登录入口或用静态令牌、客户端凭据及未知令牌登录 · 通过 · 允许发现登录方式，受保护接口校验身份并拒绝未知令牌。[ConsoleAuthEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java) `loginBootstrapEndpointsAreReachableWithoutAToken`、`protectedEndpointsRejectAnonymousRequests`、`clientCredentialsReturnAnAccessToken`、`staticTokensStillAuthenticateAndMapToTheirPrincipal`、`unknownTokensAreRejected` [ConsoleApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java) `authAsksForALoginEvenWhenTheDataPlaneIsOpen`
- 场景验收 FRS-0062 · 关闭服务认证后逐项核对控制台会话与公开路径 · 通过 · 登录入口与受保护资源按各自开关处理。

FRS-0062 通过

## FRS-0063

[identity · 令牌签名与会话限制](../../openspec/specs/identity/spec.md#requirement-令牌签名与会话限制) · [原始范围](../../docs/authorization.md) · 校验签发者、密钥轮换、会话期限和过期拒绝。

- 实现与配置 · [AccessTokenService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AccessTokenService.java)
- 场景验收 FRS-0063 · 签名密钥轮换或会话链超过配置上限 · 通过 · 接受仍在验证列表的旧密钥，拒绝未知密钥、错误签发者和过期令牌，超龄链禁止续期。[AccessTokenServiceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AccessTokenServiceTests.java) `tokenExpiresExactlyAtTheTtlBoundary`、`tokenWithAnotherIssuerIsRejected`、`tokenSignedWithTheOldKeyStillVerifiesWhileItIsListedAsVerifyOnly`、`tokenWithUnknownKidIsRejectedWithoutFallingBackToOtherKeys` [TokenSessionLimitTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TokenSessionLimitTests.java) `aChainWithinTheLimitIsExtendedAndKeepsItsOrigin`、`anOverAgeChainCannotBeExtendedButItsTokenStillWorks`

FRS-0063 通过

## FRS-0064

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0064)。依据见[AuthorizationService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AuthorizationService.java)、[AuthorizationTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java)。

[identity · 资源继承与管理边界](../../openspec/specs/identity/spec.md#requirement-资源继承与管理边界) · [原始范围](../../docs/authorization.md) · 核对目录、库、表、列范围及管理员例外，跨目录无隐式授权。

- 实现与配置 · [AuthorizationService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AuthorizationService.java)
- 场景验收 FRS-0064 · 分别以管理员和具有目录、库、表或列授权的主体请求资源 · 通过 · 管理员豁免，目录权不下传，库级 ALL 覆盖下级，表和列授权限定目标。[AuthorizationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java) `catalogScopeDoesNotCoverDescendants`、`databaseAllCoversDescendantsAndDatabaseCoversCollections`、`tableScopeCoversOnlyTheNamedTable`、`columnGrantDoesNotAuthorizeTheWholeTable`、`serviceAdminBypassesAccessChecks`
- 场景验收 FRS-0064 · 对同名跨目录资源执行相同请求 · 通过 · 权限不自动扩展到另一目录。

FRS-0064 通过

## FRS-0065

[console-auth · 密码与客户端登录](../../openspec/specs/console-auth/spec.md#requirement-密码与客户端登录) · [原始范围](../../docs/console-auth.md) · 服务端控制可用方式，验证失败限流及登录成功状态。

- 实现与配置 · [ConsoleAuthController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleAuthController.java)
- 场景验收 FRS-0065 · 分别用密码及客户端凭据登录并连续失败 · 通过 · 仅列出启用的方式，成功签发可用令牌，连续失败触发限流。[ConsoleAuthEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java) `passwordLoginIssuesATokenThatWorksOnProtectedEndpoints`、`tooManyPasswordFailuresAreRateLimited`、`clientCredentialsReturnAnAccessToken`、`theIssuedTokenGrantsAccessToProtectedEndpoints`、`tooManyFailuresAreRateLimited` [ConsoleAuthMethodVisibilityTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthMethodVisibilityTests.java) `methodsOnlyListWhatIsActuallyAvailable`

FRS-0065 通过

## FRS-0066

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0066)。依据见[oidc.js](../../lakehouse-rest-console/src/api/oidc.js)、[AuthCallbackView.vue](../../lakehouse-rest-console/src/views/AuthCallbackView.vue)、[OidcService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcService.java)。

[console-auth · OIDC 授权码登录](../../openspec/specs/console-auth/spec.md#requirement-oidc-授权码登录) · [原始范围](../../docs/console-auth.md) · 校验 PKCE、回调状态、签发者和登录失败分类。

- 实现与配置 · [OidcLoginService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcLoginService.java)、[OidcService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcService.java)
- 场景验收 FRS-0066 · 发现 OIDC 元数据或收到其他签发者的令牌 · 通过 · 核对配置的签发者，拒绝不一致的发现文档和身份令牌。[OidcServiceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OidcServiceTests.java) `metadataIsDiscoveredFromTheIssuer`、`validTokenYieldsThePrincipalFromTheDefaultClaim`、`tokenFromAnotherIssuerIsRejected`、`discoveryDocumentWithMismatchedIssuerIsRejected`
- 场景验收 FRS-0066 · 走完授权码回调，分别验证 PKCE、state 和错误分类 · 通过 · 拒绝无效回调，按失败阶段返回诊断。

FRS-0066 通过

## FRS-0067

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0067)。依据见[index.js](../../lakehouse-rest-console/src/router/index.js)、[auth.js](../../lakehouse-rest-console/src/store/auth.js)、[oidc.js](../../lakehouse-rest-console/src/api/oidc.js)。

[console-auth · 登出和路由守卫](../../openspec/specs/console-auth/spec.md#requirement-登出和路由守卫) · [原始范围](../../docs/console-auth.md) · 失效会话返回登录页，清理本地状态并按配置退出身份提供方。

- 实现与配置 · [ConsoleAuthController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleAuthController.java)
- 场景验收 FRS-0067 · 身份提供方提供或省略退出端点 · 通过 · 按配置生成登出信息，缺少端点时允许本地退出。[ConsoleAuthOidcConfigTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthOidcConfigTests.java) `logoutEndpointAndRedirectAreAdvertised`、`blankPostLogoutRedirectUriBecomesNull`、`missingEndSessionEndpointBecomesNull` [oidc-logout.test.mjs](../../lakehouse-rest-console/tools/oidc-tests/oidc-logout.test.mjs)（Node 单测）
- 场景验收 FRS-0067 · 浏览器会话失效后检查本地清理、路由和退出跳转 · 通过 · 失效会话清除并返回登录入口，按配置执行外部退出。

FRS-0067 通过

## FRS-0068

**P0 · 已通过**　在 Keycloak 上验证部署开关、重启与在线设置。两种数据库均通过控制台保存和刷新复验。issuer、密钥和映射由部署管理。

依据见[IdentityProviderController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/IdentityProviderController.java)、[IdentityProviderService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/IdentityProviderService.java)。

[sso · 身份提供方管理](../../openspec/specs/sso/spec.md#requirement-身份提供方管理) · [原始范围](../../docs/sso-catalog-identity-design.md) · 校验发现配置、保存及停用，敏感字段只写。

- 实现与配置 · [IdentityProviderService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/IdentityProviderService.java)
- 边界 · 在线管理只开放启停、scope 与并发版本，不允许在线修改信任来源。
- 场景验收 FRS-0068 · 管理员读取身份提供方配置并发起诊断 · 通过 · 按步骤报告配置问题，读取接口隐藏敏感值。[IdentityProviderServiceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IdentityProviderServiceTests.java) `unreachableIssuerFailsDiscoveryWithoutHidingConfigProblems`、`readNeverExposesAnythingButConfiguration` [IdentityProviderApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IdentityProviderApiTests.java) `readsEffectiveConfigurationWhenOidcIsOff`、`probeClassifiesEachStepEvenWhenDisabled`
- 场景验收 FRS-0068 · 修改外部配置并重启，验证启用与停用后的有效配置 · 通过 · 发现结果与实际启用的配置一致，敏感值不可读回。 [实测记录](p0-live-121965a.md#frs-0068)

FRS-0068 通过

## FRS-0069

[sso · 首次登录与身份绑定](../../openspec/specs/sso/spec.md#requirement-首次登录与身份绑定) · [原始范围](../../docs/sso-catalog-identity-design.md) · 按外部身份稳定映射主体，重复登录不产生重复主体。

- 实现与配置 · [OidcLoginService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/OidcLoginService.java)
- 场景验收 FRS-0069 · 相同外部身份首次、重复或并发登录 · 通过 · 只绑定一个主体，默认拒绝接管同名本地主体及不同外部身份。[SsoIdentityProvisioningTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SsoIdentityProvisioningTests.java) `firstLoginProvisionsPrincipalWithoutCredentials`、`secondLoginIsIdempotent`、`concurrentFirstLoginCreatesASingleRow`、`refusesToAdoptLocalPrincipal`、`refusesOidcPrincipalWithDifferentExternalId`

FRS-0069 通过

## FRS-0070

[sso · 组到角色同步](../../openspec/specs/sso/spec.md#requirement-组到角色同步) · [原始范围](../../docs/sso-catalog-identity-design.md) · 验证入组、退组、缺失声明和保留人工角色。

- 实现与配置 · [GroupRoleSyncService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/GroupRoleSyncService.java)
- 场景验收 FRS-0070 · 登录时组成员变动或组声明缺失 · 通过 · 按映射授予和撤回同步角色，普通模式缺失时保留，严格模式清理同步角色并保留人工角色。[SsoIdentityProvisioningTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SsoIdentityProvisioningTests.java) `firstLoginProvisionsPrincipalWithoutCredentials`、`missingGroupsClaimKeepsRoles`、`strictModeClearsIdpRolesButKeepsManual`、`removedGroupRevokesIdpRole`、`oneGroupMapsToTwoRoles`

FRS-0070 通过

## FRS-0071

[storage · 允许位置与存储策略](../../openspec/specs/storage/spec.md#requirement-允许位置与存储策略) · [原始范围](../../docs/catalog-storage-auth-design.md) · 校验 URI 边界、存储配置关联和访问范围，区分同名前缀。

- 实现与配置 · [Paths.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/support/Paths.java)
- 场景验收 FRS-0071 · 为目录选用存储类型并请求与允许位置同名前缀的路径 · 通过 · 校验 FileIO 兼容性，按完整路径段匹配，拒绝相邻同名前缀。[AllowedLocationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AllowedLocationTests.java) `acceptsThePrefixItselfAndAnythingUnderIt`、`rejectsASiblingThatOnlySharesACharacterPrefix`、`lowercasesSchemeAndAuthorityButNotThePath`、`matchesAnyEntryOfTheList` [StoragePolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StoragePolicyApiTests.java) `storageTypesOutsideFileIoAreRejected`、`fileIoTypeAcceptsItsOwnStorageTypeAndLocal`

FRS-0071 通过

## FRS-0072

**P0 · 通过**　[实现与验收记录](p0-warehouse-credential-acceptance.md#frs-0072)。依据见[ConsoleCredentialSourceService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleCredentialSourceService.java)、[CatalogCredentialSource](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogCredentialSource.java)、[StorageCredentialApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialApiTests.java)。

[storage · 凭据来源识别](../../openspec/specs/storage/spec.md#requirement-凭据来源识别) · [原始范围](../../docs/catalog-storage-auth-design.md) · 区分目录、存储配置、环境和缺失配置，展示来源且不泄露凭据。

- 实现与配置 · [CatalogCredentialSource.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogCredentialSource.java)
- 场景验收 FRS-0072 · 配置目录密钥、角色或缺少存储配置 · 通过 · 区分转发、签发、环境回退与无效配置，诊断不回传原始密钥。[CatalogCredentialSourceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogCredentialSourceTests.java) `catalogCredentialsAreRelayedWhenThereIsNoRole`、`roleArnWithSigningKeysIsVended`、`nothingConfiguredIsTheLegacyEnvironmentBucket`、`missingStorageConfigIsInvalid` [StorageCredentialResolutionTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialResolutionTests.java) `s3FallsBackToEnvironmentCredentialChainWhenNothingConfigured`、`maskingReplacesTheKeyIdAndDropsTheSecret` [ConsoleApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java) `credentialSourcesCoverEveryVisibleCatalog`、`storageProbeNeverReturnsTheCloudErrorText`
- 场景验收 FRS-0072 · 关联存储配置后核对来源优先级及控制台展示 · 通过 · 按目录 storageConfigInfo 与部署配置识别来源，storageName 只作标签。表单、列表和详情不得回显原始凭据。部署关闭下发显示 DISABLED，目录静态凭据停用优先显示 SUSPENDED，存量 S3 角色按实际签名策略判断。

FRS-0072 通过

## FRS-0073

**P0 · 通过**　目录级可逆停用。见[操作说明](../../README.md#静态凭据停用与恢复)和 [StaticCredentialStateTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StaticCredentialStateTests.java)。依据见[StaticCredentialApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StaticCredentialApiTests.java)、[StaticCredentialDisabledApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StaticCredentialDisabledApiTests.java)、[CredentialCipher](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/CredentialCipher.java)。

[storage · 静态凭据管理](../../openspec/specs/storage/spec.md#requirement-静态凭据管理) · [原始范围](../../docs/catalog-storage-auth-design.md) · 验证加密保存、脱敏查询、更新保留和禁用。

- 实现与配置 · [CredentialCipher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/CredentialCipher.java)
- 场景验收 FRS-0073 · 读取未加密、不可解密或已脱敏的配置 · 通过 · 拒绝直接使用异常配置，展示时遮盖标识并移除秘密。[StorageCredentialResolutionTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialResolutionTests.java) `credentialsFailLoudlyWhenTheyCannotBeDecrypted`、`credentialsRejectUnsealedSecrets`、`maskingReplacesTheKeyIdAndDropsTheSecret`、`vendingAMaskedConfigFailsLoudly`
- 场景验收 FRS-0073 · 经管理 API 创建、更新并禁用静态凭据，检查持久化密文与保留行为 · 通过 · 有效秘密加密保存，省略或回传掩码保留，空值清除。仅已认证服务管理员可按当前目录版本停用和恢复。停用保留密文，阻止静态转发、角色签发和服务端使用，禁止回退到环境身份。切换后隔离旧缓存和在途票据，恢复重新取票。审计记录主体、目录、请求 ID、前后状态和版本，不含凭据。

- `pauseAndRestoreWithoutReplacingSecrets` 先在本地建表，再接入合成 S3 配置。验证管理接口鉴权、缺版本、旧版本、重复操作、原密文保留、更新与清除、缓存清空、审计字段和脱敏。Paimon 走 HTTP 取票，Iceberg 和 Lance 走协议服务，另验目录及表级 FileIO 和使用存量密钥的预检。
- `independentCacheRejectsOldAndInflightTickets` 用独立缓存和可控签发器模拟第二实例。暂停写票加载，完成停用及恢复后再放行。旧读票和迟到写票均不可交付，新请求重新加载。
- 两个独立测试库用 Flyway 升至 V13，插入旧目录，再升级 V14。MySQL 8.0.46 用时 67 ms，PostgreSQL 16.16 用时 25 ms（Flyway 单条迁移计时）。均确认旧行默认启用、配置及版本不变、状态可写，validate 通过且重跑执行 0 条。仅为小样本升级，不代表生产大表耗时。
- Chrome 以普通用户和管理员分别访问目录详情。普通用户无切换按钮，管理员确认停用后版本从 0 变为 1。关闭服务后用同一 H2 文件库重启，目录仍为停用，确认恢复后版本为 2。检查页面无合成密钥明文。
- 本地测试未调用真实云签发服务。短票实际到期与云端权限回收仍由 FRS-0075、FRS-0078 跟踪。

两份全量 SQL 快照也已在独立空库执行。两库均验证新目录默认启用、OIDC 初始记录存在、扫描回执具备级联删除外键。已验证的版本为 MySQL 8.0.46 和 PostgreSQL 16.16。

JDK 17 定向回归共 29 类、313 项通过，无跳过。控制台 `npm test` 161 项、生产构建和 `verify-console.py` 266 项通过。用下列命令复验核心生命周期，测试使用合成凭据，无需外部存储。

```bash
bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false -Dtest=StaticCredentialStateTests,StaticCredentialDisabledApiTests,StorageCredentialCacheTests,ServerSideCredentialTests,WriteTicketTests,FlywayBaselineTests
```

FRS-0073 通过

## FRS-0074

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0074)。依据见[ConsoleStorageProbeService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleStorageProbeService.java)、[StorageConfigFields.vue](../../lakehouse-rest-console/src/components/StorageConfigFields.vue)。

[storage · 存储认证表单与读写预检](../../openspec/specs/storage/spec.md#requirement-存储认证表单与读写预检) · [原始范围](../../docs/catalog-storage-auth-design.md) · 按存储类型检验可用方式，读成功写失败时独立显示原因。

- 实现与配置 · [ConsoleStorageProbeService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleStorageProbeService.java)
- 场景验收 FRS-0074 · 选择存储类型并请求连接预检 · 通过 · 按类型限制选项，拒绝本地路径预检且结果不含原始凭据。[ConsoleApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java) `storageProbeRefusesLocalPaths`、`storageProbeAsksForTheCatalogNameWhenTheDraftCarriesTheMask`、`storageProbeNeverReturnsTheCloudErrorText` [storage-type.test.mjs](../../lakehouse-rest-console/tools/storage-tests/storage-type.test.mjs)（Node 单测）
- 场景验收 FRS-0074 · 在可读不可写的位置核对写入失败的独立提示 · 通过 · 分别展示读取和写入结果。

FRS-0074 通过

## FRS-0075

**P0 · 缺验收证据**　提供方分别构造策略、范围和期限。已有构造断言不能证明云端生效。

逐后端补实际读写范围与有效期记录，区分 Azure 目录和容器范围。依据见[S3SessionPolicy](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/S3SessionPolicy.java)、[OssStsCredentialProvider](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/OssStsCredentialProvider.java)、[AzureSasCredentialProvider](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/AzureSasCredentialProvider.java)、[GcsDownscopedCredentialProvider](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/GcsDownscopedCredentialProvider.java)。

[vending · 存储提供方与降权](../../openspec/specs/vending/spec.md#requirement-存储提供方与降权) · [原始范围](../../docs/credential-vending-design.md) · 逐项核对 S3、OSS、Azure、GCS 等提供方的读写动作、路径及有效期，不外推到所有存储。

- 实现与配置 · [DefaultStorageCredentialManager.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)
- 场景验收 FRS-0075 · 为不同后端构造只读或读写请求 · 通过 · 按提供方生成范围和读写动作，限制票据时长，Azure Blob 的容器范围单独处理。[AzureSasVendingTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AzureSasVendingTests.java) `scopesTheSasToTheTableDirectory`、`addsWritePermissionsOnlyWhenAsked`、`fallsBackToContainerScopeOnBlobEndpoints`、`capsTheTtlAtThePlatformMaximum` [GcsDownscopeVendingTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/GcsDownscopeVendingTests.java) `writesTheResourceAtObjectLevel`、`addsTheCreatorRoleOnlyWhenAsked`、`clampsTheLifetimeToOneHour` [OssStsVendingTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OssStsVendingTests.java) `scopesThePolicyWithAliyunResourceArns`、`addsWriteActionsOnlyWhenAsked`、`clampsTheLifetimeIntoTheAliyunRange` [ServerSideCredentialTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ServerSideCredentialTests.java) `catalogScopeKeepsOneListBucketResourcePerBucket`、`catalogWriteTicketCarriesWriteObjects`
- 场景验收 FRS-0075 · 逐后端对照真实生效路径、动作及到期时间 · 待验收 · 实际权限与该后端声明的范围和期限一致。

暂无真实云环境。[待验收条件](p0-evidence-ce46f31.md#frs-0075)

## FRS-0076

[vending · 服务内部取票](../../openspec/specs/vending/spec.md#requirement-服务内部取票) · [原始范围](../../docs/credential-vending-design.md) · 按目录允许位置限定内部票据，不能与用户表级缓存混用。

- 实现与配置 · [DefaultStorageCredentialManager.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)
- 场景验收 FRS-0076 · 服务内部按目录请求访问票据 · 通过 · 按允许位置确定范围，无可用范围时不签发目录票据，目录与表缓存隔离。[ServerSideCredentialTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ServerSideCredentialTests.java) `catalogScopeCoversEveryAllowedLocation`、`catalogScopeRefusesToSignWhenNoLocationIsRecognisable`、`emptyAllowedLocationsYieldNoTicket`、`catalogAndTableTicketsNeverShareACacheKey`、`catalogTicketIsCachedButStaticRelayIsNot`

FRS-0076 通过

## FRS-0077

**P0 · 通过**　[双版本 Spark 结果与复验命令](p0-credential-refresh.md)。Paimon、Iceberg 验证同一表对象临期刷新和跨期读取，Lance 验证显式重取。Lance 长作业自动续期与真实云端验收不在本条结论内。

[vending · 引擎取票与刷新](../../openspec/specs/vending/spec.md#requirement-引擎取票与刷新) · [原始范围](../../docs/credential-vending-design.md) · 区分 Paimon 请求、Iceberg 委派及刷新、Lance 描述及显式申请。

- 实现与配置 · [CredentialService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/CredentialService.java)、[IcebergCredentialService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)、[LanceTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- 场景验收 FRS-0077 · 三种协议请求下发存储选项 · 通过 · Paimon 按权限取票，Iceberg 依赖委派请求，Lance 按显式下发标志返回。[WriteTicketTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/WriteTicketTests.java) `paimonTokenSignsAWriteTicketForACallerWhoMayUpdate`、`paimonTokenSignsAReadTicketForACallerWhoMayOnlySelect`、`icebergCredentialsFollowTheSameRule`、`icebergDelegationWithoutTheHeaderTouchesNothing`、`lanceStorageOptionsFollowTheSameRule`、`lanceWithoutTheVendFlagDoesNotCheckWriteAccess` [LanceCredentialAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java) `withoutTheVendFlagNothingIsVendedOrChecked`
- 场景验收 FRS-0077 · 分别通过引擎验证临期刷新与独立取票接口 · 通过 · [StorageRefreshTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/StorageRefreshTests.scala) 的 `paimon`、`iceberg`、`lance` 在 Spark 3.5 和 4.1 各执行一次。[本地服务联调](../../scripts/test-storage-refresh.py) 逐协议验证撤权、签发失败与恢复。`VendingCredentialProviderTests` 验证长期票不宣告刷新和异常 STS 会话拒绝。

FRS-0077 通过

## FRS-0078

**P0 · 缺验收证据**　已有策略保护逻辑和接口断言。没有本轮真实 S3 专用桶及角色证据。

保留两格式新票拒绝、直接访问结果、旧票签发及自然到期时间。不得将拒发新票等同于吊销旧票。依据见[MultiFormatPolicyLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)、[IcebergCredentialService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)、[LanceTableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)。

[vending · 受保护表真实对象存储验收](../../openspec/specs/vending/spec.md#requirement-受保护表真实对象存储验收) · [原始范围](../../docs/credential-vending-design.md) · 专用 S3 测试桶核对新票拒绝、直连及旧票自然到期，模拟测试不能替代实测。

- 实现与配置 · [IcebergCredentialService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)、[LanceTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- 边界 · 服务端拒发测试未触达真实 S3，不能证明旧票立即失效。
- 场景验收 FRS-0078 · Iceberg 目录存在受保护表或 Lance 受保护表请求凭据 · 通过 · Iceberg 不向同目录其他表转发静态密钥，Lance 拒绝附带取票的受限操作。[IcebergDelegationAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergDelegationAccessTests.java) `protectedCatalogDoesNotRelayStaticCredentialsForAnotherTable` [MultiFormatGovernanceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java) `lanceLatestSchemaAndProtectedRename`
- 场景验收 FRS-0078 · 使用专用 S3 测试桶及角色，在策略启用前后分别核对新票、直接访问和旧票到期 · 待验收 · 策略生效后拒发新票，已发票据按存储侧有效期处理。

暂无专用测试桶与角色。[待验收条件](p0-evidence-ce46f31.md#frs-0078)

## FRS-0079

[engine-auth · 令牌交换](../../openspec/specs/engine-auth/spec.md#requirement-令牌交换) · [原始范围](../../docs/engine-token-refresh-design.md) · 按 RFC 8693 请求换票，拒绝非法来源、范围和过期会话。

- 实现与配置 · [TokenExchangeService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TokenExchangeService.java)
- 场景验收 FRS-0079 · 使用 RFC 8693 请求交换主体令牌 · 通过 · 保持主体，拒绝过期、未知来源、非法范围、actor token 和超龄会话续期。[TokenExchangeTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TokenExchangeTests.java) `anIssuedTokenCanBeExchangedForANewOne`、`theNewTokenKeepsTheSameSubjectAndDoesNotExtendTheTtl`、`expiredSubjectTokenIsInvalidGrant`、`unknownSubjectTokenIsInvalidGrant`、`unsupportedScopeIsRejected`、`actorTokenIsRejected` [TokenSessionLimitTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TokenSessionLimitTests.java) `anOverAgeChainCannotBeExtendedButItsTokenStillWorks`

FRS-0079 通过

## FRS-0080

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0080)。依据见[RefreshingToken](../../lakehouse-rest-engine-auth/src/main/java/io/github/melin/lakehouse/rest/engine/auth/RefreshingToken.java)、[PaimonOAuth2AuthProvider](../../lakehouse-rest-engine-auth/src/main/java/io/github/melin/lakehouse/rest/engine/auth/PaimonOAuth2AuthProvider.java)、[engineSnippet.js](../../lakehouse-rest-console/src/utils/engineSnippet.js)。

[engine-auth · 长作业续期](../../openspec/specs/engine-auth/spec.md#requirement-长作业续期) · [原始范围](../../docs/engine-token-refresh-design.md) · 覆盖 Paimon 认证提供方、Iceberg 和管理调用的提前续期、并发与失败处理。

- 实现与配置 · [RefreshingToken.java](../../lakehouse-rest-engine-auth/src/main/java/io/github/melin/lakehouse/rest/engine/auth/RefreshingToken.java)
- 场景验收 FRS-0080 · 令牌进入续期窗口或管理请求返回 401 · 通过 · 并发共享刷新，失败保留旧令牌并退避，管理请求最多重放一次。[RefreshingAuthProviderTests.java](../../lakehouse-rest-engine-auth/src/test/java/io/github/melin/lakehouse/rest/engine/auth/RefreshingAuthProviderTests.java) `doesNotRefreshBeforeTheRefreshWindow`、`refreshesOnceInsideTheRefreshWindow`、`concurrentCallsShareASingleRefresh`、`failedRefreshKeepsTheOldTokenAndDoesNotThrow`、`backoffStopsRetryingImmediately` [TokenSourceTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/client/TokenSourceTests.scala) `replaysOnceWithTheRefreshedTokenAfterA401`、`aSecond401IsReturnedAsIsWithoutAFurtherReplay`
- 场景验收 FRS-0080 · 用 Paimon 和 Iceberg 长作业分别跨越到期时间 · 通过 · 请求使用续期后的令牌，失败时遵循配置的回退策略。

FRS-0080 通过

## FRS-0081

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0081)。依据见[ManagementCommands](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementCommands.scala)、[ManagementSqlLiveServerTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlLiveServerTests.scala)。

[spark-sql · 主体与角色 DDL](../../openspec/specs/spark-sql/spec.md#requirement-主体与角色-ddl) · [原始范围](../../docs/spark-sql-reference.md) · 校验标识符、创建、修改、删除和凭据展示。

- 实现与配置 · [ManagementSparkExtensions.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)
- 场景验收 FRS-0081 · 解析带引用标识符的主体及角色 DDL 并执行创建与重置 · 通过 · 识别创建、修改和删除语义，创建及重置返回新凭据。[ManagementSqlParsingTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlParsingTests.scala) `createPrincipalParsesNamePropertiesAndIfNotExists`、`quotedIdentifiersAndKeywordCaseAreAccepted`、`dropPrincipalParsesIfExists`、`alterPrincipalParsesSetAndUnsetSeparately`、`resetAndRotateDifferOnlyInTheRotateFlag`、`principalRoleDdlParses` [ManagementSqlExecutionTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlExecutionTests.scala) `createPrincipalReturnsTheOneTimeCredentials`、`resetPrincipalReturnsFreshCredentials`
- 场景验收 FRS-0081 · 真实服务验证角色变更、删除及后续查询隐藏密钥 · 通过 · 查询反映角色变化且不重复披露秘密。

FRS-0081 通过

## FRS-0082

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0082)。依据见[ManagementCommands](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementCommands.scala)、[ManagementSqlLiveServerTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlLiveServerTests.scala)、[PermissionManagementTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PermissionManagementTests.java)。

[spark-sql · 角色和资源 DCL](../../openspec/specs/spark-sql/spec.md#requirement-角色和资源-dcl) · [原始范围](../../docs/spark-sql-reference.md) · 通过 SQL 装配角色，核对 GRANT、REVOKE 和 SHOW 与管理接口一致。

- 实现与配置 · [ManagementSparkExtensions.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)
- 场景验收 FRS-0082 · 解析角色授予、撤销和资源授权并查询权限 · 通过 · 解析目标作用域及撤销标记，按动作发出授权请求并返回权限行。[ManagementSqlParsingTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlParsingTests.scala) `grantAndRevokePrincipalRoleDifferOnlyInTheRevokeFlag`、`objectScopesSplitTheDatabaseFromTheObjectName`、`revokeCarriesTheRevokeFlagAndTheSameTarget`、`showStatementsParseTheirScopes` [ManagementSqlExecutionTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlExecutionTests.scala) `grantExecutesOneRequestPerAccess`、`showPermissionsReturnsOneRowPerAssignment`
- 场景验收 FRS-0082 · 与管理 API 双向核对角色装配、撤销后的最终清单 · 通过 · 两个入口返回相同的有效授权。

FRS-0082 通过

## FRS-0083

**P0 · 通过**　[修复回归](p0-evidence-ce46f31.md#修复回归)。依据见[PolicySqlCommands](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/PolicySqlCommands.scala)、[PolicySqlTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySqlTests.scala)。

[spark-sql · 策略 SQL](../../openspec/specs/spark-sql/spec.md#requirement-策略-sql) · [原始范围](../../docs/spark-sql-reference.md) · 验证策略定义、查看和移除，非法语句不产生副作用。

- 实现与配置 · [ManagementSparkExtensions.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)
- 场景验收 FRS-0083 · 通过策略 SQL 设置行过滤、掩码并查看策略 · 通过 · 返回声明的策略，拒绝非确定表达式和移除不存在的规则。[PolicySqlTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySqlTests.scala) `setRowFilterCreatesVersionOneWithTheConvertedAst`、`standardMaskIsRecognizedByTextShapeAndExistingPolicyIsCarriedThrough`、`dropMaskFailsWhenTheColumnHasNoMask`、`dropRowFilterFailsWithoutAnExistingPolicy`、`showPolicyReturnsTheDeclaredColumnsAndZeroRowsWithoutPolicy`、`nonDeterministicExpressionsAreNamedAndRejected`
- 场景验收 FRS-0083 · 实际移除有效规则，核对非法语句前后版本不变 · 通过 · 已移除的规则不再命中，非法请求不改变策略。显式确认后 DROP POLICY 成功删除整条策略，再次查询详情返回 204。

FRS-0083 通过

## FRS-0084

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0084)。

[spark-sql · 扩展加载与路由](../../openspec/specs/spark-sql/spec.md#requirement-扩展加载与路由) · [原始范围](../../docs/spark-sql-extension.md) · 验证多扩展组合、目录解析、异常转换及普通 Spark SQL 透传。

- 实现与配置 · [ManagementSparkExtensions.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)
- 场景验收 FRS-0084 · 扩展接收管理语句与原生查询 · 通过 · 管理语句路由至目标目录并报告错误，普通 SQL 保留原生解析。[ManagementSqlExecutionTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlExecutionTests.scala) `theExtensionIsLoadedAndTargetsTheCompiledSparkVersion`、`nativeSqlIsUnaffectedAndDoesNotTouchTheManagementApi`、`nativeShowStatementsStillTakeTheNativePath`、`serverSideDenialSurfacesAsAManagementApiException`、`malformedManagementSqlIsReportedByTheNativeParser`
- 场景验收 FRS-0084 · 调整扩展装载顺序验证多个扩展共存 · 通过 · WarehouseLiveTests 先加载管理扩展，再在新 JVM 改为先加载原生扩展。两版同会话核对仅 Paimon 目录有指定角色授权，Iceberg 数据仍可正常读取。

FRS-0084 通过

## FRS-0085

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0085)。

[spark-connector · Paimon 实表读写](../../openspec/specs/spark-connector/spec.md#requirement-paimon-实表读写) · [原始范围](../../docs/spark-paimon-rest-e2e.md) · Spark 3.5 和 4.1 分别建库建表、写入、查询并核对元数据。

- 实现与配置 · [TableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)
- 边界 · 两版 DDL 测试均跳过。
- 场景验收 FRS-0085 · Spark 3.5 与 4.1 通过 REST 创建并写入 Paimon 表 · 通过 · WarehouseLiveTests 使用 REST 创建联合主键分区表并连续写两批。新 JVM 读回更新值和第二分区，服务端主键为 id、dt，分区键为 dt。
- 场景验收 FRS-0085 · 独立服务建库并在新会话重读仓库 · 通过 · WarehouseLiveTests 使用 REST 创建联合主键分区表并连续写两批。新 JVM 读回更新值和第二分区，服务端主键为 id、dt，分区键为 dt。

FRS-0085 通过

## FRS-0086

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0086)。

[spark-connector · Iceberg 实表读写](../../openspec/specs/spark-connector/spec.md#requirement-iceberg-实表读写) · [原始范围](../../docs/spark-iceberg-rest-e2e.md) · 两版本分别经 REST Catalog 完成 DDL、写入和快照读取。

- 实现与配置 · [IcebergTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)
- 边界 · 两版 DDL 测试均跳过。
- 场景验收 FRS-0086 · Spark 3.5 与 4.1 在 REST 命名空间建表并插入数据 · 通过 · WarehouseLiveTests 在 Iceberg REST 目录按天分区，连续两次从 Paimon 写入，重读行集并核对两次提交和 day 变换。

FRS-0086 通过

## FRS-0087

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0087)。

[spark-connector · Lance 实表读写](../../openspec/specs/spark-connector/spec.md#requirement-lance-实表读写) · [原始范围](../../docs/spark-lance-rest-e2e.md) · 两版本核对客户端建表、读写、维护语句和不支持操作。

- 实现与配置 · [LanceTableService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- 边界 · Live 类未运行。
- 场景验收 FRS-0087 · Spark 3.5 与 4.1 连接运行中的 Lance 目录 · 通过 · LanceCatalogLiveTests 实测建表、读写、OPTIMIZE、VACUUM 和缺库失败。不支持的 DropTable 返回 406，Spark 加列失败，重读结构、值和版本未变化。Spark DROP TABLE 解除登记后原生数据集仍可读。
- 场景验收 FRS-0087 · 对 Lance 执行未支持操作并重读已有数据 · 通过 · LanceCatalogLiveTests 实测建表、读写、OPTIMIZE、VACUUM 和缺库失败。不支持的 DropTable 返回 406，Spark 加列失败，重读结构、值和版本未变化。Spark DROP TABLE 解除登记后原生数据集仍可读。

FRS-0087 通过

## FRS-0088

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0088)。

[flink · Flink 连接 Paimon](../../openspec/specs/flink/spec.md#requirement-flink-连接-paimon) · [原始范围](../../docs/flink-rest-catalog.md) · 按支持的版本验证 metastore 配置、主键表及读写。

- 实现与配置 · [LakehouseRestFlinkCatalogs.java](../../lakehouse-rest-flink/shared/src/main/java/io/github/melin/lakehouse/rest/flink/LakehouseRestFlinkCatalogs.java)
- 边界 · 两版均未执行 SQL 用例。
- 场景验收 FRS-0088 · Flink 1.20 和 2.3 使用 REST metastore 写入相同主键 · 通过 · PaimonFlinkSqlTests 两版各执行 3 项，主键覆写后行数不变，重查更新值和服务端主键。

FRS-0088 通过

## FRS-0089

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0089)。

[flink · Flink 连接 Iceberg](../../openspec/specs/flink/spec.md#requirement-flink-连接-iceberg) · [原始范围](../../docs/flink-rest-catalog.md) · 按支持的版本验证 catalog-type、命名空间及 SQL 读写。

- 实现与配置 · [LakehouseRestFlinkCatalogs.java](../../lakehouse-rest-flink/shared/src/main/java/io/github/melin/lakehouse/rest/flink/LakehouseRestFlinkCatalogs.java)
- 边界 · 两版均未执行 SQL 用例。
- 场景验收 FRS-0089 · Flink 1.20 和 2.3 使用 Iceberg REST 目录连续写入 · 通过 · IcebergFlinkSqlTests 两版各执行 3 项，连续提交后读到第四行，对照服务端当前快照、父快照和两次记录数。

FRS-0089 通过

## FRS-0090

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0090)。

[console · 控制台托管与连接自检](../../openspec/specs/console/spec.md#requirement-控制台托管与连接自检) · [原始范围](../../docs/console.md) · 验证静态资源、前端路由回退、服务地址变更和连接诊断。

- 实现与配置 · [IndexController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/IndexController.java)
- 场景验收 FRS-0090 · 访问控制台根、前端路由或不存在的静态资源 · 通过 · 入口可访问，客户端路由回退至入口，缺失资源返回 404。[ConsoleApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java) `consoleRootRedirectsToTrailingSlash`、`consoleDirectoryUrlForwardsToEntryPage`、`consoleEntryIsServedAtItsRealUrl`、`clientSideRoutesFallBackToEntryPage`、`missingAssetStillReturns404`、`consoleHtmlReferencesExistingAssets`
- 场景验收 FRS-0090 · 切换服务地址后检查连接诊断及错误提示 · 通过 · Chrome 切换不可达和可达地址，三项诊断跟随新地址，先显示无法连接，恢复后通过。

FRS-0090 通过

## FRS-0091

[console · 目录创建与编辑](../../openspec/specs/console/spec.md#requirement-目录创建与编辑) · [原始范围](../../docs/console.md) · 基于服务端元数据渲染选项，编辑不回传不可变格式。

- 实现与配置 · [CatalogFormView.vue](../../lakehouse-rest-console/src/views/CatalogFormView.vue)
- 场景验收 FRS-0091 · 加载目录表单并编辑已有目录 · 通过 · 选项来自服务端元数据，创建时提交格式，编辑载荷省略 catalogFormat。[ConsoleApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java) `metaExposesEnumsUsedByConsoleForms` [ManagementApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) `catalogFormatDrivesProtocolSelection` [verify-console.py](../../scripts/verify-console.py)（静态校验）

FRS-0091 通过

## FRS-0092

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0092)。

[console · 三格式目录浏览](../../openspec/specs/console/spec.md#requirement-三格式目录浏览) · [原始范围](../../docs/console.md) · 分格式加载库表与详情，核对 Lance 命名空间和 Iceberg 入口。

- 实现与配置 · [BrowseView.vue](../../lakehouse-rest-console/src/views/BrowseView.vue)、[IcebergBrowseView.vue](../../lakehouse-rest-console/src/views/IcebergBrowseView.vue)、[LanceBrowseView.vue](../../lakehouse-rest-console/src/views/LanceBrowseView.vue)
- 场景验收 FRS-0092 · 控制台解析 Lance 多段命名空间 · 通过 · 按层级生成浏览标识。[lance.test.mjs](../../lakehouse-rest-console/tools/lance-tests/lance.test.mjs)（Node 单测）
- 场景验收 FRS-0092 · 逐格式打开目录、库表和详情，检查入口及请求路径 · 通过 · 三格式 shop.orders 逐级打开，REST 路径、详情路由和返回对象相符，Lance 分隔符编码为 %24。

FRS-0092 通过

## FRS-0093

**P0 · 已通过**　Chrome 逐级选择 Paimon、Iceberg、Lance 库表列，核对实际授权载荷及重启后清单。

依据见[PermissionsView.vue](../../lakehouse-rest-console/src/views/PermissionsView.vue)、[PrincipalRolesView.vue](../../lakehouse-rest-console/src/views/PrincipalRolesView.vue)。

[console · 授权管理与候选对象](../../openspec/specs/console/spec.md#requirement-授权管理与候选对象) · [原始范围](../../docs/console.md) · 分别验证角色分配和各目录的库表列选择。

- 实现与配置 · [PermissionsView.vue](../../lakehouse-rest-console/src/views/PermissionsView.vue)
- 场景验收 FRS-0093 · 为主体装配角色并访问多级命名空间 · 通过 · 按角色和命名空间匹配授权。[ManagementApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) `principalRoleLifecycleAndAssignment` [PermissionManagementTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PermissionManagementTests.java) `namespaceGrantMatchesMultiLevelNamespace`、`roleGrantResolvesThroughPrincipalRole`
- 场景验收 FRS-0093 · 三格式逐级选择库表列并核对候选对象 · 通过 · 可选资源与当前目录和层级一致。 [实测记录](p0-live-121965a.md#frs-0093)

FRS-0093 通过

## FRS-0094

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0094)。

[console · 列表自动刷新](../../openspec/specs/console/spec.md#requirement-列表自动刷新) · [原始范围](../../docs/console.md) · 分页和筛选变化后丢弃过期响应，离开页面停止轮询。

- 实现与配置 · [autoRefresh.js](../../lakehouse-rest-console/src/utils/autoRefresh.js)
- 场景验收 FRS-0094 · 切换列表页并修改自动刷新偏好 · 通过 · 按列表独立保存偏好，按页面状态决定是否跳过轮询。[autoRefresh.test.mjs](../../lakehouse-rest-console/tools/auto-refresh-tests/autoRefresh.test.mjs)（Node 单测）
- 场景验收 FRS-0094 · 分页、筛选后模拟响应乱序和页面卸载，检查旧响应与定时器 · 通过 · 真实 Vue 组合函数按新筛选、旧页、旧静默请求的顺序回包，保留新结果，卸载后计时器归零。

FRS-0094 通过

## FRS-0095

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0095)。

[console-catalog · 目录配置及并发编辑](../../openspec/specs/console-catalog/spec.md#requirement-目录配置及并发编辑) · [原始范围](../../docs/console-catalog-detail.md) · 查看概览和存储，修改默认属性时检测并发冲突。

- 实现与配置 · [CatalogDetailView.vue](../../lakehouse-rest-console/src/views/CatalogDetailView.vue)
- 场景验收 FRS-0095 · 更新已有目录配置时提交旧版本 · 通过 · 检测并发版本冲突。[ManagementApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) `catalogLifecycleAndVersioning`
- 场景验收 FRS-0095 · 在两个浏览器会话检查概览、存储和默认属性编辑冲突 · 通过 · Chrome 双会话覆盖存储、表默认值和交错提交，三次过期提交均为 409，概览只读，回读保留成功版本。

FRS-0095 通过

## FRS-0096

**P0 · 通过**　[实现与验收记录](p0-warehouse-credential-acceptance.md#frs-0096)。依据见[ConsoleFileController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleFileController.java)、[CatalogFileService](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)、[WebConfig](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/WebConfig.java)。

[console-catalog · 只读仓库文件浏览](../../openspec/specs/console-catalog/spec.md#requirement-只读仓库文件浏览) · [原始范围](../../docs/console-catalog-detail.md) · 验证下钻、分页、路径越界和无权限响应。

- 实现与配置 · [CatalogFileService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)
- 场景验收 FRS-0096 · 从仓库根下钻、按名称筛选或指定非法路径 · 通过 · 过滤先于条数限制，越界访问被拒绝。[CatalogFileEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogFileEndpointTests.java) `filesEndpointListsTheWarehouseRoot`、`pathQueryParameterDrillsDown`、`unknownCatalogAndBadPathsGetTheirOwnStatusCodes` [CatalogFileBrowserTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogFileBrowserTests.java) `entriesBeyondTheLimitAreCutWithATruncatedFlag`、`namePrefixAppliesBeforeTheLimit`
- 场景验收 FRS-0096 · 核实有无续页入口并以未授权主体验证拒绝 · 通过 · 仓库列表、续页和单文件下载只允许经过认证的服务管理员。每次请求重新判定，普通用户和未验证的调试身份无权访问。控制台按服务端能力显示入口，下载仍受数据策略约束。

FRS-0096 通过

## FRS-0097

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0097)。

[console-table · 表详情与操作保护](../../openspec/specs/console-table/spec.md#requirement-表详情与操作保护) · [原始范围](../../docs/console-table-detail.md) · 按表类型展示结构、分区、快照、配置和可用操作，危险操作需确认。

- 实现与配置 · [TableView.vue](../../lakehouse-rest-console/src/views/TableView.vue)、[IcebergTableView.vue](../../lakehouse-rest-console/src/views/IcebergTableView.vue)、[LanceTableView.vue](../../lakehouse-rest-console/src/views/LanceTableView.vue)
- 场景验收 FRS-0097 · 切换不同格式的表详情 · 通过 · 按格式提供对应的详情视图和操作入口。[verify-console.py](../../scripts/verify-console.py)（静态校验）
- 场景验收 FRS-0097 · 逐类检查结构、分区、快照、配置与危险操作二次确认 · 通过 · 核对两种快照表和 Lance 版本、结构及属性，取消两次删表未发 DELETE，Lance 浏览页无删表入口。

FRS-0097 通过

## FRS-0098

**P0 · 已通过**　Chrome 查看 Paimon 和 Iceberg 各两次真实提交的数据文件，核对数据访问页与规则查询。受保护表限制沿用已通过的独立场景。

依据见[ConsoleFileController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleFileController.java)、[CatalogFileService](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)、[TableView.vue](../../lakehouse-rest-console/src/views/TableView.vue)。

[console-table · 表文件和数据访问](../../openspec/specs/console-table/spec.md#requirement-表文件和数据访问) · [原始范围](../../docs/console-table-detail.md) · 检查快照文件列表、数据访问配置与受保护表下载限制。

- 实现与配置 · [CatalogFileService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)
- 场景验收 FRS-0098 · 读取表文件或下载受保护表数据 · 通过 · 文件浏览限制在表范围，受保护表禁止直接下载。[CatalogFileEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogFileEndpointTests.java) `tableFilesEndpointIsRootedAtTheTableDirectory` [DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `previewAndDownloadAreBlockedForProtectedTable`
- 场景验收 FRS-0098 · 核对指定快照的文件及数据访问配置显示 · 通过 · 文件列表对应指定快照，受保护数据不能直接下载。 [实测记录](p0-live-121965a.md#frs-0098)

FRS-0098 通过

## FRS-0099

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0099)。

[preview · 预览读取器](../../openspec/specs/preview/spec.md#requirement-预览读取器) · [原始范围](../../docs/table-data-preview-design.md) · Paimon 与 Iceberg 分别验证类型转换、空表及不支持格式提示。

- 实现与配置 · [PaimonPreviewTable.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewTable.java)、[IcebergPreviewTable.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTable.java)
- 场景验收 FRS-0099 · 预览本地 Paimon Parquet 表和无快照 Iceberg 表 · 通过 · 保持投影顺序，返回列类型，空表读取正常结束。[PaimonPreviewReadTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewReadTests.java) `readsRowsFromALocalParquetTable`、`projectionKeepsColumnOrder` [IcebergPreviewTableTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableTests.java) `columnsDescribeTypeKindAndThePartitionFlag`、`aTableWithoutSnapshotsReportsNullSnapshotIds`、`readingAnEmptyTableIsExhaustedInsteadOfAnError`
- 场景验收 FRS-0099 · 两种格式对照类型转换与不支持格式提示 · 通过 · 本地 Paimon 和 Iceberg Parquet 验证逆序投影、空值及列类型。未装配对应读取器时返回 400，指出格式与模块。

FRS-0099 通过

## FRS-0100

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0100)。

[preview · 分区过滤与采样](../../openspec/specs/preview/spec.md#requirement-分区过滤与采样) · [原始范围](../../docs/table-data-preview-design.md) · 核对默认分区、显式分区、列过滤和采样限额。

- 实现与配置 · [PartitionPlanner.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PartitionPlanner.java)
- 场景验收 FRS-0100 · 自动选择分区或同时指定过滤条件和显式分区 · 通过 · 优先考虑分区过滤条件，回显显式选择，拒绝缺少值的显式模式。[PartitionPlannerTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PartitionPlannerTests.java) `autoLocksTheNewestIdentityPartition`、`aSinglePartitionOverBudgetIsReportedInWarnings`、`aFilterOnAPartitionFieldWinsOverTheAutomaticCondition`、`anExplicitPartitionIsEchoedBack`、`explicitModeWithoutValuesIsA400`
- 场景验收 FRS-0100 · 对照采样限额及普通列过滤后的记录 · 通过 · CN 分区与普通列过滤共同生效，筛选列未输出，采样上限 1 行。

FRS-0100 通过

## FRS-0101

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0101)。

[preview · 游标和读取上限](../../openspec/specs/preview/spec.md#requirement-游标和读取上限) · [原始范围](../../docs/table-data-preview-design.md) · 验证续页一致性、篡改游标拒绝和达到扫描预算时的截断提示。

- 实现与配置 · [PreviewCursorCodec.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PreviewCursorCodec.java)
- 场景验收 FRS-0101 · 提交空游标、有效游标或被改动的游标 · 通过 · 空值从首页开始，保留续读上下文并拒绝校验失败的游标。[PreviewCursorCodecTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PreviewCursorCodecTests.java) `everyFieldSurvivesARoundTrip`、`blankMeansFirstPage`、`aTamperedPayloadIsRejected`、`aCursorSignedWithAnotherKeyIsRejected`、`theFingerprintCoversTheResolvedPartition`
- 场景验收 FRS-0101 · 连续读取多页至扫描预算耗尽，核对截断提示及重复行 · 通过 · 单分片每页 1 行无遗漏，跨 12 分片按 8+4 续读，首屏提示 8/12，13 个主键无重漏，末页无游标。

FRS-0101 通过

## FRS-0102

[preview · 预览策略执行](../../openspec/specs/preview/spec.md#requirement-预览策略执行) · [原始范围](../../docs/table-data-preview-design.md) · 受限主体读取时先应用行列策略，隐藏列不进入输出。

- 实现与配置 · [TablePreviewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java)
- 场景验收 FRS-0102 · 受限用户预览含隐藏列和掩码列的表 · 通过 · 先过滤再脱敏，隐藏列和策略辅助列不输出，拒绝按掩码列过滤。[PolicyPreviewTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PolicyPreviewTests.java) `previewAppliesRowFilterThenMasksOnRealRows`、`policyColumnsReadButNotReturnedWhenNotSelected`、`filtersOnMaskedColumnsAreRejected`、`hiddenColumnsAreCroppedAndRefused`、`partitionEchoIsMaskedWhenPartitionColumnIsMasked`

FRS-0102 通过

## FRS-0103

[data-policy · 策略主体与条件解析](../../openspec/specs/data-policy/spec.md#requirement-策略主体与条件解析) · [原始范围](../../docs/row-filter-column-mask-design.md) · 按用户和角色展开条件，校验表达式引用和返回类型。

- 实现与配置 · [DataPolicyService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/DataPolicyService.java)
- 场景验收 FRS-0103 · 按用户与角色解析策略并应用不匹配类型的掩码 · 通过 · 展开主体条件并核对适用范围，非法表达式或不兼容类型不能放行。[DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `invalidExpressionsAreRejectedAndNothingIsStored`、`resolveFoldsPrincipalExemptsAndReportsStates`、`subjectWhitelistGatesResolve`、`principalRolesFoldIntoInValues` [PolicySparkTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySparkTests.scala) `typeMismatchedMaskFailsClosedWithClearError`

FRS-0103 通过

## FRS-0104

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0104)。依据见[PolicyHiddenColumnsRule](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyHiddenColumnsRule.scala)、[PolicySparkTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySparkTests.scala)、[MultiFormatPolicyLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)。

[data-policy · 隐藏列与访问路径](../../openspec/specs/data-policy/spec.md#requirement-隐藏列与访问路径) · [原始范围](../../docs/row-filter-column-mask-design.md) · 验证投影、过滤、连接、聚合和视图路径，未覆盖的连接器单列风险。

- 实现与配置 · [PolicyHiddenColumnsRule.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyHiddenColumnsRule.scala)
- 场景验收 FRS-0104 · 启用 Spark 策略后查询含隐藏列的表 · 通过 · 普通主体星号投影裁掉隐藏列，豁免主体保留原列。[PolicySparkTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySparkTests.scala) `policySurvivesSubqueryCteViewAndSelfJoin`、`hiddenColumnsAreTrimmedFromStarAndRefusedExplicitly`、`hiddenColumnsVanishForExemptPrincipal`
- 场景验收 FRS-0104 · 逐连接器对过滤、连接、聚合和视图中的显式隐藏列引用复验 · 通过 · 隐藏列不能经受支持的查询路径显式引用。

Paimon 别名隐藏列问题已修复，[双版本回归](p0-evidence-ce46f31.md#修复回归)覆盖三种格式。

FRS-0104 通过

## FRS-0105

[data-policy · 标签绑定管理](../../openspec/specs/data-policy/spec.md#requirement-标签绑定管理) · [原始范围](../../docs/row-filter-column-mask-design.md) · 验证模板参数、通配范围、冲突处理及删除后重算。

- 实现与配置 · [TagMaskBindingService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TagMaskBindingService.java)
- 场景验收 FRS-0105 · 多个范围的标签脱敏规则与显式规则同时命中 · 通过 · 校验模板，显式规则优先，同类选择更具体范围，删除绑定后按剩余规则解析。[TagMaskBindingApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java) `bindingIsUpsertedOnTheUniqueKeyAndWildcardsAreExplicit`、`explicitMaskWinsAndTheConflictIsReported`、`tighterBindingWinsAndTheLoserIsReported`、`maskTemplateIsValidatedAtWriteTime`、`deletingBindingsFallsBackToNoProtection`

FRS-0105 通过

## FRS-0106

[data-policy · 属性驱动策略分发](../../openspec/specs/data-policy/spec.md#requirement-属性驱动策略分发) · [第二批复验说明](p2-governance.md) · [原始范围](backlog-review-plan.md#frs-0106)

- 场景验收 FRS-0106 · 影子试算和撤权 · 通过 · 核对影子模式、交集、撤权和取票拒绝。 [DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `attributeShadowAndRevocation`
- 场景验收 FRS-0106 · 跨格式属性与凭据保护 · 通过 · 核对两格式预览、解析、凭据及互斥属性，Spark 明确拒绝另见 PolicySparkTests。 [MultiFormatGovernanceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java) `icebergRequiredColumnsAndCrossNamespaceRename、lanceLatestSchemaAndProtectedRename`

FRS-0106 通过

## FRS-0107

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0107)。

[sensitive-data · 探测与分类分级](../../openspec/specs/sensitive-data/spec.md#requirement-探测与分类分级) · [原始范围](../../docs/sensitive-data-design.md) · 验证名称、注释、样本和校验器的评分、阈值与自动应用白名单。

- 实现与配置 · [SensitivityScorer.java](../../lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/src/main/java/io/github/melin/lakehouse/rest/scan/SensitivityScorer.java)
- 场景验收 FRS-0107 · 元数据与样本命中探测器且置信度达到阈值 · 通过 · 按权重及校验结果评分，限制自动应用等级，纯元数据和禁用自动应用时不能自动确认。[SensitivityDetectionTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityDetectionTests.java) `weightsMatchTheDesignFormula`、`valueScoreIsPiecewiseLinear`、`validatorPassRateDampensValueScore`、`smallSampleDampensOnlyWhenSampled`、`decisionBandsAreInclusiveAtTheLowerBound`、`autoApplyFalseNeverAutoApplies`、`onlyL1ToL4AreAutomatable`、`metadataOnlyNeverReachesAutoApply`、`coreLevelIsDowngradedToPending`
- 场景验收 FRS-0107 · 复验注释命中与自定义类型白名单 · 通过 · 注释命中、白名单内外类型及 0.84、0.85、0.86 阈值对照，检查 API、进程内判定与回调状态。

FRS-0107 通过

## FRS-0108

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0108)。依据见[SensitivitySampler](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivitySampler.java)、[SensitivityMasking](../../lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/src/main/java/io/github/melin/lakehouse/rest/scan/SensitivityMasking.java)。

[sensitive-data · 受限采样](../../openspec/specs/sensitive-data/spec.md#requirement-受限采样) · [原始范围](../../docs/sensitive-data-design.md) · 限制列、行数和结果留存，检查报告和日志不返回原始敏感值。

- 实现与配置 · [SensitivitySampler.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivitySampler.java)
- 场景验收 FRS-0108 · 采样行中缺少目标列 · 通过 · 按列组织样本，缺失列返回空值集合。[SensitivitySamplingTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivitySamplingTests.java) `sampleTransposesRowsIntoColumnsAndMasksThem`、`missingColumnYieldsEmptyValuesNotEmptyNull`
- 场景验收 FRS-0108 · 检查采样上限及报告、存储、日志中无原始样本 · 通过 · 采样量受限，输出中不保留原始敏感值。

FRS-0108 通过

## FRS-0109

[sensitive-data · 扫描计划和执行路由](../../openspec/specs/sensitive-data/spec.md#requirement-扫描计划和执行路由) · [原始范围](../../docs/sensitive-data-design.md) · 校验事件、手动和定时触发，以及进程内和集群执行选择。

- 实现与配置 · [SensitivityScanDispatcher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanDispatcher.java)
- 场景验收 FRS-0109 · 手动、结构变更或到期计划触发扫描 · 通过 · 按执行策略选择本地或派发，停用计划不领取，元数据扫描限制 Spark 模式。[SensitivityLifecycleTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityLifecycleTests.java) `alteringATableScansItAgain`、`rollingBackASchemaDoesNotScan` [SensitivityApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityApiTests.java) `executionOverrideIsThreeLayered`、`scanRunsAndIsIdempotent` [SensitivityScheduleApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityScheduleApiTests.java) `metadataOnlyWithSparkIsRejected`、`claimDueTriggersOnlyOnce`、`disabledScheduleIsNotClaimed` [SensitivityPushScanTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPushScanTests.java) `pushedScanIsPendingThenSubmitted`、`inProcessScanHasNoCallbackToken`

FRS-0109 通过

## FRS-0110

**P0 · 已通过**　V12 使用扫描、库、表标识回执。相同回报返回 204，冲突返回 409。并发失败回报与成功回报均仅计一次。升级前需结束在途扫描，旧回报没有完整回执可供回填。

依据见[SensitivityScanService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanService.java)、[ScanCallbackAuthTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ScanCallbackAuthTests.java)。

[sensitive-data · 扫描回调](../../openspec/specs/sensitive-data/spec.md#requirement-扫描回调) · [原始范围](../../docs/sensitive-data-design.md) · 校验运行身份、回调结果与重复上报。

- 实现与配置 · [SensitivityScanService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanService.java)
- 场景验收 FRS-0110 · 外部任务回报扫描进度和分项结果 · 通过 · 校验扫描回调身份并累计结果，进程内扫描不签发回调令牌。[ScanCallbackAuthTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ScanCallbackAuthTests.java) `scanTokenAloneIsEnoughForTheCallbackEndpoints` [SensitivityPushScanTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPushScanTests.java) `submissionEndpointOnlyAcceptsThisScanToken`、`itemReportsAccumulateCountsAndAreIdempotentPerFinding`、`inProcessScanHasNoCallbackToken`
- 场景验收 FRS-0110 · 重放相同结果及冲突结果并核对计数 · 通过 · 重放不重复累计，不一致回报不能覆盖已确认结果。 [SensitivityPushScanTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPushScanTests.java) `itemReportsAccumulateCountsAndAreIdempotentPerFinding`

FRS-0110 通过

## FRS-0111

[sensitive-data · 血缘传播与人工优先](../../openspec/specs/sensitive-data/spec.md#requirement-血缘传播与人工优先) · [原始范围](../../docs/sensitive-data-design.md) · 验证传播范围、人工否决和删除标签后的抑制。

- 实现与配置 · [SensitivityPropagationService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityPropagationService.java)
- 场景验收 FRS-0111 · 沿直接、派生和聚合列边传播分类 · 通过 · 区分继承和建议，在深度上限停止，保留人工否决及删标抑制。[SensitivityPropagationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPropagationTests.java) `directEdgeInheritsTheConclusion`、`derivedEdgeInheritsButAsksForReview`、`aggregateEdgeSuggestsWithoutATag`、`aRejectedInheritanceDoesNotComeBack`、`beyondTheDepthLimitItStopsAtPending` [SensitivityApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityApiTests.java) `rejectedFindingIsSuppressedSoTheNextScanDoesNotBringItBack`、`deletingAColumnTagAlsoSuppressesTheConclusion`

FRS-0111 通过

## FRS-0112

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0112)。依据见[ColumnTagController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ColumnTagController.java)、[TagMaskBindingService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TagMaskBindingService.java)、[SensitivityFindingsView.vue](../../lakehouse-rest-console/src/views/SensitivityFindingsView.vue)。

[sensitive-data · 分类结果消费](../../openspec/specs/sensitive-data/spec.md#requirement-分类结果消费) · [原始范围](../../docs/sensitive-data-design.md) · 按权限查询标签、筛选发现并查看关联脱敏策略。

- 实现与配置 · [ColumnTagService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ColumnTagService.java)
- 场景验收 FRS-0112 · 查询已分类列并解析关联标签规则 · 通过 · 分类跟随表身份，列标签可独立产生脱敏规则。[MultiFormatGovernanceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java) `icebergRequiredColumnsAndCrossNamespaceRename`、`lanceLatestSchemaAndProtectedRename` [TagMaskBindingApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java) `tagAloneProducesAMaskWithoutAnyTablePolicy`
- 场景验收 FRS-0112 · 按不同主体筛选发现列表并核对可见的关联策略 · 通过 · 仅显示调用者可见的分类和策略信息。

FRS-0112 通过

## FRS-0113

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0113)。

[lineage · Spark 读写关系采集](../../openspec/specs/lineage/spec.md#requirement-spark-读写关系采集) · [原始范围](../../docs/lineage-design.md) · 按引擎版本核对 INSERT、MERGE、覆盖写入和目录标识。

- 实现与配置 · [LineageExtractor.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)
- 场景验收 FRS-0113 · Spark 分析 INSERT、多目标写入和 MERGE · 通过 · 提取写入目标及赋值依赖，保留目录和多层命名空间。[LineageExtractorTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractorTests.scala) `insertSelectStarMapsEveryColumnByPosition`、`multiInsertReportsEveryTarget`、`mergeUnionsAssignmentsFromAllBranchesAndTracesTargetOldValues` [LineageRefsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/support/LineageRefsTests.java) `parsesCatalogNamespaceAndTable`、`multiLevelNamespaceStaysOneNamespace`
- 场景验收 FRS-0113 · 两版本以真实覆盖写入对照服务端运行记录 · 通过 · LineageLiveServerTests 按覆盖写运行 ID 核对目标、列来源和落盘行，累计表图同时保留首次 VALUES 追加边和覆盖边。

FRS-0113 通过

## FRS-0114

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0114)。

[lineage · 列依赖解析](../../openspec/specs/lineage/spec.md#requirement-列依赖解析) · [原始范围](../../docs/lineage-design.md) · 验证别名、表达式、子查询、集合运算和无法归因时的降级。

- 实现与配置 · [LineageExtractor.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)
- 场景验收 FRS-0114 · 分析 UNION、CTE、多列运算和标量子查询 · 通过 · 按位置合并集合来源，保留表达式和子查询依赖，超出列预算降级。[LineageExtractorTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractorTests.scala) `unionZipsPositionallySoOneColumnHasTwoSources`、`cteIsInlinedBeforeWalking`、`expressionOverTwoColumnsIsDerived`、`tooManyColumnsIsDowngradedToTableLevel`、`scalarSubqueryContributesToOutputColumnLineage`
- 场景验收 FRS-0114 · 增加别名冲突及无法归因的算子，确认无虚构列边 · 通过 · LineageExtractorTests 使用同名输出别名区分左右来源。仅分析 TRANSFORM，未知输出为 UNRESOLVED 且无虚构来源，另一列仍有明确来源。

FRS-0114 通过

## FRS-0115

**P1 · 通过**　[第三批验收记录](p1-warehouse-acceptance.md#frs-0115)。

[lineage · 异步上报与故障隔离](../../openspec/specs/lineage/spec.md#requirement-异步上报与故障隔离) · [原始范围](../../docs/lineage-design.md) · 上报超时不影响主作业，重试保留运行标识。

- 实现与配置 · [LineageReporter.java](../../lakehouse-rest-spark/lakehouse-rest-spark-common/src/main/java/io/github/melin/lakehouse/rest/spark/lineage/LineageReporter.java)
- 场景验收 FRS-0115 · 上报端失败、队列满或关闭 · 通过 · 有限重试，队列满时放弃入队，关闭时处理已接受的任务。[LineageReporterTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageReporterTests.scala) `closeFlushesEverythingThatWasAccepted`、`aFailingIngestorIsRetriedTwiceAndThenCounted`、`aFullQueueDropsInsteadOfBlockingTheDriver`、`offerAfterCloseIsRejectedQuietly`
- 场景验收 FRS-0115 · 注入超时并检查主作业结果和所有重试的运行标识 · 通过 · LineageReporterTests 在发送线程阻塞期间完成真实 Spark count，两次模拟超时后第三次成功，三次运行 ID 相同。

FRS-0115 通过

## FRS-0116

**P0 · 已通过**　开启授权后，普通用户须有 DESCRIBE。遍历前排除不可见节点，图预算、列边、历史与运行快照按可见对象计算，继续应用隐藏列策略。

依据见[LineageController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/LineageController.java)、[LineageService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)。

[lineage · 上下游图与列可见性](../../openspec/specs/lineage/spec.md#requirement-上下游图与列可见性) · [原始范围](../../docs/lineage-design.md) · 限制方向、深度和预算，过滤隐藏列及不可见资产。

- 实现与配置 · [LineageService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)
- 场景验收 FRS-0116 · 按预算查询列图或上报无权描述的来源 · 通过 · 按目标列分组并报告邻居预算，拒绝未授权的来源上报。[LineageApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java) `columnGraphGroupsByTargetColumn`、`budgetReportsRealNeighbourCountsAndDepthIsCapped` [LineageAuthorizationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageAuthorizationTests.java) `columnLevelSourceWithoutDescribeIsRejected`、`topLevelSourceWithoutDescribeIsStillRejected`
- 场景验收 FRS-0116 · 分别查询上下游多层图，确认隐藏列及不可见资产被过滤 · 通过 · 返回范围受方向、深度和可见权限共同限制。 [LineageAuthorizationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageAuthorizationTests.java) `unreadableTablesNeverEnterGraphsBudgetsOrRunDetails`、`bothDirectionsStopAtUnreadableIntermediateTables` [DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `hiddenColumnsValidateResolveAndFlowThrough`

FRS-0116 通过

## FRS-0117

[lineage · 历史查询和清理](../../openspec/specs/lineage/spec.md#requirement-历史查询和清理) · [原始范围](../../docs/lineage-design.md) · 按表分页追溯运行，过期清理保留累计关系。

- 实现与配置 · [LineageService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)
- 场景验收 FRS-0117 · 按表翻页后清理过期运行 · 通过 · 精确匹配表名，过期运行被清理，累计关系保留。[LineageApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java) `runHistoryFiltersByTableAndPaginates`、`purgeRemovesExpiredRunsButKeepsEdges`、`runHistoryLikeDoesNotTreatUnderscoreAsWildcard`

FRS-0117 通过

## FRS-0118

[lineage · 视图原始引用](../../openspec/specs/lineage/spec.md#requirement-视图原始引用) · [第二批复验说明](p2-governance.md) · [原始范围](backlog-review-plan.md#frs-0118)

- 场景验收 FRS-0118 · 嵌套视图与同名 CTE · 通过 · 双版本核对视图身份、底表去重和列来源。 [LineageExtractorTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractorTests.scala) `viewsKeepOriginalIdentityWithoutAddingPhysicalEdges`
- 场景验收 FRS-0118 · 运行视图可见性 · 通过 · 核对图预算、历史运行及视图过滤。 [LineageAuthorizationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageAuthorizationTests.java) `unreadableTablesNeverEnterGraphsBudgetsOrRunDetails`

FRS-0118 通过

## FRS-0119

[lineage · Flink 血缘采集](../../openspec/specs/lineage/spec.md#requirement-flink-血缘采集) · [真实表矩阵](p4-flink-lineage.md) · [FlinkLineageTests](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/FlinkLineageTests.java)

- 场景验收 FRS-0119 · 投影重排与历史快照 · 通过 · 两引擎版本各两种格式，按位置核对直接投影、上游表边与第一次运行详情。
- 场景验收 FRS-0119 · 复杂投影降级 · 通过 · b + 1 仅保留表边及降级标记。
- 场景验收 FRS-0119 · 流式取消与保存点恢复 · 通过 · 首次取消无记录，恢复追加后两条数据、两个已确认提交边界。
- 场景验收 FRS-0119 · 提交重放与内容冲突 · 通过 · 重发去重，换列返回 409。另见 [LineageApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java) 的 flinkReplayChecksSourceAndColumnsEvenWithSameSqlHash。
- 场景验收 FRS-0119 · 上报授权与历史列可见性 · 通过 · 无权限重放 403、查询 404，隐藏 b 后首次快照只返回 a 到 y。

FRS-0119 通过

## FRS-0120

[preview · 列投影和历史快照](../../openspec/specs/preview/spec.md#requirement-列投影和历史快照) · [第一批复验说明](p2-preview-monitoring.md) · [原始范围](backlog-review-plan.md#frs-0120)

- 场景验收 FRS-0120 · 宽表和历史字段投影 · 通过 · 43 列选两列，历史快照按改名前的列名读出原值。 [IcebergPreviewTableTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableTests.java) `realParquetProjectionNullAndContinuation、anExpiredOrWrongSnapshotIsA404`
- 场景验收 FRS-0120 · 历史翻页重新校验 · 通过 · 真实 Paimon 表追加后仍只读到原三行，切换表 ID、投影、版本或隐藏列均拒绝。 [PolicyPreviewTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PolicyPreviewTests.java) `historicalCursorPinsIdentityAndOutput`

FRS-0120 通过

## FRS-0121

[preview · 统计裁剪和超时降级](../../openspec/specs/preview/spec.md#requirement-统计裁剪和超时降级) · [第一批复验说明](p2-preview-monitoring.md) · [原始范围](backlog-review-plan.md#frs-0121)

- 场景验收 FRS-0121 · 统计缺失与整数边界 · 通过 · 同文件有无统计对照，核对严格与含等号边界、空值、day 分区变换标识及超时续读。 [IcebergPreviewTableTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableTests.java) `realParquetProjectionNullAndContinuation、partitionFieldsUseTheSourceColumnNameNotTheSpecFieldName`
- 场景验收 FRS-0121 · 原生裁剪与超时续读 · 通过 · 不相交条件打开零文件，强制截止后两页依次为 alpha、beta。 [PaimonPreviewReadTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewReadTests.java) `readsRowsFromALocalParquetTable`

FRS-0121 通过

## FRS-0122

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0122)。

[data-quality · 完整性与有效性](../../openspec/specs/data-quality/spec.md#requirement-完整性与有效性) · [原始范围](../../docs/data-quality-design.md) · 按列类型校验表达式，保留 SQL NULL 的未知语义。

- 实现与配置 · [QualityRuleContract.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java)
- 场景验收 FRS-0122 · 发布完整性及有效性规则并计算含 NULL 的批次 · 通过 · 校验列约束，保留 SQL 未知值并按违规统计，空批返回 NO_DATA。[QualityRuleContractTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java) `batchDimensionsRequireMatchingColumns`、`preservesThePredicateWithoutCoalescingUnknown`、`countsUnknownAsViolationAndReportsNoData` [DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `qualityRulePublicationUsesImmutableVersions`
- 场景验收 FRS-0122 · 补测跨列类型错误和非法有效性表达式 · 通过 · 跨列 BIGINT 与 VARCHAR 比较及非法操作符返回 400，原规则版本不变。

FRS-0122 通过

## FRS-0123

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0123)。依据见[QualityRunController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)、[QualityScheduleTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java)、[DataPolicyApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)。

[data-quality · 运行申请与单次授权](../../openspec/specs/data-quality/spec.md#requirement-运行申请与单次授权) · [原始范围](../../docs/data-quality-design.md) · 校验管理员与表权限，运行令牌不得跨运行回写。

- 实现与配置 · [QualityRunController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)
- 场景验收 FRS-0123 · 申请质量运行并使用不匹配的令牌回写 · 通过 · 绑定运行及规则版本，错误令牌被拒绝，同一运行跨执行器取票稳定。[DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `qualityRulePublicationUsesImmutableVersions` [QualityScheduleTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java) `runTokensAreStablePerRunAcrossWorkers`
- 场景验收 FRS-0123 · 分别验证管理员、普通表用户和跨运行令牌 · 通过 · 申请受身份及表权限约束，运行令牌只能回写所属运行。

FRS-0123 通过

## FRS-0124

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0124)。

[data-quality · 逐规则统计与质量结论](../../openspec/specs/data-quality/spec.md#requirement-逐规则统计与质量结论) · [原始范围](../../docs/data-quality-design.md) · 区分执行状态、质量结论、主表和隔离提交，核对失败率分母。

- 实现与配置 · [QualityResultChecks.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityResultChecks.java)
- 场景验收 FRS-0124 · 同一行命中多条规则或提交不一致的回执 · 通过 · 保留逐规则违规统计，区分隔离行数并拒绝伪造提交和冲突回执。[QualityRuleContractTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java) `routesOnlyRowsThatViolateDropRulesAndKeepsEachFinding`、`countsUnknownAsViolationAndReportsNoData` [QualityScheduleTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java) `legacyBatchHasZeroIsolatedRows`、`rejectsForgedCommitAndChangedReceipt`
- 场景验收 FRS-0124 · 对照失败率分母、质量结论及主表和隔离表分别提交的状态 · 通过 · 7 行中跳过 3 行，2 通过、1 失败、1 未知，通过率 50%，质量 FAIL，主表与隔离状态独立核对。

FRS-0124 通过

## FRS-0125

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0125)。

[data-quality · 批量写入与响应丢失](../../openspec/specs/data-quality/spec.md#requirement-批量写入与响应丢失) · [原始范围](../../docs/data-quality-design.md) · Spark 两版本按格式验证 FLAG、DROP、FAIL、隔离及对账，提交后超时不重复写。

- 实现与配置 · [QualityBatch.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)
- 场景验收 FRS-0125 · Spark 批次触发阈值、运行巡检或重做对账 · 通过 · 巡检不写主表，分流后按提交状态对账。[QualityEnhancedTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala) `thresholdAndProfileNeverWrite`、`routeOnceAndReconcile`
- 场景验收 FRS-0125 · 两版 Spark 对三格式逐一执行 FLAG、DROP、FAIL、隔离，注入提交后回写超时并复查写入次数 · 通过 · 六组实表各写入主表 2 行、隔离 3 行、丢弃 1 行。阻断批次零提交，回写 504 后重报无重复提交。

FRS-0125 通过

## FRS-0126

**P1 · 通过**　[第四批验收记录](p1-quality-acceptance.md#frs-0126)。

[data-quality · 巡检派发与控制台](../../openspec/specs/data-quality/spec.md#requirement-巡检派发与控制台) · [原始范围](../../docs/data-quality-design.md) · 固定版本、未配置执行器、接收超时、重试、计划启停及详情逐一验收。

- 实现与配置 · [QualityProfileScheduler.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityProfileScheduler.java)
- 场景验收 FRS-0126 · 编辑计划或在同一窗口重复调度巡检 · 通过 · 按版本编辑，校验格式对应的版本标识，同一窗口固定一次数据版本。[QualityScheduleTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java) `editsAreConditionalAndBoundToPrincipal`、`fixesSnapshotOncePerWindowAcrossTicks`、`versionMustMatchFormatAndFitLong` [qualityInput.test.mjs](../../lakehouse-rest-console/tools/governance-tests/qualityInput.test.mjs)（Node 单测）
- 场景验收 FRS-0126 · 实测无执行器、派发超时和重试，核对控制台启停、详情及版本 · 通过 · 无执行器返回 503，同窗口派发超时重试沿用运行 ID 和版本，计划可启停，等待执行与质量结论分别显示。

FRS-0126 通过

## FRS-0127

[data-quality · 扩展规则维度](../../openspec/specs/data-quality/spec.md#requirement-扩展规则维度) · [第二批复验说明](p2-governance.md) · [原始范围](backlog-review-plan.md#frs-0127)

- 场景验收 FRS-0127 · 发布冻结与重复键 · 通过 · 验证版本、唯一键和引用快照不可变。 [QualityRuleContractTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java) `freezesReference`
- 场景验收 FRS-0127 · 整数容差和未知参照 · 通过 · 两个维度各通过 1、失败 1、未知 2，写入 4 行。 [QualityEnhancedTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala) `frozenComparison`

FRS-0127 通过

## FRS-0128

[data-quality · 流式幂等与自动对账](../../openspec/specs/data-quality/spec.md#requirement-流式幂等与自动对账) · [第二批复验说明](p2-governance.md) · [原始范围](backlog-review-plan.md#frs-0128)

- 场景验收 FRS-0128 · 故障恢复与偏移冲突 · 通过 · 双版本三格式使用独占测试表和持久回执适配器，核对检查点、提交数、行数和运行详情。 [MultiFormatQualityLiveTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatQualityLiveTests.scala) `paimon、iceberg、lance`
- 场景验收 FRS-0128 · 缺少凭证停止重试 · 通过 · 首次尝试后无凭证，重试未增加写入。 [QualityEnhancedTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala) `checkpointAndMissingReceipt`

FRS-0128 通过

## FRS-0129

[data-quality · 质量告警](../../openspec/specs/data-quality/spec.md#requirement-质量告警) · [第一批复验说明](p2-preview-monitoring.md) · [原始范围](backlog-review-plan.md#frs-0129)

- 场景验收 FRS-0129 · 回写分类和窗口去重 · 通过 · 重复回写、同窗多运行、不同规则、跨窗和执行错误共四条逻辑告警。 [QualityAlertMetricsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityAlertMetricsTests.java) `callbacksDeduplicateAndRetryWithTheSameKey`
- 场景验收 FRS-0129 · 接收方超时后重投 · 通过 · 回环 HTTP 服务延迟首次响应，核对两次请求键及最终 CONFIRMED。 [QualityAlertMetricsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityAlertMetricsTests.java) `callbacksDeduplicateAndRetryWithTheSameKey`

FRS-0129 通过

## FRS-0130

**P1 · 缺验收证据**　已完成配置与探活回归，仍需自建、EKS、AKS 三类真实环境。 [第六批记录](p1-maintenance-acceptance.md#frs-0130)。

[execution-cluster · 集群类型与探活](../../openspec/specs/execution-cluster/spec.md#requirement-集群类型与探活) · [原始范围](../../docs/catalog-execution-cluster-design.md) · 自建 Kubernetes、EKS、AKS 分别核对认证、探活及失败反馈。

- 实现与配置 · [ExecutionClusterService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClusterService.java)
- 场景验收 FRS-0130 · 录入自建 Kubernetes、EKS、AKS 或未知类型 · 通过 · 按类型验证配置并解析上下文，拒绝未知类型。[ExecutionClusterApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java) `createsSelfHostedClusterWithoutEchoingTheKubeconfig`、`eksAndAksAreValidatedAndTheirSecretsStayWriteOnly`、`unknownClusterTypeIsRejected`、`parsesKubeconfigForEveryContextWithoutPersistingIt`
- 场景验收 FRS-0130 · 分别连接三类集群，核实认证、探活失败及界面反馈 · 待验收 · 分别返回对应集群的探活结果与失败阶段。

## FRS-0131

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0131)。

[execution-cluster · 扫描策略与参数控制](../../openspec/specs/execution-cluster/spec.md#requirement-扫描策略与参数控制) · [原始范围](../../docs/catalog-execution-cluster-design.md) · 校验执行方式、并发、超时、Spark 参数白名单及目录列表摘要。

- 实现与配置 · [ExecutionClusterService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClusterService.java)
- 场景验收 FRS-0131 · 更新扫描策略和 Spark 参数后查询目录列表 · 通过 · 校验策略参数，过滤非白名单键，区分省略与显式清空，返回执行摘要。[ExecutionClusterApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java) `catalogListCarriesTheExecutionClusterSummary`、`omittedScanStrategyKeepsTheColumnDefaults`、`scanStrategyIsValidatedWithItsOwnRanges`、`scanSparkConfDropsKeysOutsideTheWhitelist`、`sparkConfIsClearedByAnExplicitEmptyString`
- 场景验收 FRS-0131 · 逐项复核并发和超时上下限 · 通过 · ExecutionClusterApiTests 核对并发 1、50 和超时 300、86400 秒，四个相邻越界值均返回 400，配置及版本不变。

FRS-0131 通过

## FRS-0132

**P1 · 通过**　[第六批验收记录](p1-maintenance-acceptance.md#frs-0132)。

[table-optimization · 维护动作与格式适配](../../openspec/specs/table-optimization/spec.md#requirement-维护动作与格式适配) · [原始范围](../../docs/table-optimization.md) · 分别验证 Paimon、Iceberg 小文件合并、快照过期和孤儿清理。

- 实现与配置 · [TableOptimizerJob.java](../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/TableOptimizerJob.java)
- 场景验收 FRS-0132 · 为 Paimon 和 Iceberg 同时指定合并、过期和孤儿清理 · 通过 · 按格式生成参数及固定执行顺序。[IcebergProceduresTests.java](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/IcebergProceduresTests.java) `compactBinpackSendsByteTargetAndThreshold`、`expireAndOrphanUseUtcTimestamps`、`actionOrderIsFixedRegardlessOfInput` [PaimonProceduresTests.java](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/PaimonProceduresTests.java) `compactBinpackOnlySendsThresholds`、`expireExpressesRetentionAsDurationOption`、`orphanDryRunIsBooleanLiteral`、`actionsRunInFixedOrder`
- 场景验收 FRS-0132 · 实际执行后对比文件数、快照保留和孤儿清理结果 · 通过 · 本地实表各合并 4→1，保留 4 个既有快照并新增 1 个，各清理 1 个测试孤儿文件，主表行集及对照表不变。

- 场景验收 FRS-0132 · 快照到期时并发追加并重复清理 · 通过 · 两版 Spark 实表逐路径核对合并前四个文件消失、有效文件仍在，并发追加后两次回读均为 1 至 7。 [第三批验收](maintenance-cleanup.md)

FRS-0132 通过

## FRS-0133

[table-optimization · 手动与定时批次](../../openspec/specs/table-optimization/spec.md#requirement-手动与定时批次) · [原始范围](../../docs/table-optimization.md) · 合并到期表、限制并发、查询表级结果及失败原因。

- 实现与配置 · [OptimizationBatchService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationBatchService.java)
- 场景验收 FRS-0133 · 手动触发或调度多张到期表且存在部分失败 · 通过 · 到期表合批，手动任务也受并发限制，保留表级失败原因并只重试失败项。[OptimizationApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) `manualRunCreatesPendingBatch`、`schedulerMergesDueTablesIntoSingleBatch`、`partialSuccessThenRetryOnlyFailedTables`、`concurrencyLimitAlsoGatesManuallyTriggeredBatches` [TableOptimizerJobTests.java](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/TableOptimizerJobTests.java) `failureReasonCarriesTheStatementThatFailed`、`failureReasonFitsTheColumn`

FRS-0133 通过

## FRS-0134

**P1 · 缺验收证据**　本地 Spark 独立执行进程与服务端回调分开验收，尚缺同一批次的真实集群、控制台联合记录。 [第六批记录](p1-maintenance-acceptance.md#frs-0134)。

[table-optimization · 优化任务执行](../../openspec/specs/table-optimization/spec.md#requirement-优化任务执行) · [原始范围](../../docs/table-optimization.md) · 核对 Spark 任务提交、回调授权、超时、取消及控制台详情。

- 实现与配置 · [OptimizationJobService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationJobService.java)
- 场景验收 FRS-0134 · 提交优化任务后取消、超时或收到过期回报 · 通过 · 记录提交及回报，终态不可重复推进，拒绝过期回报。[OptimizationApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) `submitFetchSubmissionAndReportResults`、`cancelTimesOutAndSubmitFailure`、`terminalStateIsWrittenOnceAndNeverDowngraded`、`staleReportIsRejectedByFence` [OptimizerJobTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizerJobTests.java) `builtJobSurvivesFabric8Serialization`
- 场景验收 FRS-0134 · 在真实 Spark 集群检查回调身份、任务取消和控制台详情 · 待验收 · 未授权回调不改变任务，详情反映最终执行状态。

## FRS-0135

**P1 · 通过**　[第六批验收记录](p1-maintenance-acceptance.md#frs-0135)。

[table-optimization · Lance 维护](../../openspec/specs/table-optimization/spec.md#requirement-lance-维护) · [原始范围](../../docs/lance-table-optimization-design.md) · 核对 OPTIMIZE、VACUUM 参数和前后统计，拒绝不适用的操作。

- 实现与配置 · [LanceOptimizationOptions.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/support/LanceOptimizationOptions.java)
- 场景验收 FRS-0135 · 选择 Lance 维护动作 · 通过 · 按 Lance 参数先合并再清理，拒绝孤儿文件动作。[LanceProceduresTests.java](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/LanceProceduresTests.java) `compactRendersEveryOptionButBatchSize`、`vacuumPinsBothSafetyConstants`、`actionsRunCompactionBeforeExpire`、`orphanIsRejectedOnLance` [OptimizationApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) `lanceUsesItsOwnKeysAndRefusesOrphan`、`lanceSubmissionCarriesItsOwnFormat` [optimization.test.mjs](../../lakehouse-rest-console/tools/optimization-tests/optimization.test.mjs)（Node 单测）
- 场景验收 FRS-0135 · 实表执行 OPTIMIZE 和 VACUUM 并对照前后统计 · 通过 · OPTIMIZE 将 4 个分片合为 1 个，VACUUM 在 72 小时窗口内删除 0 个旧版本，回读数据与指标相符。 [0.9.0 复验](lance-preview.md)核对了新增文件统计，部分删除失败由模拟结果行覆盖。

- 场景验收 FRS-0135 · Lance 旧版本到期时并发追加并重复清理 · 通过 · 两版 Spark 核对旧 manifest 与四个旧数据文件消失，二次清理后文件集合和行集不变。 [第三批验收](maintenance-cleanup.md)

FRS-0135 通过

## FRS-0136

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0136)。

[coordination · 多实例调度](../../openspec/specs/coordination/spec.md#requirement-多实例调度) · [原始范围](../../docs/optimization-multi-instance-design.md) · 多副本同时调度时限定批次唯一性，故障接管后核对实际作业。

- 实现与配置 · [OptimizationDispatcher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationDispatcher.java)
- 场景验收 FRS-0136 · 调度器争抢同一批次且旧提交稍后返回 · 通过 · 调度租约互斥，过期提交不能覆盖当前结果。[OptimizationApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) `schedulerMergesDueTablesIntoSingleBatch`、`submissionLeaseFencingDropsStaleWriteBack`、`schedulerLeaseIsExclusiveAndReleasable`
- 场景验收 FRS-0136 · 两个服务副本同时调度并故障切换，核对实际任务数量 · 通过 · CoordinationLiveTests 中两个 JVM 共用数据库，同窗只建一批，接管后累计两批、两个明细。测试提交器逐次记录派发，每个批次只提交一次。

FRS-0136 通过

## FRS-0137

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0137)。

[coordination · 租约与失效接管](../../openspec/specs/coordination/spec.md#requirement-租约与失效接管) · [原始范围](../../docs/lease-fencing-idempotency-design.md) · 按数据库时间申请、续约、释放，旧持有者失效后停止推进。

- 实现与配置 · [SchedulerLease.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SchedulerLease.java)
- 场景验收 FRS-0137 · 租约易主后原持有者继续回报 · 通过 · 以当前租约及栅栏标记判定有效性，拒绝旧回报。[OptimizationApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) `submissionLeaseFencingDropsStaleWriteBack`、`staleReportIsRejectedByFence`、`schedulerLeaseIsExclusiveAndReleasable`
- 场景验收 FRS-0137 · 对照数据库时钟实测申请、续期、释放和失效 · 通过 · CoordinationLiveTests 使用数据库时钟观察 30 秒租约、自动续期、持有者退出和接管，旧持有者续约与释放均影响零行。

FRS-0137 通过

## FRS-0138

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0138)。

[coordination · 外部副作用幂等](../../openspec/specs/coordination/spec.md#requirement-外部副作用幂等) · [原始范围](../../docs/lease-fencing-idempotency-design.md) · 验证事务提交与外部提交之间崩溃、重放和投递结果收敛。

- 实现与配置 · [SideEffectOutbox.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutbox.java)
- 场景验收 FRS-0138 · 重复投递业务键或外部交付失败 · 通过 · 按业务键去重，成功后记录交付，失败退避重试。[SideEffectOutboxTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SideEffectOutboxTests.java) `enqueueIsIdempotentByBusinessKey`、`deliveryPublishesTheEventAndConfirms`、`failedDeliveryBacksOffAndEventuallyGivesUp`
- 场景验收 FRS-0138 · 在事务提交与外部执行之间强制中断，重启核对最终副作用 · 通过 · CoordinationLiveTests 覆盖提交后未投递、外部成功未确认两处中断。三次尝试收敛到两份按 eventId 去重的文件和两条审计。SideEffectOutboxTests 验证旧领取次数不能覆盖新领取。

FRS-0138 通过

## FRS-0139

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0139)。

[audit · 领域事件与监听](../../openspec/specs/audit/spec.md#requirement-领域事件与监听) · [原始范围](../../docs/event-framework.md) · 验证订阅范围、事务成功与回滚行为、监听器异常隔离。

- 实现与配置 · [CatalogEventPublisher.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/CatalogEventPublisher.java)
- 场景验收 FRS-0139 · 发生表变更或授权、撤销操作 · 通过 · 发布对应事件，事件属性不可变。[ConsoleEventTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleEventTests.java) `tableLifecycleEmitsEventsWithContext`、`grantAndRevokeEmitEventsButMissesDoNot` [CatalogEventTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/event/CatalogEventTests.java) `attributesAreImmutable`
- 场景验收 FRS-0139 · 按订阅范围验证提交、回滚与监听器异常隔离 · 通过 · SideEffectOutboxTests 在提交、回滚时检查匹配和未订阅监听器，异常不阻断后续监听，回滚不保留审计与待投递记录。

FRS-0139 通过

## FRS-0140

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0140)。依据见[AuditEventEntity](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/AuditEventEntity.java)、[LoggingEventListener](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/LoggingEventListener.java)、[AuditEventPersistListener](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/AuditEventPersistListener.java)。

[audit · 审计字段及敏感信息](../../openspec/specs/audit/spec.md#requirement-审计字段及敏感信息) · [原始范围](../../docs/event-framework.md) · 核对主体、请求、资源和事件内容，凭据和敏感值不入日志。

- 实现与配置 · [AuditEventPersistListener.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/AuditEventPersistListener.java)
- 场景验收 FRS-0140 · 记录表与权限变更且主体过长或缺失 · 通过 · 记录资源和事件，主体适配审计字段长度并为缺失身份提供回退值。[ConsoleEventTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleEventTests.java) `tableLifecycleEmitsEventsWithContext`、`grantAndRevokeEmitEventsButMissesDoNot` [AuditColumnGuardTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuditColumnGuardTests.java) `auditPrincipalFitsTheAuditColumnAndKeepsTheRawPrincipal`、`auditPrincipalFallsBackToAnonymous`
- 场景验收 FRS-0140 · 逐字段对照请求关联、日志和持久化内容的敏感值处理 · 通过 · 可关联请求和主体，记录中无原始凭据。

FRS-0140 通过

## FRS-0141

**P1 · 通过**　[第五批验收记录](p1-scan-console-acceptance.md#frs-0141)。

[audit · 增量读取和分页](../../openspec/specs/audit/spec.md#requirement-增量读取和分页) · [原始范围](../../docs/event-framework.md) · 验证游标续读、按条件翻页及事件控制台筛选。

- 实现与配置 · [ConsoleEventService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleEventService.java)
- 场景验收 FRS-0141 · 按类别首次拉取事件再用游标续读 · 通过 · 返回最近窗口的升序事件，后续只返回游标之后的匹配事件。[ConsoleEventTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleEventTests.java) `categoryFilterNarrowsTheStreamAndRejectsUnknownValues`、`cursorReturnsOnlyNewerEvents`、`firstPageIsLatestWindowInAscendingOrder`
- 场景验收 FRS-0141 · 在控制台联动分页与筛选，确认没有漏项或重复 · 通过 · 真实事件页按时间和类别筛选，20+4 条与基准 ID 逐一相符，切换类别回到第一页。

FRS-0141 通过

## FRS-0142

[metrics · 指标采集与暴露](../../openspec/specs/metrics/spec.md#requirement-指标采集与暴露) · [第一批复验说明](p2-preview-monitoring.md) · [原始范围](backlog-review-plan.md#frs-0142)

- 场景验收 FRS-0142 · 关闭指标与拒绝匿名抓取 · 通过 · 默认上下文无指标组件。授权与拒绝见同批 QualityAlertMetricsTests，重复回写不增加计数。 [QualityScheduleTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java) `metricsAreDisabledByDefault`
- 场景验收 FRS-0142 · 采集业务和基础指标 · 通过 · 核对导出名称、分桶及未命中增量，StorageCredentialCacheTests 另核对一次命中和一次未命中。 [CatalogMetricsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogMetricsTests.java) `fixedLabelSetAndBuckets`

FRS-0142 通过

## FRS-0143

[metrics · 标签基数与运维告警](../../openspec/specs/metrics/spec.md#requirement-标签基数与运维告警) · [第一批复验说明](p2-preview-monitoring.md) · [原始范围](backlog-review-plan.md#frs-0143)

- 场景验收 FRS-0143 · 对象数量不扩大时序 · 通过 · 核对请求计数、秒桶边界和导出内容。 [CatalogMetricsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogMetricsTests.java) `fixedLabelSetAndBuckets`
- 场景验收 FRS-0143 · 错误率和延时告警恢复 · 通过 · Prometheus 3.5.0 规则测试通过。看板提供六个查询面板。 [alerts-test.yml](../../deploy/monitoring/alerts-test.yml) `promtool test rules alerts-test.yml`

FRS-0143 通过

## FRS-0144

[模型和指标定义](../../openspec/specs/semantic-layer/spec.md#requirement-模型和指标定义) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0144 · 订单模型与安全基数 · 通过 · 允许多对一，拒绝一对多及对字符串求和。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `model`
- 场景验收 FRS-0144 · 循环依赖与重名 · 通过 · 拒绝环和名称冲突，已有标识的修订必须指定下一版本。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `modelDependenciesAndChanges、reviewHistoryAndRollback、managementContract`

FRS-0144 通过

## FRS-0145

[引用完整性与版本](../../openspec/specs/semantic-layer/spec.md#requirement-引用完整性与版本) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0145 · 并发写入 · 通过 · 恰好一个成功，另一个收到 409。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `concurrentRevision`
- 场景验收 FRS-0145 · 影响传播 · 通过 · 描述变更不影响下游，口径变更后下游退出当前结果并显示断链。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `modelDependenciesAndChanges`

FRS-0145 通过

## FRS-0146

[发现与上下文包](../../openspec/specs/semantic-layer/spec.md#requirement-发现与上下文包) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0146 · 按时点和别名检索 · 通过 · 只返回当时的版本，当前版本保持唯一。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `reviewHistoryAndRollback`
- 场景验收 FRS-0146 · 当前权限裁剪 · 通过 · 搜索结果不再包含原定义及其别名，普通读者不能查看评审历史。 [BusinessAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessAccessTests.java) `physicalVisibilityAndRevocation`

FRS-0146 通过

## FRS-0147

[业务域及委派](../../openspec/specs/ontology/spec.md#requirement-业务域及委派) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0147 · 委派与回收 · 通过 · 下次访问历史即拒绝。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `scheduleAndRevoke`
- 场景验收 FRS-0147 · 多域和未归类 · 通过 · 保留另一个域，全部解除后服务管理员可见未归类状态。 [BusinessAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessAccessTests.java) `multiDomainAndRebinding`

FRS-0147 通过

## FRS-0148

[业务定义和审批](../../openspec/specs/ontology/spec.md#requirement-业务定义和审批) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0148 · 退回重提与回滚 · 通过 · 拒绝自审，保留评审者及原因，恢复旧内容时新增版本。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `reviewHistoryAndRollback`
- 场景验收 FRS-0148 · 生效区间 · 通过 · 起点包含终点排除，拒绝与有截止时间的版本重叠。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `scheduleAndRevoke`

FRS-0148 通过

## FRS-0149

[三格式资产绑定](../../openspec/specs/ontology/spec.md#requirement-三格式资产绑定) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0149 · 三格式改名与同名重建 · 通过 · 改名后仍定位原表，新表不继承旧绑定。 [MultiFormatGovernanceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java) `icebergRequiredColumnsAndCrossNamespaceRename、lanceLatestSchemaAndProtectedRename` [DataPolicyApiTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) `qualityRulePublicationUsesImmutableVersions`
- 场景验收 FRS-0149 · 字段身份与类型 · 通过 · 同 ID 改名保持，类型不兼容和 ID 消失后标记断链。 [BusinessAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessAccessTests.java) `multiDomainAndRebinding`

FRS-0149 通过

## FRS-0150

[知识片段与来源](../../openspec/specs/ontology/spec.md#requirement-知识片段与来源) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0150 · 代次切换与失败保留 · 通过 · 相同版本不重复，失败后旧代次仍可读，成功后移除删除行。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `atomicSourceReplacementAndRevocation`
- 场景验收 FRS-0150 · 来源撤权与目录权限 · 通过 · 后续请求不能读到缓存片段。 [BusinessAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessAccessTests.java) `catalogSourceRechecksSelect`

FRS-0150 通过

## FRS-0151

[知识提升与证据](../../openspec/specs/ontology/spec.md#requirement-知识提升与证据) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0151 · 重复提升与独立审批 · 通过 · 仅创建一个草稿，发布仍走独立审批。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `promotionRetainsEvidenceWithoutCopyingSourceText`
- 场景验收 FRS-0151 · 证据过期与原文隔离 · 通过 · 保留发布版本，来源侧显示复核提示，业务定义不自动复制原文。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `promotionRetainsEvidenceWithoutCopyingSourceText`

FRS-0151 通过

## FRS-0152

[检索与 MCP](../../openspec/specs/ontology/spec.md#requirement-检索与-mcp) · [接口与复验](p3-governance.md)

- 场景验收 FRS-0152 · 双主体检索与撤权 · 通过 · 域列表隐藏不可见域，检索、资产详情、草稿和反馈不返回受限结果。 [BusinessMcpTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessMcpTests.java) `toolsEnforceBothPrincipals`
- 场景验收 FRS-0152 · 分页与写操作边界 · 通过 · 数量与可见链接一致，越界页为空，草稿不能直接发布，反馈校验主体。 [BusinessMcpTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessMcpTests.java) `toolsEnforceBothPrincipals`

FRS-0152 通过

## FRS-0153

[受治理的指标执行](../../openspec/specs/ontology/spec.md#requirement-受治理的指标执行) · [真实表、巡检和执行边界](p3-metric.md) · [Chrome 计算及降级验收](../../scripts/test-business-metric.cjs)

- 场景验收 FRS-0153 · 支付客户去重与时间窗口 · 通过 · 起点计入终点排除，关联前后均为两位支付客户，工单不进入计算。 [BusinessMetricTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/BusinessMetricTests.java) `realPayments`
- 场景验收 FRS-0153 · 行过滤与撤权 · 通过 · 首次结果为 1，撤权后返回 403 且不泄露定义。 [BusinessMetricTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/BusinessMetricTests.java) `realPayments`
- 场景验收 FRS-0153 · 质量与策略降级 · 通过 · 返回可见定义及原因，不返回指标值。 [BusinessMetricTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/BusinessMetricTests.java) `realPayments`
- 场景验收 FRS-0153 · 完整读取与字段身份 · 通过 · 拒绝部分聚合及错误绑定，长键按原值去重。 [MetricInputTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/service/MetricInputTests.java) `partialReadsNeverBecomeCounts` [PaimonPreviewReadTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewReadTests.java) `metricKeysKeepFullTextAndRequireStableIds` [IcebergPreviewTableTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableTests.java) `realParquetProjectionNullAndContinuation`

FRS-0153 通过

## FRS-0155

[域工作台与关系浏览](../../openspec/specs/ontology-manager/spec.md#requirement-域工作台与关系浏览) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0155 · 清单与去重 · 通过 · 表数按稳定 ID 去重，待办和断链数量与筛选一致，空列表计数为零。 [businessBoard.test.mjs](../../lakehouse-rest-console/tools/governance-tests/businessBoard.test.mjs) `summarize、selectItems`
- 场景验收 FRS-0155 · 关系下钻 · 通过 · 域内历史可查关联及指标的下游标识和绑定来源。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `model`

FRS-0155 通过

## FRS-0156

[版本评审与影响分析](../../openspec/specs/ontology-manager/spec.md#requirement-版本评审与影响分析) · [业务语义复验](p3-business.md)

- 场景验收 FRS-0156 · 过滤条件差异 · 通过 · 差异仅包含 filter，评审比较限于可见的同一标识前一版。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `model` [businessBoard.test.mjs](../../lakehouse-rest-console/tools/governance-tests/businessBoard.test.mjs) `reviewDiff`
- 场景验收 FRS-0156 · 过期审批 · 通过 · 拒绝过期决定，退回原因及重新提交的版本保留。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `managementContract、reviewHistoryAndRollback`

FRS-0156 通过

## FRS-0157

[健康度分析](../../openspec/specs/ontology-manager/spec.md#requirement-健康度分析) · [接口与复验](p3-governance.md)

- 场景验收 FRS-0157 · 回传与引用分母 · 通过 · 回传率为 60%，已回传引用率为 50%，保留六次正向评价。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `healthDenominatorsAndRetries`
- 场景验收 FRS-0157 · 跨域去重与未知值 · 通过 · 跨域只统计一次，无回传的域内版本引用率为空。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `healthDenominatorsAndRetries`

FRS-0157 通过

## FRS-0158

[反馈与建议工单](../../openspec/specs/ontology-manager/spec.md#requirement-反馈与建议工单) · [接口与复验](p3-governance.md)

- 场景验收 FRS-0158 · 伪造引用与重复报告 · 通过 · 拒绝伪造引用和跨主体提交，合法重复报告返回同一工单。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `ticketProofAndLifecycle`
- 场景验收 FRS-0158 · 修订复验与重开 · 通过 · 未复验不能关闭，重开保留全部处理人和处理历史。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `ticketProofAndLifecycle`

FRS-0158 通过

## FRS-0159

[来源运维与受限分析](../../openspec/specs/ontology-manager/spec.md#requirement-来源运维与受限分析) · [接口与复验](p3-governance.md)

- 场景验收 FRS-0159 · 失败留痕与导出权限 · 通过 · 运维状态保留成功代次和失败分类，统计不含原文，导出可审计，过期拒绝。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `restrictedSourceOperations、limitedReaderNeverHasFullTextDuringOnboarding`
- 场景验收 FRS-0159 · 样例撤权 · 通过 · 后续样例与原文请求均拒绝，不能凭旧授权继续查看。 [BusinessSemanticTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) `revokeSampleAtNextRequest`

FRS-0159 通过

## FRS-0160

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0160)。

[persistence · 实体映射与唯一性](../../openspec/specs/persistence/spec.md#requirement-实体映射与唯一性) · [原始范围](../../docs/data-model.md) · 核对稳定标识、摘要、索引、审计字段和两种数据库表结构。

- 实现与配置 · [AuditedEntity.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/AuditedEntity.java)
- 场景验收 FRS-0160 · 校验两套基线建表脚本及审计列赋值 · 通过 · 基线覆盖映射表，审计主体按列约束归一化。[FlywayBaselineTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java) `mysqlBaselineCreatesEveryTable`、`postgresBaselineCreatesEveryTable` [AuditColumnGuardTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuditColumnGuardTests.java) `auditPrincipalFitsTheAuditColumnAndKeepsTheRawPrincipal`、`directSetterIsStillNormalizedByTheLifecycleCallback`
- 场景验收 FRS-0160 · 在真实双库核对稳定标识、摘要和唯一索引冲突 · 通过 · CoordinationLiveTests 分别触发主键和分区摘要唯一键冲突，事务回滚后重启，原标识、摘要与版本保持稳定。

FRS-0160 通过

## FRS-0161

[engineering · 模块与架构约束](../../openspec/specs/engineering/spec.md#requirement-模块与架构约束) · [原始范围](../../docs/maven-module-design.md) · 验证协议隔离、治理依赖方向和共享核心模块，保持既有兼容边界。

- 实现与配置 · [pom.xml](../../pom.xml)
- 场景验收 FRS-0161 · ArchUnit 扫描服务端模块 · 通过 · 校验协议隔离、治理依赖方向和分层约束，沿用现有规则中的兼容例外。[ProtocolIsolationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/ProtocolIsolationTests.java) 全部架构规则 [GovernanceArchitectureTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/GovernanceArchitectureTests.java) 全部架构规则 [LayerArchitectureTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/LayerArchitectureTests.java) 全部架构规则

FRS-0161 通过

## FRS-0162

**P1 · 通过**　[第六批验收记录](p1-maintenance-acceptance.md#frs-0162)。

[operations · JDK 17 与分发包](../../openspec/specs/operations/spec.md#requirement-jdk-17-与分发包) · [原始范围](../../README.md) · 构建服务、控制台和 Maven release 包，核对配置、脚本与启动入口。

- 实现与配置 · [release.xml](../../lakehouse-rest-spring-parent/lakehouse-rest-server/assembly/release.xml)、[server.sh](../../lakehouse-rest-spring-parent/lakehouse-rest-server/assembly/bin/server.sh)
- 边界 · 本轮仅执行 test 阶段，需运行 mvn -Prelease -DskipTests package，解包并启动检查。
- 场景验收 FRS-0162 · 使用 JDK 17 激活 release profile 构建分发包 · 通过 · JDK 17.0.13 release 包解压后通过脚本启动 H2，控制台、静态资源及元数据可读，Java 25 启动被拒绝。

FRS-0162 通过

## FRS-0163

**P1 · 通过**　[第二批验收记录](p1-coordination-acceptance.md#frs-0163)。

[operations · 数据库初始化与升级](../../openspec/specs/operations/spec.md#requirement-数据库初始化与升级) · [原始范围](../../README.md) · 验证 H2 开发模式、MySQL 和 PostgreSQL 的 Flyway 初装、增量升级及重复启动。

- 实现与配置 · [mysql/V1__baseline.sql](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/mysql/V1__baseline.sql)、[postgresql/V1__baseline.sql](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/postgresql/V1__baseline.sql)
- 场景验收 FRS-0163 · 加载双库基线并执行预置 V1 到 V2 的升级测试 · 通过 · 基线资源可从类路径加载并创建预期表，增量脚本可应用。[FlywayBaselineTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java) `mysqlBaselineCreatesEveryTable`、`postgresBaselineCreatesEveryTable`、`mysqlV2UpgradesAPreExistingV1Database`、`baselinesArePackagedOnTheClasspath`
- 场景验收 FRS-0163 · 在 H2、真实 MySQL 和 PostgreSQL 分别初装、升级到最新版本并重复启动 · 通过 · CoordinationLiveTests 核对 H2 兼容模式与双库初装、V13 升 V14、重复迁移零执行和旧记录回读，另在 MySQL 和 PostgreSQL 上观察 DDL 等锁及释放。

FRS-0163 通过

## FRS-0164

**P0 · 通过**　[修复回归](p0-evidence-ce46f31.md#修复回归)。依据见[ProductionConfigValidator](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/config/ProductionConfigValidator.java)、[ClientCredentialsService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/ClientCredentialsService.java)、[application.yml](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application.yml)。

[operations · 生产配置与运行保护](../../openspec/specs/operations/spec.md#requirement-生产配置与运行保护) · [原始范围](../../README.md) · 验证危险默认值检查、请求限流、日志级别及 API 文档开关。

- 实现与配置 · [ProductionConfigValidator.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/config/ProductionConfigValidator.java)
- 场景验收 FRS-0164 · 生产配置缺失或登录请求持续失败 · 通过 · 生产环境校验必需变量，限制登录失败频率，文档开放不解除业务鉴权。[ProductionConfigValidatorTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/config/ProductionConfigValidatorTests.java) `prodWithAllVariablesPasses`、`prodWithMissingVariableFailsNamingIt`、`nonProdProfilesAreNotValidated` [ConsoleAuthEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java) `tooManyPasswordFailuresAreRateLimited`、`tooManyFailuresAreRateLimited` [ApiDocEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ApiDocEndpointTests.java) `documentedButStillProtected`
- 场景验收 FRS-0164 · 核对运行日志级别、文档关闭与其他请求限流范围 · 通过 · 运行行为与当前配置开关一致。关闭 springdoc.api-docs.enabled 时，默认一并关闭 Knife4j 与 Swagger UI，文档入口返回 404，控制台仍可加载。

FRS-0164 通过

## FRS-0165

**P1 · 缺验收证据**　仅核对本地构建，未向 ACR 推送本批镜像。 [第六批记录](p1-maintenance-acceptance.md#frs-0165)。

[operations · 双架构镜像发布](../../openspec/specs/operations/spec.md#requirement-双架构镜像发布) · [原始范围](../../README.md) · 手动发布镜像并回读 amd64、arm64 平台和清单摘要。

- 实现与配置 · [build-image.sh](../../scripts/build-image.sh)
- 边界 · 本轮未执行手动发布或回读镜像清单。
- 场景验收 FRS-0165 · 手动指定 ACR 镜像地址并以 `PUSH=1` 执行构建脚本 · 待验收 · 按指定标签发布双架构镜像，回读清单包含 linux/amd64 和 linux/arm64。

## FRS-0166

**P1 · 缺验收证据**　只读确认现有 longhorn RWX 卷 Bound，未进行迁移、跨节点写入或卸载。 [第六批记录](p1-maintenance-acceptance.md#frs-0166)。

[deployment · 共享仓库持久化](../../openspec/specs/deployment/spec.md#requirement-共享仓库持久化) · [原始范围](../../deploy/kubernetes/README.md) · 核对 Longhorn RWX PVC、原仓库路径、跨节点读写、卸载保留及迁移前检查。

- 实现与配置 · [warehouse-pvc.yaml](../../deploy/kubernetes/warehouse-pvc.yaml)、[lakehouse-rest.yaml](../../deploy/kubernetes/lakehouse-rest.yaml)
- 场景验收 FRS-0166 · 加载部署和独立仓库 PVC 清单 · 通过 · 仓库卷引用独立 PVC，禁止 hostPath。[verify-k8s-manifests.py](../../scripts/verify-k8s-manifests.py)（静态校验）
- 场景验收 FRS-0166 · 检查 Longhorn RWX 与原路径、迁移前状态、跨节点读写和卸载后的卷保留 · 待验收 · 卷可跨节点挂载，卸载应用后保留已有数据。

## FRS-0167

**P1 · 缺验收证据**　只读确认现有工作负载使用 RollingUpdate，未触发升级。 [第六批记录](p1-maintenance-acceptance.md#frs-0167)。

[deployment · 滚动升级与服务探针](../../openspec/specs/deployment/spec.md#requirement-滚动升级与服务探针) · [原始范围](../../deploy/kubernetes/README.md) · 验证新 Pod 就绪后旧 Pod 退出，鉴权开启时 NodePort 和控制台可用。

- 实现与配置 · [lakehouse-rest.yaml](../../deploy/kubernetes/lakehouse-rest.yaml)
- 场景验收 FRS-0167 · 加载 Deployment 与 Service 配置 · 通过 · 探针端口匹配容器，Service 选择目标 Pod。[verify-k8s-manifests.py](../../scripts/verify-k8s-manifests.py)（静态校验）
- 场景验收 FRS-0167 · 实际滚动升级时记录新旧 Pod 时序及鉴权下 NodePort 和控制台响应 · 待验收 · 新副本就绪后切换流量，公开入口和受保护接口遵循认证配置。

## FRS-0168

**P0 · 通过**　[本轮实测](p0-evidence-ce46f31.md#frs-0168)。依据见[WriteTicketTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/WriteTicketTests.java)、[StorageCredentialCache](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)、[S3SessionPolicy](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/S3SessionPolicy.java)。

[storage · 读写票据隔离](../../openspec/specs/storage/spec.md#requirement-读写票据隔离) · [原始范围](../../docs/catalog-storage-auth-design.md) · 仅具 SELECT 时不含写权限，获得 UPDATE 后读写票据不得复用只读缓存。

- 实现与配置 · [StorageCredentialCache.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)
- 场景验收 FRS-0168 · 主体由只读变为可更新后请求表票据 · 通过 · 区分只读与读写取票范围，缓存键按权限隔离。[WriteTicketTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/WriteTicketTests.java) `paimonTokenSignsAWriteTicketForACallerWhoMayUpdate`、`paimonTokenSignsAReadTicketForACallerWhoMayOnlySelect`、`icebergCredentialsFollowTheSameRule`、`lanceStorageOptionsFollowTheSameRule`
- 场景验收 FRS-0168 · 以同一主体连续取票，核对只读票无写动作及提权后实际缓存命中 · 通过 · 只读票不具写入能力，提权后不复用原只读票。

FRS-0168 通过

## FRS-0169

**P0 · 通过**　[18 个组合与复验命令](p0-storage-matrix.md)。本轮服务端定向回归 21 类 221 项，Spark 3.5.9、4.1.2 各 3 项，均通过且无跳过。验收覆盖目录与取票接口、配置加载和不支持组合。真实集群读写、云端权限和端到端刷新未实测。依据见[CatalogCredentialSource](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogCredentialSource.java)、[DefaultStorageCredentialManager](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)、[StorageDtos](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/dto/StorageDtos.java)。

[vending · 云存储兼容矩阵](../../openspec/specs/vending/spec.md#requirement-云存储兼容矩阵) · [原始范围](../../docs/credential-vending-design.md) · 核对 COS、OBS、HDFS 等方案的实际签发或转发边界及各引擎配置，记录不支持组合。

- 实现与配置 · [DefaultStorageCredentialManager.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)
- 场景验收 FRS-0169 · 解析 COS、OBS 的目录配置 · 通过 · 使用各自的键名和转发规则，COS 不返回会话令牌或提供方类。[StorageCredentialResolutionTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialResolutionTests.java) `obsVendsCredentialsWithItsOwnKeyFamily`、`obsOmitsSessionTokenForLongTermCredentials`、`cosVendsItsOwnKeyFamilyWithExactCase`、`cosNeverVendsASessionTokenOrAProviderClass` [CatalogCredentialSourceTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogCredentialSourceTests.java) `obsRelaysTheCatalogCredentials`、`cosOnlyEverRelaysOrHasNothing`
- 场景验收 FRS-0169 · 按后端加载 HDFS、COS、OBS 的引擎配置并检查不支持的组合 · 通过 · Spark 3.5 和 4.1 分别验证 Paimon、Iceberg 文件系统适配器及 Lance Catalog 加载。HDFS 使用 Hadoop 身份，Paimon 与 Iceberg 显式请求 HDFS 委派令牌、无密钥的 COSN 或 OBS 凭据、存储类型与对应协议不匹配时返回 501。匹配的 COSN、OBS 静态转发要求长期密钥权限，不承诺自动续期。Iceberg 可选委派省略不可用凭据。Lance 对这三种后端显式取票返回 406（code 0），普通描述不携带密钥。 [StorageMatrixApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageMatrixApiTests.java) · [StorageMatrixTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/StorageMatrixTests.scala)

FRS-0169 通过

## FRS-0170

**P1 · 通过**　[第一批验收记录](p1-catalog-acceptance.md#frs-0170)。

[operations · 接口文档与兼容检查](../../openspec/specs/operations/spec.md#requirement-接口文档与兼容检查) · [原始范围](../../README.md) · 核对 OpenAPI 展示、协议覆盖脚本、错误码及未支持操作清单。

- 实现与配置 · [application.yml](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application.yml)
- 场景验收 FRS-0170 · 加载公开文档并检查 Iceberg 和 Lance 协议路由 · 通过 · 按组展示端点，未知组返回未找到，业务接口仍鉴权。[ApiDocEndpointTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ApiDocEndpointTests.java) `docPageIsServedWithoutAToken`、`openApiDocumentIsServedWithoutAToken`、`everyGroupCarriesItsOwnEndpoints`、`unknownGroupIsNotFound`、`documentedButStillProtected` [verify-iceberg-endpoints.py](../../scripts/verify-iceberg-endpoints.py)（静态校验） [verify-lance-endpoints.py](../../scripts/verify-lance-endpoints.py)（静态校验）
- 场景验收 FRS-0170 · 逐协议对照错误码、未实现操作及 Paimon 和管理端点覆盖 · 通过 · 按方法和路径比对 Paimon 60 项、官方管理 10 项。权限操作 3 项已注册，labels 4 项及 policies 3 项未注册。Iceberg、Lance 使用各自的路由校验和错误响应回归。 `CatalogEndpointAuthorizationTests.paimonAndManagementOperationsMatchPublishedScope`、`ApiDocEndpointTests`

FRS-0170 通过

## FRS-0171

[data-quality · 画像与采样](../../openspec/specs/data-quality/spec.md#requirement-画像与采样) · [第二批复验说明](p2-governance.md) · [原始范围](backlog-review-plan.md#frs-0171)

- 场景验收 FRS-0171 · 固定版本可重复采样 · 通过 · 双版本重分区和空表复验，三格式快照复验见 MultiFormatQualityLiveTests。 [QualityEnhancedTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala) `pinnedSample`
- 场景验收 FRS-0171 · 明细单独授权与失效 · 通过 · 核对五分钟过期、未知总体、服务管理员、SELECT、表保护及运行详情。 [QualityScheduleTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityScheduleTests.java) `sampleExpiryAndCoverage、sampleAccessRechecked`

FRS-0171 通过

## FRS-0173

[统一资产搜索](../../openspec/specs/asset-search/spec.md#requirement-统一资产搜索) · [复验记录](asset-search.md) · [真实表与浏览器](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/BusinessMetricTests.java) · [搜索回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AssetSearchTests.java)

- 场景验收 FRS-0173 · 多格式资产与业务定义 · 通过 · 真实三格式字段与指标的可见结果逐项对比，草稿未进入搜索。
- 场景验收 FRS-0173 · 筛选与详情导航 · 通过 · 控制台空结果、指标跳转与表路由测试通过。
- 场景验收 FRS-0173 · 大目录按需读取 · 通过 · 4,100 张表中，表名和空标签查询读取 0 份清单，受限列查询只读取 1 份。 [第五批复验](asset-search.md#第五批大目录性能对比)
- 场景验收 FRS-0173 · 并发搜索与连接保护 · 通过 · MySQL、PostgreSQL 各以 12 个连接验收 24 和 48 并发，另验证中断与异常释放。 [双库复验](asset-search-load.md)
- 场景验收 FRS-0173 · 多实例持续搜索与连接保护 · 通过 · MySQL 与 PostgreSQL 各运行 5 段持续负载，每段 180 秒，每实例 24 个客户端。 [双实例持续压测](asset-search-soak.md)

FRS-0173 通过

## FRS-0174

[关键词与相关性排序](../../openspec/specs/asset-search/spec.md#requirement-关键词与相关性排序) · [复验记录](asset-search.md) · [业务检索](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessSemanticTests.java) · [搜索回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AssetSearchTests.java)

- 场景验收 FRS-0174 · 多字段与归一化 · 通过 · 全角、双词、注释与字面量匹配通过。
- 场景验收 FRS-0174 · 相关性优先与稳定分页 · 通过 · 比较名称和别名优先级，分两页核对稳定顺序。
- 场景验收 FRS-0174 · 跨批排名与深分页 · 通过 · 第 513 张表精确命中排在首位，检查跨批页、尾页、越界与最大整数偏移。 [第五批复验](asset-search.md#第五批大目录性能对比)
- 场景验收 FRS-0174 · 双库并发分页一致性 · 通过 · 10,100 张表，偏移 0 与 8,000 的前 20 条逐条核对。 [双库复验](asset-search-load.md)
- 场景验收 FRS-0174 · 跨实例连续翻页坐标核验 · 通过 · 逐请求校验偏移 0、8,000 和 10,091 的表页，另校验偏移 4,999 的跨格式列页。 [双实例持续压测](asset-search-soak.md)

FRS-0174 通过

## FRS-0175

[搜索可见性](../../openspec/specs/asset-search/spec.md#requirement-搜索可见性) · [复验记录](asset-search.md) · [MCP 授权](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessMcpTests.java) · [搜索回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AssetSearchTests.java)

- 场景验收 FRS-0175 · 撤权与业务域隔离 · 通过 · 真实表撤权后移除相关指标，另核对无权业务域与 MCP 双主体。
- 场景验收 FRS-0175 · 字段策略和标签权限 · 通过 · 验证隐藏列、脱敏列、失效标签、停用标签和目录权限。
- 场景验收 FRS-0175 · 请求内授权与清单一致性 · 通过 · 对比逐表判权与批量判权，核验显式脱敏、一次清单读取及后续字段删除时拒绝展示。 [第五批复验](asset-search.md#第五批大目录性能对比)
- 场景验收 FRS-0175 · 少量授权与并发隔离 · 通过 · 三个主体并发校验可见结果和每请求清单读取次数，撤权后列总数从 3 降至 2，清单读取从 1 降至 0。 [双库复验](asset-search-load.md)
- 场景验收 FRS-0175 · 跨实例撤权恢复与清单切换 · 通过 · 两实例受限列搜索的命中数依次为 3、2、3、2、3，每请求清单读取次数依次为 1、0、1、1、1。 [双实例持续压测](asset-search-soak.md)

FRS-0175 通过

## FRS-0176

[搜索效果统计](../../openspec/specs/asset-search/spec.md#requirement-搜索效果统计) · [复验记录](asset-search.md) · [前端统计](../../lakehouse-rest-console/tools/governance-tests/assetSearch.test.mjs) · [搜索回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AssetSearchTests.java)

- 场景验收 FRS-0176 · 分页与点击去重 · 通过 · 统计结果为三次搜索、两次命中、一次点击，重放及过期点击不计入。
- 场景验收 FRS-0176 · 统计隐私与空分母 · 通过 · 管理面有汇总，普通用户无汇总，空分母显示占位符。

FRS-0176 通过

## FRS-0177

[原生 Lance 版本预览](../../openspec/specs/preview/spec.md#requirement-原生-lance-版本预览) · [实表复验](lance-preview.md) · [LancePreviewTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/LancePreviewTests.java)

- 场景验收 FRS-0177 · 最新与历史版本分页 · 通过 · 版本 1 读取 3 行，追加后版本 2 共 6 行，历史分页仍返回原来剩余两行。
- 场景验收 FRS-0177 · 授权与历史结构保护 · 通过 · 核对受限身份、按 id 过滤及手机号掩码、换表 ID 和更名字段后的历史读取。
- 场景验收 FRS-0177 · 存储与读取预算 · 通过 · 核对空表、损坏清单、非本地位置、目录越界、单文件预算、单字节预算与过期截止时间。

FRS-0177 通过

## FRS-0178

[原生 Lance 进程内采样](../../openspec/specs/sensitive-data/spec.md#requirement-原生-lance-进程内采样) · [实表复验](lance-preview.md) · [LancePreviewTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/LancePreviewTests.java)

- 场景验收 FRS-0178 · 按列限量读取 · 通过 · 实表仅采 phone，断言两行、id 未返回、未知字段与坏清单拒绝。
- 场景验收 FRS-0178 · 敏感识别证据保护 · 通过 · 201 行含一个空值，核对扫描记录与数据库样本，无完整手机号。

FRS-0178 通过

## FRS-0179

[治理字段身份校验](../../openspec/specs/data-policy/spec.md#requirement-治理字段身份校验) · [复验记录与升级说明](schema-governance.md)

- 场景验收 FRS-0179 · 字段改名和原名复用 · 通过 · 两版 Spark 三格式实表核对冲突、重新发布、原列不可见和新列可见。
- 场景验收 FRS-0179 · 属性策略字段约束 · 通过 · Iceberg 与 Lance 不匹配 ID 被拒绝，匹配时核对引擎和预览，下发回归覆盖 Paimon。
- 场景验收 FRS-0179 · 存量绑定升级 · 通过 · 临时 MySQL 和 PostgreSQL 库核对旧行未回填、新列可写、二次迁移为零。

- 场景验收 FRS-0179 · 相同基线并发发布 · 通过 · 实表对照竞争结果与隐藏列，服务端另测同表掩码连续四轮发布。 [第四批验收](schema-concurrency.md)

- 场景验收 FRS-0179 · 并发改列与策略发布 · 通过 · 双版本三格式对照新增列、改名、旧策略拒绝和重发结果。 [第四批验收](schema-concurrency.md)

FRS-0179 通过

## FRS-0180

[敏感列绑定与传播隔离](../../openspec/specs/sensitive-data/spec.md#requirement-敏感列绑定与传播隔离) · [复验记录与升级说明](schema-governance.md)

- 场景验收 FRS-0180 · 同名标签保护 · 通过 · Lance 清单替换列 ID 后已重发显式策略，命中旧标签仍被拒绝。
- 场景验收 FRS-0180 · 传播校验 · 通过 · 传播用例覆盖原链路及失效身份隔离。

FRS-0180 通过

## FRS-0181

[质量规则字段身份校验](../../openspec/specs/data-quality/spec.md#requirement-质量规则字段身份校验) · [复验记录与升级说明](schema-governance.md)

- 场景验收 FRS-0181 · 质量运行遇到字段漂移 · 通过 · 两版 Spark 三格式核对 202、409、重新发布后 202，另测类型与比较字段变化。

FRS-0181 通过

## FRS-0182

[血缘资产身份隔离](../../openspec/specs/lineage/spec.md#requirement-血缘资产身份隔离) · [复验记录与升级说明](schema-governance.md)

- 场景验收 FRS-0182 · 同名重建隔离运行 · 通过 · Iceberg 和 Lance 验证同名新表的运行列表与详情。
- 场景验收 FRS-0182 · 复用列名隔离列边 · 通过 · 双版本三格式核对显式上报的列映射，清单夹具核对恢复原身份后快照仍在。

- 场景验收 FRS-0182 · 历史映射与同名新列分离 · 通过 · 两版 Spark 三格式核对新旧运行，H2 单独清空历史身份验证快照和聚合边隔离。 [第四批验收](schema-concurrency.md)

FRS-0182 通过

## FRS-0183

[Spark 远程敏感数据扫描](../../openspec/specs/sensitive-data/spec.md#requirement-spark-远程敏感数据扫描) · [实表测试和 V21 升级说明](spark-remote-scan.md)

- 场景验收 FRS-0183 · 三格式指定列固定版本采样 · 通过 · 两版 Spark 实表追加后核对值匹配率、指定列和打码样本。
- 场景验收 FRS-0183 · 限定回报范围并恢复未完成扫描 · 通过 · 独立进程重启验证已有回执，接口回归覆盖越界、重复、冲突、固定分页和不完整结算。

FRS-0183 通过
