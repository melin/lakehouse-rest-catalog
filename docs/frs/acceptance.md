# 需求验收核对记录

[回到需求台账](../../FRS.md) · 基线提交 [6b7ff91](https://github.com/melin/lakehouse-rest-catalog/commit/6b7ff91)。仅将本次 Surefire 报告中有对应断言、执行成功且未跳过的场景计为通过。每行链接到测试类并列明方法。未覆盖的部分保留待验收。

使用 JDK 17，已缓存 Maven 依赖及控制台静态资源。复验命令如下。

~~~bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=AccessTokenServiceTests,AuthorizationTests,CatalogEndpointAuthorizationTests,IcebergRestCatalogApiTests,PaimonRestCatalogApiTests,LanceRestCatalogApiTests,LanceCredentialAccessTests,StorageCredentialCacheTests,DataPolicyApiTests,TagMaskBindingApiTests,MultiFormatGovernanceTests,ExecutionClusterApiTests,QualityRuleContractTests,QualityScheduleTests,LineageApiTests,LineageAuthorizationTests,SensitivityApiTests,SensitivityLifecycleTests,OptimizationApiTests test
~~~

本次定向回归执行 19 个测试类、178 个测试，全部通过。测试用例数和业务验收场景数分别统计。全量测试在 StaticCredentialApiTests 的 S3A 访问重试时中止。未重跑 Spark、Flink、真实云存储和数据库升级矩阵。历史结果仅供定位，不能替代本轮场景通过记录。

## FRS-0001

[authorization · 令牌验证](../../openspec/specs/authorization/spec.md#requirement-令牌验证)

- 场景验收 FRS-0001 · 到达令牌的到期时间 · 通过 · 该令牌即刻失效。 [AccessTokenServiceTests.tokenExpiresExactlyAtTheTtlBoundary](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AccessTokenServiceTests.java)

FRS-0001 通过

## FRS-0002

[authorization · 授权范围](../../openspec/specs/authorization/spec.md#requirement-授权范围)

- 场景验收 FRS-0002 · 主体只有某列的访问授权 · 通过 · 整表访问被拒绝。 [AuthorizationTests.columnGrantDoesNotAuthorizeTheWholeTable](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AuthorizationTests.java)
- 场景验收 FRS-0002 · 主体通过角色获得某表权限，随后该授权被撤销且无其他授权 · 待验收 · 需确认后续判权拒绝该操作。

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

[data-policy · Spark 求值顺序](../../openspec/specs/data-policy/spec.md#requirement-spark-求值顺序)

- 场景验收 FRS-0012 · 用户过滤一个已脱敏的列 · 待验收 · 需确认查询按脱敏后的值匹配，策略本身仍可读取该列原值。

## FRS-0013

[data-policy · 按格式校验策略并跟随表身份](../../openspec/specs/data-policy/spec.md#requirement-按格式校验策略并跟随表身份)

- 场景验收 FRS-0013 · 用户对 Iceberg required 列或 Lance 非空列配置置空脱敏 · 通过 · 拒绝发布，已发布的合法策略在跨库改名后仍可按新名称读取，删除或注销后同名新表不继承该策略。 [MultiFormatGovernanceTests.icebergRequiredColumnsAndCrossNamespaceRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)、[MultiFormatGovernanceTests.lanceLatestSchemaAndProtectedRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)

FRS-0013 通过

## FRS-0014

[data-policy · Spark 目录别名与受保护表取票](../../openspec/specs/data-policy/spec.md#requirement-spark-目录别名与受保护表取票)

- 场景验收 FRS-0014 · 同一张表通过两个本地目录名读取 · 待验收 · 需确认两次查询执行相同的行过滤、列脱敏和隐藏列规则，改写目录标识或撤销 SELECT 后的新查询失败。
- 场景验收 FRS-0014 · 取票成功后管理员发布策略 · 待验收 · 需确认 Iceberg 委派加载和 Lance 普通描述均不携带凭据，Iceberg 凭据刷新和 Lance 显式取票返回 403。

## FRS-0015

[data-quality · 规则发布与运行快照](../../openspec/specs/data-quality/spec.md#requirement-规则发布与运行快照)

- 场景验收 FRS-0015 · 使用过期 baseVersion 更新规则 · 通过 · 返回冲突，已申请运行的快照保持原版本。 [DataPolicyApiTests.qualityRulePublicationUsesImmutableVersions](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)

FRS-0015 通过

## FRS-0016

[data-quality · 批次判定](../../openspec/specs/data-quality/spec.md#requirement-批次判定)

- 场景验收 FRS-0016 · 一行同时命中 FLAG 与 DROP · 待验收 · 需确认两条规则分别计数，批次违规行和丢弃行各计一次。
- 场景验收 FRS-0016 · 输入为空 · 待验收 · 当前单测验证了全跳过时的 NO_DATA 和空通过率，仍需实际零行批次验证。

## FRS-0017

[data-quality · 运行回写](../../openspec/specs/data-quality/spec.md#requirement-运行回写)

- 场景验收 FRS-0017 · 相同最终结果按不同规则顺序再次提交 · 待验收 · 需确认规范化后幂等接受。
- 场景验收 FRS-0017 · 成功结果缺少任一快照规则 · 待验收 · 需确认拒绝该结果。
- 场景验收 FRS-0017 · 已确定提交状态的运行收到不同结果 · 通过 · 返回冲突，原结果保留。 [DataPolicyApiTests.qualityRulePublicationUsesImmutableVersions](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)

## FRS-0018

[data-quality · 自动巡检](../../openspec/specs/data-quality/spec.md#requirement-自动巡检)

- 场景验收 FRS-0018 · 已配置派发且具备权限的管理员以 profile=true 指定格式不匹配或越界的版本号 · 待验收 · 需确认拒绝自动巡检申请。
- 场景验收 FRS-0018 · 固定版本后追加一行 · 待验收 · 需确认依次统计两行、三行和返回 ERROR，主表与隔离表均无新提交。

## FRS-0019

[data-quality · 多格式质量规则和运行隔离](../../openspec/specs/data-quality/spec.md#requirement-多格式质量规则和运行隔离)

- 场景验收 FRS-0019 · Iceberg 或原生 Lance 表申请普通批次运行并重复提交相同结果，随后改名并在删除或注销后同名重建 · 通过 · 改名后仍只有一条运行记录，同名新表查不到原表的规则和运行历史。 [MultiFormatGovernanceTests.icebergRequiredColumnsAndCrossNamespaceRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)、[MultiFormatGovernanceTests.lanceLatestSchemaAndProtectedRename](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)

FRS-0019 通过

## FRS-0020

[data-quality · 批内唯一性和时效性](../../openspec/specs/data-quality/spec.md#requirement-批内唯一性和时效性)

- 场景验收 FRS-0020 · 空键或空时间戳 · 待验收 · 需确认对应规则记为 UNKNOWN 并计入违规，未来时间戳判为失败。

## FRS-0021

[data-quality · 写入阻断与隔离](../../openspec/specs/data-quality/spec.md#requirement-写入阻断与隔离)

- 场景验收 FRS-0021 · 边界与重叠违规 · 待验收 · 需确认允许写入，重叠行只进入隔离表并保留所有命中规则 ID。
- 场景验收 FRS-0021 · 隔离写入结果不确定 · 待验收 · 需确认主表保持 NOT_STARTED，确认隔离已提交后恢复只写主表。
- 场景验收 FRS-0021 · Iceberg 和 Lance 主表提交后丢失响应 · 待验收 · 需确认主表状态为 UNKNOWN。查验后仅补报主表提交引用，隔离引用保持不变，重复回写不产生新提交。

## FRS-0022

[data-quality · 三格式表级巡检计划](../../openspec/specs/data-quality/spec.md#requirement-三格式表级巡检计划)

- 场景验收 FRS-0022 · 修改已被其他管理员更新的计划 · 待验收 · 需确认返回 409，当前计划保持不变。
- 场景验收 FRS-0022 · 同表已有部署配置 · 待验收 · 需确认展示只读部署配置并拒绝控制台修改。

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

[lineage · 运行快照](../../openspec/specs/lineage/spec.md#requirement-运行快照)

- 场景验收 FRS-0027 · INSERT 后执行 MERGE 并再次写入，再查看首次运行 · 待验收 · 需确认首次运行的列边保持独立，按当前可见性返回。
- 场景验收 FRS-0027 · 查询缺少快照的存量运行 · 通过 · 返回 LEGACY_UNAVAILABLE，禁止用累计列边补齐。 [LineageApiTests.oldRunDoesNotFallBackToCurrentColumnEdges](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LineageApiTests.java)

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

[sensitive-data · 多格式元数据扫描和标签迁移](../../openspec/specs/sensitive-data/spec.md#requirement-多格式元数据扫描和标签迁移)

- 场景验收 FRS-0031 · 进程内元数据扫描读取不到 Lance manifest 或 manifest 损坏 · 待验收 · 需确认该表计入 tablesFailed，其他表可继续扫描。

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

FRS-0034 通过
