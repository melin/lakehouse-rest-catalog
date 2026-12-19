# P0 验收与范围决策

以下为首次补验记录。最新结论见[修复回归](#修复回归)。

基于 [ce46f31](https://github.com/melin/lakehouse-rest-catalog/commit/ce46f31) 和本轮测试改动。回到[需求台账](../../FRS.md)或[逐场景记录](acceptance.md)。20 项中 16 项按下述场景通过，0083 实测失败，0164 关闭文档的边界未满足，0075、0078 等待真实云资源。另有 5 项待定范围，未变更 OpenSpec。

**首次补验发现 Paimon 别名下的隐藏列异常。** Spark 3.5 额外测试发现别名的结果结构仍含隐藏列，断言在比对列名时失败，未判断数据内容。0014 明确限定 Iceberg 和 Lance。0104 的三格式结果限于原目录名。上线前应修复并在两版 Spark 重测，不能据此宣称所有别名安全。

## 修复回归

以 [30d1acd](https://github.com/melin/lakehouse-rest-catalog/commit/30d1acd) 为基线，JDK 17，隔离 H2 服务与本地 FILE 仓库。下列回归均无跳过。此前未通过的 0083、0164 转为通过。真实云验收和五项范围建议不变。

| 范围 | 验收操作和结果 |
| --- | --- |
| FRS-0014、0104 | Spark 3.5 与 4.1 各运行 MultiFormatPolicyLiveTests 3 项。Paimon REST 依据 warehouse 解析服务端目录，移除附加测试开关。三种格式原名、别名均只显示 id、region、phone，行集合和掩码一致，隐藏列显式访问、改写目录和撤权后的读取均被拒绝。 |
| FRS-0083 | 两版 Spark 各通过 36 项真实 SQL 组合测试。ManagementSqlLiveServerTests 在非法修改、逐条移除后重新设置规则，确认 DROP POLICY 成功处理 200，随后 GET 返回 204。文档示例改用 SET 恢复删除保护。PolicySqlTests 保留 204 和未确认时拒绝删除的断言，与 PolicySparkTests 合计每版 34 项。 |
| FRS-0164 | 服务端追加 ApiDocDisabledTests、DataPolicyApiTests，共 143 项通过。只设置 springdoc.api-docs.enabled=false，真实 HTTP 请求验证 /doc.html、OpenAPI 原文及三个分组、两个 Swagger UI 路径和 /knife4j-config 全部 404。/console/ 返回 200 且包含应用挂载点。ApiDocEndpointTests 另验默认开启和业务鉴权。限流和日志沿用首次实测。 |

另用重新打包的服务端运行 `scripts/e2e-spark-sql.sh`。脚本在空 H2 库准备示例表后，Spark 3.5 六类测试 36 项通过。两版 Spark 对内联主键分别验证解析错误和目录不支持表约束的分析错误，并检查表未创建。

复验时将下方服务端命令的测试类列表追加 `,ApiDocDisabledTests,DataPolicyApiTests`，SQL 六类在 3.5 和 4.1 各执行一次。策略单测单独运行，避免与真实服务端共用 SparkContext。

```bash
mvn -o -pl :lakehouse-rest-spark-3.5,:lakehouse-rest-spark-4.1 -am test -Dtest=PolicySqlTests,PolicySparkTests -Dsurefire.failIfNoSpecifiedTests=false
```

## 复验条件

JDK 17，独立 H2 服务与本地 FILE 仓库，使用临时身份和合成数据。浏览器用 Chrome、Playwright 和本机 Keycloak。HTTP 与浏览器结果为现场记录，命令仅覆盖仓库内测试。服务端 129 项通过，无跳过。MultiFormatPolicyLiveTests 每版各 3 项通过，无跳过。Spark 3.5 SQL 六类合跑 36 项中 35 项通过，文档示例报错。测试数与场景数分开统计。

```bash
scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false -Dtest=AuthorizationTests,ConsoleApiTests,ConsoleAuthEndpointTests,ServerSideCredentialTests,WriteTicketTests,SensitivitySamplingTests,AuditColumnGuardTests,ConsoleEventTests,ProductionConfigValidatorTests,ApiDocEndpointTests,IcebergDelegationAccessTests,MultiFormatGovernanceTests,TagMaskBindingApiTests,StorageCredentialCacheTests
# 独立测试服务启用认证，预置测试管理员、limited、alice、bob 及三个目录。
# API 为管理接口基址，ADMIN 为临时管理员令牌。不要指向生产库。
for v in 3.5 4.1; do
  mvn -o -pl :lakehouse-rest-spark-$v -am test -Dsurefire.failIfNoSpecifiedTests=false \
    -Dtest=MultiFormatPolicyLiveTests -De2e.policy.enabled=true -De2e.lance.enabled=true \
    -De2e.management.url="$API" -De2e.management.token="$ADMIN"
done
# 文档示例需预置 paimon.default.orders，包含 id、phone、amount。
mvn -o -pl :lakehouse-rest-spark-3.5 -am test -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=ManagementSqlLiveServerTests,PaimonTableDdlTests,NonPaimonTableSqlTests,IcebergTableDdlTests,SparkSqlAuthorizationTests,SparkSqlDocExamplesTests \
  -De2e.management.url="$API" -De2e.management.token="$ADMIN"
```

## FRS-0002

AuthorizationTests.principalRoleForwardsItsGrantsToMembers 保留角色成员关系及 LIST，单独撤销角色的表 SELECT。成员从可读变为拒绝。

## FRS-0014

两版本 MultiFormatPolicyLiveTests 在真实 Iceberg、Lance 表上比对原名和别名。两者只返回 id 为 1、3 的行，列为 id、region、phone，掩码一致，显式隐藏列查询被拒。目录标识不可信及撤权后的新请求均失败。策略发布前能取票，发布后 Iceberg 委派加载无票、刷新 403，Lance 普通描述无票、显式请求 403。仅验证协议响应。附加 Paimon 用例由 `e2e.policy.paimon-alias` 控制，结果见文首。

## FRS-0062

关闭数据面认证、要求控制台登录时，匿名登录发现和目录配置返回 200，控制台元数据返回 401。ConsoleApiTests 的 authAsksForALoginEvenWhenTheDataPlaneIsOpen、authReportsTheSessionWhenATokenIsPresent、consoleEndpointsRejectAnonymousRequestsWhileTheGateIsOn 对照登录要求与携带令牌的会话。

## FRS-0064

同一主体访问两个目录的 frsdb.orders，表 ID 不同。只给第一个目录的表 DESCRIBE，两次读取分别返回 200、403。另见 AuthorizationTests.sameNamedTableIsIsolatedAcrossCatalogs。

## FRS-0066

Keycloak 客户端强制 S256。错误 state 在交换前被拒并归类为 state 错误。两次合法授权码流程各调用一次令牌端点，均回到 /console/settings。

## FRS-0067

主动退出经过外部退出端点并回到登录页。另一会话有效期 45 秒，等待 49 秒后刷新权限页，本地会话清除，登录路由保留 /permissions 回跳目标。

## FRS-0074

本地模拟 S3，HEAD 200、PUT 403。预检判定 DENIED，serverReadable 为 true，serverWritable 为 false。浏览器表单分别显示 HEAD 成功和 PUT 401/403。另一次含静态凭据的草稿在检查密封格式时返回 CONFIG_ERROR，未到达存储端，需单独排查。未验证云端权限。

## FRS-0075

待验收。未提供 S3、Azure、GCS、OSS 测试环境。逐后端记录授权路径内外的读写、实际有效期与到期结果，Azure 分开验证目录和容器。策略构造断言不计云端通过。

## FRS-0078

待验收。缺专用 S3 测试桶和 IAM 角色。需在同一 Iceberg、Lance 表策略变更前后核对下发、刷新、直接访问以及旧票到期前后结果，记录服务端和存储端时间。0014 仅覆盖服务端。

## FRS-0080

Spark 3.5 单会话，令牌 TTL 90 秒，Paimon 2.1.0 使用 OAuth2 provider，Iceberg 1.11.0 使用原生 OAuth2 并关闭目录缓存。连续 306 秒共 44 轮 count，始终分别为 80、4。服务日志首次交换在 19:03:16，后续三对交换在 19:04:34–37、19:05:57–58、19:07:19–20。回退依据上一批 RefreshingAuthProviderTests 30 项和两版 TokenSourceTests 各 8 项，现场未注入认证服务故障。此处仅指主体令牌。

## FRS-0081

ManagementSqlLiveServerTests 通过 SQL 创建、修改主体及角色，核对 SHOW 与管理 API，创建及轮换后再查询均不返回秘密，删除后 GET 为 404。

## FRS-0082

同类 roleScaffoldAndPermissionChainRoundTripThroughRealSql 核对角色成员和资源授权。SQL 授权后 API 列出，API 撤销再授予后 SQL 可查，SQL 撤销后 API 清单为空。SparkSqlAuthorizationTests 四项读写与只读测试通过。

## FRS-0083

**未通过。** policyRemovalAndFailedAlterPreserveExpectedVersion 通过，非法表达式被拒且版本和内容未变，逐条移除掩码、行过滤后不再解析出规则。SparkSqlDocExamplesTests 在 DROP POLICY 报 ManagementApiException。ManagementApiClient.deletePolicy 走只接受 204 的删除方法，DataPolicyController 返回 200。需统一契约后重跑六类 SQL 测试，并回读确认策略已删除。

## FRS-0104

两版 Spark、三种格式按原目录读取，显式投影、过滤、连接、聚合和临时视图读取隐藏列均被拒。视图需触发实际查询。附加检查发现 Paimon 别名异常，另有星号临时视图计数被拒，需复核误拦截。

## FRS-0108

SensitivitySamplingTests 对 500 行真实 Paimon 数据限读 17 行，打码展示至多 5 条。服务端 IN_PROCESS 扫描 frsdb.cards 的 500 条合成数据，发现一项 CN_ID_CARD，持久化后通过 findings 接口读回 5 条打码样本。逐个比对扫描详情、发现响应及服务日志，未发现合成原值。存储证据限于 maskedSamplesJson 写入逻辑和接口回读，未直接检查数据库文件或外部集群日志。

## FRS-0112

自动分类后绑定 PII.CN_ID_CARD 与 show_first_n(3)。获目录授权主体查询发现、标签、绑定均为 200，分别返回 1、2、2 条，关联 ID 一致。另一主体三次均为 403，撤权后原主体也被拒。

## FRS-0123

固定 snapshot 1，仅有表 SELECT 的用户申请巡检返回 403。管理员申请两次均为 202，两个运行的令牌双向交叉回写均为 403，各自回写为 200。

## FRS-0140

对临时主体执行新建、轮换、重置。以 X-Request-Id 对照持久化事件查询、主体、目标和服务日志，三次请求均能关联。此次秘密均未出现在事件列表、主体详情、日志中。另有 AuditColumnGuardTests 与 ConsoleEventTests 各 5 项。

## FRS-0164

**保留待验收。** INFO 日志可见，登录限流 429 与存储预检每分钟 2 次后第三次 503 分开记录。只关闭 Springdoc 时 Knife4j 初始化失败。同步关闭 knife4j.enable、springdoc.api-docs.enabled、springdoc.swagger-ui.enabled 后，/v3/api-docs、/v3/api-docs/paimon、/swagger-ui.html、/knife4j-config 为 404，/doc.html 静态外壳仍为 200。额外关闭 spring.web.resources.add-mappings 后五处均为 404，但会影响其他静态资源。需在保留控制台的情况下单独验证文档入口关闭。

## FRS-0168

ServerSideCredentialTests.promotionUsesAnotherCachedPolicyForTheSamePrincipal 使用模拟 STS 和真实缓存。连续两次读仅签发一次，允许 GetObject，无 PutObject、DeleteObject。提权后连续两次写只新增一次签发且含两种写动作。WriteTicketTests.promotionChangesTheTableTicketOnceAndThenHitsCache 验证同一主体两级权限各签一次。未使用真实云资源。

# 五项范围建议

以下为建议，均需产品确认后再更新场景和验收状态。

## FRS-0072

建议以目录 storageConfigInfo 为来源，storageName 仅作展示。对照转发、签发、环境回退和无配置四种结果，核对控制台来源与实际选择，单改标签不改变结果。若需跨目录复用具名凭据组，另立生命周期和授权需求。

## FRS-0073

建议将省略保留、显式清除、缺少加密密钥拒绝保存与可逆停用分开。现有测试未覆盖本轮真实保存流程，也未见单条停用状态。若要求可逆停用，需增加状态、缓存失效和审计，验证停用后拒发、恢复后重新签发，另记已发票据生命周期。

## FRS-0077

建议按协议分别承诺 Paimon 表级取票、Iceberg 委派刷新和 Lance 显式取票。逐项核对临期、撤权及授权恢复。Lance 暂无原生自动续期钩子，如要求长作业透明刷新，需增加连接器能力。0080 不替代此项。

## FRS-0096

已有仓库根路径限制与分页，当前控制器按控制台登录认证。建议补目录资源授权后再开放文件列表。分别检查匿名、已登录无权、有权主体和翻页后撤权，验证根路径与续页一致。受行列策略保护的表还需独立确定文件浏览边界。

## FRS-0169

建议按存储、格式、引擎版本分别登记文件系统认证、配置转发、临时签发及刷新。HDFS 先验文件系统认证，COS、OBS 分别核对转发键和引擎加载。未见 HDFS 独立签发实现。未支持组合应明确拒绝，未实测组合保留待验收。
