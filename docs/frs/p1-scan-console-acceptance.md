# P1 第五批扫描、预览与控制台验收

基线为 [2eeb080](https://github.com/melin/lakehouse-rest-catalog/commit/2eeb0808678a990e6048f733622c452223ef89e6) 加本批工作区改动。11 条需求各补齐一个开放场景。用 JDK 17、临时 H2、本地仓库和独立 Chrome 上下文验收。网络记录仅保留方法、路径、状态和必要的测试数据。

## FRS-0031

MultiFormatGovernanceTests 在同一个 Lance 目录声明 broken、missing、valid 三张表，分别写截断清单、保留空目录、写只有 id 的有效清单。CATALOG 范围的进程内 METADATA_ONLY 申请返回 202，详情 tablesFailed=2、columnsScanned=1。使用 LanceManifestFixture 编码测试清单。

## FRS-0107

SensitivitySamplingTests 使用 500 条合成样本，列名 c1，仅注释包含 id_card_no。名称层命中，纯元数据为 PENDING。加入样本后置信度 0.85，CN_ID_CARD 开启自动应用时，阈值 0.84 与 0.85 自动应用，0.86 待审。关闭开关和 CUSTOM_CARD 均待审。SensitivityDetectionTests 用带值规则的同分对照组验证 CORE 只能人工确认。

设计文档曾同时写有禁止和可手动开启两种说法。本批按控制台 autoApplyAllowed 和明确列出的七种允许类型统一。SensitivityApiTests 验证自定义类型强制开启返回 400。历史配置没有批量重写，后续扫描按当前白名单筛选。SensitivityPushScanTests 同一回调中 CN_ID_CARD 0.92 自动应用，PERSON_NAME 0.99 和 CN_MOBILE 0.20 均待审。重复回调仍只有 3 条结果，只有符合条件的列及表级汇总获得自动标签。

## FRS-0099

PolicyPreviewTests 与 PaimonPreviewReadTests 使用本地 Paimon 主键表。逆序投影 name、id 时保留字符串列的 NULL 和整数 ID。IcebergPreviewTableTests 用 HadoopTables 和 Parquet 写入两行，逆序投影依次返回 ["alpha", 1] 和 [null, 2]，ID 为 Long，核对数字、文本、时间列分类。仅装配 Paimon 读取器时，Iceberg 请求返回 400，消息指出 ICEBERG 与缺少协议模块。此反例覆盖读取器未装配，不推断所有文件编码均可读。

## FRS-0100

PolicyPreviewTests 在 CN、US 两分区中显式选 CN，name 包含 o，仅投影 id。结果只有 3，US 的 bob 和 CN 的 alice 均未返回。额外采样取 1 行。Iceberg 同样用 name 过滤、只输出 id。两个读取器都在完成过滤后才裁去补读列。

## FRS-0101

两个格式都在最后一个文件内每页读 1 行，两行分两页返回。Paimon 保持同一快照，主键为 1、3。另在 12 个分区写 13 行，单次最多读 8 个文件，首屏提示 8/12，下一页读完剩下 4 个文件，核对 13 个不同主键，末页 hasMore=false、cursor 为空。文件预算按请求生效，不能用文件序号判断文件内已读完。

## FRS-0090

Chrome 从本机 35857 端口加载控制台，保存不可达地址 127.0.0.1:35858 后再切回原服务。GET /api/console/v1/meta、/api/management/v1/catalogs、/v1/config 的目标端口同步变化。页面先显示“无法连接服务端”，恢复后显示“通过”。ConsoleApiTests 覆盖服务端托管。

## FRS-0092

管理 API 分别创建 FILE 类型的 fp、fi、fl，按各自协议创建 shop 和 orders。依次打开 /console/browse?catalog=目录名&database=shop，点击 orders，检查地址栏、请求与详情。

| 格式 | 详情路由 | 读取请求 | 结果 |
| --- | --- | --- | --- |
| Paimon | /console/tables/fp/shop/orders | GET /v1/fp/databases/shop/tables/orders | 200，id INT |
| Iceberg | /console/iceberg-tables/fi/shop/orders | GET /v1/fi/namespaces/shop/tables/orders | 200，id long 必填 |
| Lance | /console/lance-tables/fl/shop/orders | POST /lance/v1/table/fl%24shop%24orders/describe | 200，id 为 fl$shop$orders |

## FRS-0094

[自动刷新回归](../../lakehouse-rest-console/tools/auto-refresh-tests/paging.test.mjs) 挂载 Vue 的 useAutoRefresh 和 useRemotePaging。通过可控计时器触发 5 秒刷新，再翻第 2 页、改筛选。依次完成新筛选、第 2 页、静默请求，保留新筛选第 1 页。卸载后计时器数为零，再推进一拍请求数仍为 4。

## FRS-0095

两个独立 Chrome 会话读取相同 entityVersion 后交错提交，PUT /api/management/v1/catalogs/fp 三轮各收到一次 200 和一次 409。页面显示版本不匹配，默认属性编辑器还会刷新当前配置。概览只读，通过目录编辑页修改存储。

| 读取版本 | 先提交 | 后提交被拒绝 | GET 回读 |
| --- | --- | --- | --- |
| 0 | 位置 fp2/ | 位置 fp3/ | v1，fp2/ |
| 1 | 默认 bucket=1 | 默认 bucket=2 | v2，fp2/，bucket=1 |
| 2 | 默认 bucket=3 | 旧表单改位置 stale/ | v3，fp2/，bucket=3 |

## FRS-0097

Paimon 显示字段、分区、快照与 options，未写入时分区和快照为空。Iceberg 显示当前 schema、属性、快照与 refs。两种表均在浏览页点删除，确认框显示 orders 并提示影响范围，点取消后未产生 DELETE，表仍在列表。Lance 浏览行仅提供详情。只登记时版本列表为空，写入测试 manifest 后读取详细元数据得到可空有符号 64 位 id。复验用新构建静态文件连接同一 H2 服务，进入版本、读取详细元数据、再进入版本，观察到两次 version/list，显示版本 1 和 1.manifest。

## FRS-0141

在三格式事件基础上追加 24 个库。先用 GET /api/console/v1/events?page=1&pageSize=200 读取 35 条作为基准，期间不追加事件。浏览器设置 fromMs=1797693520000、toMs=1797782399000 和 category=NAMESPACE。检查真实分页响应，第一页 ID 33 至 14，第二页 13 至 10，合并后与基准按时间及类别过滤的 24 个 ID 完全相同。切换到 CATALOG 后回到第一页，ID 35、34。ConsoleEventTests 另验时间端点相等、时间倒置返回 400 和增量读取。该用例不保证并发追加下页码分页具有快照一致性。

## 回归命令

服务端定向测试 113 项通过，控制台 Node 测试 163 项通过，Vite 构建通过。浏览器联调用本机 Chrome 与 Playwright，独立于 Node 测试数。

```bash
mvn -o -pl :lakehouse-rest-server -am test -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=PolicyPreviewTests,IcebergPreviewTableTests,MultiFormatGovernanceTests,SensitivitySamplingTests,ConsoleEventTests,SensitivityDetectionTests,SensitivityApiTests,SensitivityPushScanTests,PreviewCursorCodecTests,PaimonPreviewReadTests,ConsoleApiTests,ManagementApiTests
(cd lakehouse-rest-console && npm run build && npm test)
```
