# 仓库文件授权与凭据来源验收

基于 [60df167](https://github.com/melin/lakehouse-rest-catalog/commit/60df167) 后的工作区，JDK 17、H2、临时 FILE 仓库和 Chrome。回到[台账](../../FRS.md)与[场景记录](acceptance.md)。

## FRS-0096

**通过。** 只有认证拦截器实际验证过且列入 service-admins 的主体可以浏览和下载仓库物理文件。控制台登录与全局认证都关闭时不开放该功能。控制台读取 service.warehouseFilesAllowed，服务端逐请求判权。仅授予目录资源权限不会开放物理浏览。

- CatalogFileEndpointTests 的 warehouseAccessIsCheckedBeforeListingOrDownloading 覆盖匿名 401、普通用户 403，以及另一目录名的相同拒绝结果。paginationChecksAdminAgainAndHonorsTheFeatureSwitch 核实前缀过滤后第 1、2 页不同，移除管理员后续页及下载立即返回 403，关闭浏览后管理员访问返回 501。openConsoleDoesNotTreatDebugIdentityAsAdmin 验证开放模式不授权。
- CatalogFileBrowserTests 覆盖路径边界。DataPolicyApiTests 和 TagMaskBindingApiTests 分别验证显式策略和仅标签脱敏时，仓库文件下载返回 403。原表 ID 端点保持独立。
- 浏览器实测用 24 个 example- 前缀的文件，管理员从第一页翻至第二页，第二页返回 4 项并显示 example-24。普通用户获 CATALOG_ALL DESCRIBE 后可打开目录详情，但无文件页签，直接请求列表和下载均为 403。Iceberg 和 Lance 表详情使用同一仓库能力标记，本轮未单独对这两个表详情做浏览器操作。

## FRS-0072

**通过。** 配置来源由服务端判定，storageName 不参与路由。新增 DISABLED 区分关闭下发与缺少密钥，LEGACY_ENV 表示依赖运行环境。新建草稿遵循当前签名要求，存量 S3 角色另按运行时签名身份规则判断。

- StaticCredentialApiTests.sourceMatchesSavedCatalogAndRuntimeAfterRelabeling 对比草稿、保存后的批量来源、标签变更与真实凭据管理器的选择。两次均为 STATIC，来源响应没有原始标识及秘密。probeUsesNewRetainedAndReplacedSecretsWithoutPersistingTheDraft 用模拟 FileIO 检查新建、保留和替换三条路径，确认预检不改动已保存秘密。
- VendingCredentialProviderTests.reportedSourceTracksSigningFallbackAndLegacySigner 对照模拟 STS 和实际管理器，覆盖签发器开关、名称空白、存量角色签名约束、静态转发、环境回退及 noop。StoragePolicyApiTests 核对关闭下发的实际请求结果。
- Chrome 核对测试目录的列表、详情和编辑页，均显示“转发长期密钥”，页面可见文字未出现合成凭据。前端单测覆盖全部六种状态。来源识别不承诺云端可用性，不替代 FRS-0075、0078。

## 复验

服务端定向测试 217 项、前端 161 项全部通过，均无跳过。静态凭据 API 只选两项，其他依赖外部存储的场景未计入。浏览器操作独立于下方命令。

```bash
bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false '-Dtest=CatalogFileEndpointTests,CatalogFileBrowserTests,ConsoleApiTests,CatalogCredentialSourceTests,VendingCredentialProviderTests,StorageCredentialResolutionTests,StoragePolicyApiTests,DataPolicyApiTests,StaticCredentialApiTests#sourceMatchesSavedCatalogAndRuntimeAfterRelabeling+probeUsesNewRetainedAndReplacedSecretsWithoutPersistingTheDraft,TagMaskBindingApiTests,ConsoleAuthEndpointTests,AuthorizationTests,CatalogEndpointAuthorizationTests,ConsoleAuthMethodVisibilityTests,AuditColumnGuardTests'
(cd lakehouse-rest-console && npm test && npm run build)
mvn -o -pl :lakehouse-rest-server -am package -Dfrontend.skip=true -Dtest=GovernanceArchitectureTests,LayerArchitectureTests -Dsurefire.failIfNoSpecifiedTests=false
python3 scripts/verify-console.py
python3 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
```
