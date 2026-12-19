# P0 剩余五项范围建议与开发计划

基线 [e7356c1](https://github.com/melin/lakehouse-rest-catalog/commit/e7356c1)。[FRS 台账](../../FRS.md)中，P0 已通过 25/32。下列五项均为 1/2，第一场景保留通过，第二场景仍待确认。本计划不变更正式承诺。另两项 FRS-0075、0078 等待真实云资源，继续单独跟踪。

## 当前进度

[第一、二批已完成](p0-warehouse-credential-acceptance.md)，[第三批静态凭据管理已完成](acceptance.md#frs-0073)。[第四批存储矩阵已完成](p0-storage-matrix.md)。[第五批三协议取票与刷新已完成](p0-credential-refresh.md)。P0 已通过 30/32，剩余 0075、0078 等待真实云资源。0096 的实际分页入口在 CatalogDetailView，CatalogStoragePanel 用于存储统计。下表保留原估算。

## 执行顺序

| 批次 | 需求 | 建议交付 | 估算人日 |
| --- | --- | --- | ---: |
| 1 | [0096](#frs-0096) | 仓库浏览授权、分页复验及下载回归 | 3–5 |
| 2 | [0072](#frs-0072) | 明确目录级来源，补决策对照测试与界面证据 | 1–2 |
| 3 | [0073](#frs-0073) | 目录级静态凭据可逆停用、管理入口、审计和缓存一致性 | 5–8 |
| 4 | [0169](#frs-0169) | 存储兼容矩阵、引擎加载和不支持组合的回归 | 2–4 |
| 5 | [0077](#frs-0077) | 三协议取票和续期回归，分开记录服务端与连接器结果 | 4–6 |

合计 15–25 人日，按一名熟悉项目的开发者估算，含定向回归和文档。未包含外部环境等待、连接器新功能、具名凭据服务和新增云签发器。0072 的判定结果是 0073 的验收依据，0169 的适用组合决定 0077 的实际测试范围。各批独立提交，实施后同步 OpenSpec、测试、验收证据和 FRS 计数。

## FRS-0096

**建议先限制仓库物理目录的可见范围。** [场景](acceptance.md#frs-0096)中的未授权主体应覆盖已登录但无权访问该目录的用户。第一版仅服务管理员可浏览仓库根及其子目录，若需要委派运维人员，再增加目录级文件浏览权限。不要将普通表 SELECT 自动扩大为整个仓库可见。

- 现状见 [ConsoleFileController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleFileController.java)、[CatalogFileService](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)、[CatalogStoragePanel.vue](../../lakehouse-rest-console/src/components/CatalogStoragePanel.vue)。接口已有 page、pageSize，控制台有翻页入口，服务端按本层条目分页。仓库列表当前依赖控制台认证，下载已有受保护表路径检查。表级入口沿用 [FRS-0098](acceptance.md#frs-0098) 单独复核。
- 开发时在服务端访问存储前统一检查仓库列表和下载授权，每页重新判定。控制台按同一能力隐藏入口。明确鉴权关闭时的行为，建议无可验证身份时默认关闭物理浏览。对仅有控制台访问权的旧用户提前说明行为变化。
- 验收覆盖开关关闭、匿名、已登录无权、管理员和两目录隔离。准备超过一页的固定数据，验证筛选后总数、第二页、越界路径和撤权后续页。拒绝请求不返回路径或数量。下载继续验证行过滤、列脱敏及标签策略，不因允许列表而放宽。

## FRS-0072

**建议沿用目录内嵌配置，storageName 只作展示标签。** [场景](acceptance.md#frs-0072)中的关联指目录的 storageConfigInfo。跨目录共享具名凭据组涉及所有权、轮换影响和引用关系，单独立项。

- 现状见 [CatalogCredentialSource](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogCredentialSource.java)、[ConsoleCredentialSourceService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleCredentialSourceService.java)、[DefaultStorageCredentialManager](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)。来源包括 LOCAL、VENDED、STATIC、LEGACY_ENV、INVALID。S3 配置角色和密钥时还取决于签发器是否启用。界面需明确最终会使用的模式。
- 先用同组配置比对草稿预览、保存后列表和实际提供方选择。若有差异，再统一判定逻辑。分开记录配置推断与存储连接结果。预检中静态草稿曾报密封格式错误，单独验证新填、保留、替换三条路径。
- 验收覆盖仅改标签、签发器开关、无密钥环境回退、本地文件与无效配置。检查展示和诊断不回显秘密。来源识别不改变授权，也不新增降级转发规则。

## FRS-0073

**建议把禁用定义为目录级静态凭据可逆停用。** [场景](acceptance.md#frs-0073)已有保留、清除和加密保护要求。省略字段保留、空值清除、缺少加密配置禁止保存均不能表达可逆停用。若产品只需要清除，应先修改验收语义，明确恢复需要重填。

- 依据见 [StaticCredentialApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StaticCredentialApiTests.java)、[StaticCredentialDisabledApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StaticCredentialDisabledApiTests.java)、[StorageCredentialCache](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)、[StorageFileIoFactory](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageFileIoFactory.java)。先用本地可控存储复验原有 API，避免依赖公网重试。
- 建议在目录配置增加停用状态与版本。旧记录缺省维持原行为，停用保留密文。管理 API 和控制台仅允许有权管理员切换，带版本校验，记录操作者、目录、前后状态和请求 ID。若需新增数据库字段，补 MySQL、PostgreSQL 存量升级测试。
- 停用后拒绝继续使用该密钥进行转发、服务端文件访问和角色签发。不得悄悄切换到环境身份。清理已有票据缓存和文件系统客户端，检查多实例和并发加载完成时的状态。恢复时重新鉴权并重新加载。
- 验收覆盖密文存储、更新保留、轮换、清除、停用、重启、跨实例和恢复。停用不能收回已经发出的长期密钥，需由存储侧轮换或吊销。已签发短票的实际失效时间由云端验证。

## FRS-0169

本批已按[兼容矩阵](p0-storage-matrix.md)验收。下文保留原建议。

**建议按具体组合声明支持级别。** [场景](acceptance.md#frs-0169)已有 COS、OBS 键名测试。[CatalogCredentialSource](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogCredentialSource.java) 未列出独立 HDFS 类型，[DefaultStorageCredentialManager](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java) 的配置转换只能证明对应字段的处理。

| 后端 | 首批核验 | 暂不承诺 |
| --- | --- | --- |
| HDFS | 先确定目录是否接受对应 URI、引擎文件系统配置与身份来源，未支持的入口返回明确错误 | Catalog 签发 HDFS 委派令牌 |
| COS | COSN 配置键、区域及 HTTPS，核验静态转发授权和连接器加载 | COSN 临时签发和自动刷新 |
| OBS | 核对 OBS 专用键、端点和实际连接器加载 | 未经验证的临时签发与自动刷新 |

交付矩阵按 Paimon、Iceberg、Lance × Spark 3.5、4.1 × 存储后端登记，共 18 个基础组合。逐格注明连接器版本、所需模块、认证来源、配置加载、真实读写、刷新和证据。区分已验证、仅配置验证、缺环境和明确不支持。缺环境不得计为不支持。未支持的取票请求不能返回看似可用的凭据。若要求真实 COS、OBS 集成验收，需另外提供隔离资源。

## FRS-0077

**已按三种协议分别验收，透明续期单独判定。** [结果与复验命令](p0-credential-refresh.md)。 [场景](acceptance.md#frs-0077)已有取票触发测试。沿用 [WriteTicketTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/WriteTicketTests.java)、[IcebergCredentialService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)、[LanceCatalogSupport](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceCatalogSupport.java) 的协议边界。FRS-0080 的主体令牌续期不能证明存储票据刷新。

| 格式 | 本期动作 | 必须记录 |
| --- | --- | --- |
| Paimon | 表级取票，验证连接器临期重新取票 | 首次调用、刷新请求、新票到期时间、后续读取 |
| Iceberg | 委派加载，短票检查刷新端点及独立请求，长期凭据不宣告可刷新 | 是否携带委派、刷新配置、实际调用与读取结果 |
| Lance | 普通描述不返回凭据，显式请求后再次取票 | 两次请求的授权及有效期，区分调用方重取和连接器自动续期 |

先用可控时钟和测试提供方验证临期、并发、撤权、启用保护、停用及刷新失败。再在适用组合上运行两版 Spark，记录实际引擎请求和跨有效期读取。分别核对 USE_CREDENTIAL、长期凭据额外需要的 USE_SECRET 与写权限。若连接器未执行自动刷新，记录缺口，不能用手工第二次调用替代。Lance 长作业自动续期待连接器支持后独立开发。真实存储权限和旧票失效仍归 FRS-0075、0078。
