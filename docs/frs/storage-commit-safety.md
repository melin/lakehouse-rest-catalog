# 存储与提交安全验收

## 范围和证据

| 项目 | 行为与边界 | 回归用例 |
| --- | --- | --- |
| FIX-01 | Paimon、Iceberg、Lance 按最终物理路径检查允许位置和受管 Realm。Iceberg 写入目录和登记的元数据文件须在对象根下，Lance 清单须在表根下。 | PaimonRestCatalogApiTests.nonPaimonTableHonoursClientPathAsItsLocation、IcebergRestCatalogApiTests.guardedCommitAndDeferredPurge、LanceVersionApiTests.createVersionRecordsTheManifestAndRefusesDuplicates |
| FIX-02 | READ COMMITTED 事务中按固定顺序锁定目录记录。新分配路径不得覆盖仓库、库根、现有表、视图或未完成清理。 | IcebergRestCatalogApiTests.overlappingAllocationsHaveOnlyOneWinner、registerAndUnregisterOnlyTouchTheCatalogEntry、viewLifecycle |
| FIX-03 | Iceberg 托管表请求 purge 以及 Paimon 开启物化和 purge-on-drop 后，随删除事务登记 TABLE_PURGE。外部表和卸载操作保留文件。 | IcebergRestCatalogApiTests.guardedCommitAndDeferredPurge、SideEffectOutboxTests |
| FIX-04 | Paimon 快照、Iceberg 单表、视图及多表事务、Lance 单版本登记与 COMMIT_RECEIPT 一起提交。提交确认丢失时用新事务核对，无法确认返回 503。 | SideEffectOutboxTests.lostCommitResponseReadsTheReceiptWithoutRepeatingTheAction、IcebergRestCatalogApiTests.transactionCommitsAllTablesOrNone、LanceVersionApiTests.createVersionRecordsTheManifestAndRefusesDuplicates |
| FIX-05 | 保存、探测和使用 S3 端点及 STS 地址时校验 HTTP(S) 源地址。保留显式 HTTP 内网部署。该检查不限制目标网络，部署侧仍须管理出口。 | StorageConfigDtosTests.endpointsMustBeOriginsAndMustNotEchoSecrets |
| Iceberg refs | 同时带两代快照、普通统计和分区统计。refs 仅保留引用快照及其统计，all 返回完整文档。 | IcebergRestCatalogApiTests.refsFiltersBothKindsOfHistoricalStatisticsWithoutChangingStoredDocument |

## 运维约束

- 删除响应表示目录事务完成。清理沿用 outbox 的租约、重试和超时接管，关闭普通事件投递后仍会执行。失败达到上限后保留 FAILED 和路径占用。人工复核目录版本、存储映射和实际文件归属，禁止直接复用待清理路径。
- 重试须在回执保留期内沿用相同的 `Idempotency-Key`、Realm、主体、目标、请求体。追踪头 `X-Request-Id` 不承担幂等语义。未提供幂等键时，仅对本次数据库提交丢失确认进行回读。Iceberg 元数据已前进或对象被重建时拒绝回放旧结果。
- 本批复用现有 outbox 表。目录分配和清理时检查跨 Catalog 引用，成本随目录和表数量增长。保护范围为同一元数据库中的受管对象，不能识别其他独立服务直接写入的文件。

## 验收结果

基于 5d12769 加本批改动，JDK 17。服务端三组定向回归分别通过 237、9、214 项，共 460 项通过。RealmStorageTests 有 1 项依赖 REALM_TEST_MINIO，未配置，已跳过。另有两个 Spark 模块的 TokenSourceTests 各 8 项和 PaimonProceduresTests 20 项通过。提交确认丢失用例在 H2 事务真实提交后注入异常。

两套隔离容器使用独立空库，Flyway 各执行 23 个迁移至 V23。通过回环端口访问服务，表数据存放在各自临时文件仓库。两库分别执行以下接口核对。

- 父子路径并发分配各得到一个 200 和一个 409。越界写入目录及改址返回 400。相同提交重试保留首个响应，改内容或重建后复用键返回 409。托管表异步清理完成后可重建。
- Iceberg 两代快照都写入两种统计，refs 只含第二代，all 仍有完整文档。两个表的事务重复提交一次，第二次未推进任何元数据指针。Paimon 快照与 Lance 单版本重复登记返回首个结果。Lance 接口夹具只检查清单归属与登记，真实格式读写由 Spark 覆盖。
- 直接查询两库的 lakehouse_side_effect_outbox，每库 1 条 TABLE_PURGE 和 58 条 COMMIT_RECEIPT 均为 CONFIRMED。首批未注入数据库网络断连，后续结果见[双库并发与断连复验](#双库并发与断连复验)。

### 真实表回归

下表列出通过验收的临时 Catalog。每个组合独立启动 Spark JVM，执行合并、版本固定、读写竞争、清理和退出恢复。12 组均从 4 个数据文件合并至 1 个，清理后用退出码 73 模拟异常终止。新进程重复执行、恢复部分删除并核对有效文件，目标表回读 1 至 7，对照表只有 99。

| 数据库 | Spark | Paimon | Iceberg | Lance |
| --- | --- | --- | --- | --- |
| MySQL 8.0.46 | 3.5.9 | opta674b08e14 | opteb34d1fc63 | optacbfcb44bf |
| MySQL 8.0.46 | 4.1.2 | optfa64b2ed13 | opt5dcc739c09 | optab44768b2d |
| PostgreSQL 16.16 | 3.5.9 | optfe3424600b | optb2a3db2a8d | opt2fa3e39cb0 |
| PostgreSQL 16.16 | 4.1.2 | opt703b520fff | optb722dfd641 | opt44e8b5a456 |

复验使用 [MaintenanceLiveTests](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/MaintenanceLiveTests.java) 和 [维护验收驱动](../../scripts/e2e-maintenance-cleanup.sh) 的启动、退出码及恢复检查。驱动默认使用 H2。本次将服务启动段替换为同一代码的服务端测试类路径与 LakehouseRestServerApplication，指定独立的 SPRING_DATASOURCE_URL、SPRING_DATASOURCE_USERNAME、SPRING_DATASOURCE_PASSWORD，MySQL 采用 default，PostgreSQL 采用 postgresql，事件调度间隔设为 PT2S。逐组核对 PIN_OK、READER_OK、PARTIAL_DELETE_OK、RECOVERY_OK、LIFECYCLE_OK。该证据不涵盖真实云存储、多节点 Spark 或 K8s。

## 双库并发与断连复验

本次比较 `237049f` 和本轮修复版本，覆盖 FRS-0050 与 FRS-0071。服务端定向回归 282 项，281 项通过，1 项因未配置 REALM_TEST_MINIO 跳过。新测试见 `IcebergRestCatalogApiTests.unrelatedLockDoesNotBlockAllocationAndSharedRootsStillConflict` 和 `SideEffectOutboxTests.lostRollbackCannotClaimAnotherRequestsReceipt`。

### 跨 Catalog 加锁

本地 JDK 17，两个独立容器，空库迁移至 V23。每库启动一个 Catalog 实例，Hikari 上限 16。用 SQL 插入 1,000 个独立目录、1,000 个命名空间和 10,000 条表记录。另有默认目录、8 个独立测试目录和 2 个共享根的目录，每库共 1,011 个 Catalog。批量插入的记录没有物理数据文件，实测建表通过 Iceberg REST 写入临时 FILE 仓库。基线和修复版本使用相同脚本，先后在相同库运行，保留先前创建的表。

每库预热 2 次，串行创建 5 张表，再由 8 个客户端分别向独立目录发起共 24 次创建。计时从 HTTP 请求开始至读完响应，按升序第 23 个样本取 P95。另起独立数据库事务，锁住无关的 seed99 目录行，2 秒后释放，同时计时另一个目录建表。下表单位为毫秒，批次耗时单位为秒。

| 数据库 | 版本 | 起始表数 | 串行中位数 | 并发中位数 | 并发 P95 | 并发最大值 | 24 次总耗时（秒） | 无关目录持锁时建表 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| MySQL 8.0.46 | 基线 | 10088 | 1729 | 10395 | 12309 | 12668 | 30.19 | 3007 |
| MySQL 8.0.46 | 修复 | 10131 | 410 | 1000 | 1824 | 1831 | 3.70 | 274 |
| PostgreSQL 16.16 | 基线 | 10087 | 1641 | 10134 | 13194 | 14062 | 31.74 | 2977 |
| PostgreSQL 16.16 | 修复 | 10130 | 308 | 982 | 1539 | 1573 | 3.54 | 708 |

旧实现锁住全部 Catalog 并逐行重复解析目标路径。修复后先读取仓库与授权根投影，按主键顺序分批锁定本目录、相关根和未限定根的目录，再核对版本。自动登记的目录先刷入当前事务，避免 JDBC 看不到新行。目标路径一次规范化，缺失父目录的解析结果仅在本次扫描内复用，已有目录仍逐项检查符号链接。为覆盖改址前的历史表，表和视图引用仍全量检查。

在共享根的两个目录间以屏障同时启动 8 个客户端。两库分别得到以下结果，均无 5xx。

| 路径 | 成功 | 冲突 |
| --- | ---: | ---: |
| 完全相同 | 1 | 7 |
| 一个父路径和七个相同子路径 | 1 | 7 |
| 互不重叠的兄弟路径 | 8 | 0 |

以上是端到端小样本，包含 JDBC 回环代理和文件写入，并未直接测量数据库内部锁等待时间。基线与部分服务端测试同时运行，主机负载有波动。该对照用于验证阻塞范围和变化方向。全量引用扫描、共享根串行化和秒级尾延迟仍是大规模部署的限制。

### 数据库真实断连

在服务和测试库之间放置仅监听回环地址的 TCP 代理。仅在隔离库关闭 JDBC TLS，PostgreSQL 使用 simple 查询，MySQL 关闭服务端预编译。识别本次回执写入所在连接的 COMMIT，在指定时点关闭连接。测试由服务发出实际 SQL，数据库保持运行。每库使用独立的 faultfix 表，初始元数据为 00001。

| 断点或竞争 | MySQL 和 PostgreSQL 的观察结果 |
| --- | --- |
| COMMIT 送达前关闭数据库连接 | 首次 503，错误类型 CommitStateUnknownException，旧指针不变。同键重试及再重放仅推进到 00002 |
| 收到数据库提交响应后丢弃响应并断开 | 服务换连接回读回执，首次返回 200，再次重试仍为 00003 |
| 首个事务在 COMMIT 前回滚，暂缓通知客户端。第二个请求使用原键和不同内容成功后释放原连接 | 基线错误返回 200 和已回滚的结果。修复后原请求 409，表属性为第二个请求写入的 winner，版本 00004 |
| 同一键、同一内容并发重试 8 次 | 8 个响应均为 200 且元数据指针相同，最终版本 00005 |

回读时必须比对本次回执 ID。其他事务占用相同幂等键时，重新校验请求摘要和对象身份后才允许重放。两库直查各有 4 条指向 faultfix 的 CONFIRMED 回执，表指针均为 00005。该验证覆盖单连接中断，不涉及数据库主从切换、长时间整库不可用或孤儿文件自动回收。

## 第二轮存储安全加固

基线为 main 的 1db87c0，使用隔离副本、JDK 17 和临时仓库。未修改数据库结构。部署前先核对[端点授权和内网配置](../management-api-contract.md)，再升级服务端。

| 修复 | 校验与验收 | 兼容边界 |
|---|---|---|
| FIX-06 | Iceberg 在注册、单表更新和多表事务写文件前核对快照清单列表、v1 内联清单、两种统计文件和历史元数据位置。预览打开清单、数据或删除文件前再次检查表根。Paimon 限制快照清单、索引和统计引用为文件名。Lance 复验既有版本清单归属检查。 | 对表根外的历史引用不能直接继续提交。先核对外部表布局和历史引用，不自动搬迁或删除文件。提交不递归下载 Avro、Parquet 或 Lance 二进制清单，不替代对引擎直接读写的存储授权。 |
| FIX-07 | Paimon、Iceberg、Lance 新对象默认继承自定义数据库或命名空间根。覆盖 Iceberg 视图和 Lance 的 .lance 后缀。拒绝通过属性更新、删除或覆盖改变有效位置。 | 未指定自定义根时保留原路径模板。已登记的表和视图维持原位置。迁移需要独立操作，修改属性不搬数据。 |
| FIX-08 | 自定义 S3 地址、内网地址和签发地址使用部署级清单，受管域再按实例和域取交集。签发地址另需 allowed-sts-endpoints。覆盖旧配置、属性更新、探测、凭据请求和服务端 FileIO。 | 内网 HTTP 继续要求显式授权。未增加无条件内网例外。地址规则不代替网络出口控制，也不撤销已签发的云端会话。 |

### 复验方法

- 两个回环容器独立空库通过 Flyway 迁移至 V23。基于 scripts/e2e-maintenance-cleanup.sh 的临时副本，替换 H2 为对应测试库的 Spring 数据源并绑定回环端口。每组使用独立临时 Catalog、文件仓库和真实 Spark JVM，执行 MaintenanceLiveTests 的写入、合并、并发读写、清理、退出和恢复流程。数据库承载目录，实际表文件在本地临时文件系统。
- 在这两个数据库的 REST 实例上分别创建自定义位置 Iceberg 命名空间。核对默认建表位置、删除或修改 location 返回 400、引用兄弟表清单列表返回 400，重新加载确认位置和元数据指针都未改变。
- 对象存储另用隔离的 MinIO 和 RustFS 1.1.0，使用 S3 API 建桶和准备两个前缀，RealmStorageTests 使用相同角色为两个实例分别申请临时票据。通过 AWS CLI 核对本前缀读、列举、写、删，拒绝只读票写入和跨前缀读写。受管域授权另以 RealmContext 测试。未使用线上密钥和外部公有云。

### 最终版双库结果

| 数据库 | Spark | Paimon | Iceberg | Lance |
|---|---|---|---|---|
| MySQL 8.0.46 | 3.5.9 | opt731e4e9519 | optb012001033 | opt2ac81a8862 |
| MySQL 8.0.46 | 4.1.2 | opta9ad2968e3 | optd80dedc6fe | opt3345075340 |
| PostgreSQL 16.16 | 3.5.9 | opt58350b028d | optb37ddc1152 | opt38b68ea062 |
| PostgreSQL 16.16 | 4.1.2 | opt2101d5fd43 | opt2ab797b30e | opt11f7c5b9b7 |

上表记录 12 个临时 Catalog。每组从 4 个文件或片段合并到 1 个，固定版本、读者保护、部分删除、退出恢复和最终数据核对均通过。两个 REST 边界测试的 Catalog 分别是 bound4bf16c015 和 boundeb62395a3。测试过程中显式注入回调失败及进程退出，按恢复标记与数据断言判定结果。

服务端定向 Maven 回归选择 `Iceberg*Tests,PaimonRestCatalogApiTests,Lance*Tests,*Storage*Tests,*Credential*Tests,ConsoleApiTests,SideEffectOutboxTests`。MinIO（本地 dt-q24-minio:local 开发构建）373 项通过，RustFS 1.1.0 在增加撤权后只改属性的用例后 374 项通过。两轮均无失败、错误和跳过，覆盖范围重合。控制台使用现有静态构建产物。

OpenSpec 严格校验通过 35 份规格。FRS-0040、0041、0048、0050、0055、0071 的 22 个场景已核对。全量 verify-frs.py 仍因原有 FRS-0077 场景与证据数量不符而未通过，本次没有改动该需求。

## 清理恢复与凭据一致性

### FIX-09 清理中断

调度器先回收超时任务，再领取到期任务。MEMBER 先匹配当前 Realm 修订再取前 50 条。旧修订任务保留隔离，不会自动迁移。TABLE_PURGE 领取后超过 5 分钟未确认会占用一次重试额度，第 8 次超时后转 FAILED，继续保留路径。存储异常只记录异常类型，避免泄露签名 URL。

IcebergRestCatalogApiTests 删除部分真实元数据文件后注入失败，验证路径复用返回 409。随后模拟目录已删除但确认丢失，验证重试成功、旧确认被拒绝、同名重建表不受影响。SideEffectOutboxTests 验证反复超时耗尽额度。这里通过控制领取与确认时序模拟进程中断，未强杀生产进程。

人工恢复时，先在 lakehouse_side_effect_outbox 核对 TABLE_PURGE 的 id、状态、attempt、更新时间和错误。确认没有在途删除、原表身份已不存在、目录未复用、Catalog 版本和存储映射未变化，且任务仍属于当前活跃域和修订。任一条件不满足时保留隔离。排除临时故障后，由授权 DBA 在事务内按原 id、类型、FAILED 状态、attempt 和更新时间做条件更新，仅将状态改为 NEW、next_retry_at 设为 0，影响行数必须为 1。保留原 attempt、载荷和修订，让调度器重新校验并执行。禁止直接删除目录。

### CHECK-12 密钥轮换

RoleScopeTests 使用受限 OAuth 令牌对自身和管理员尝试轮换与重置密钥，开启鉴权时返回 403，停用鉴权后受限令牌返回 401。原密钥摘要、客户端和版本保持不变。普通管理员路径通过。RealmStorageTests 验证服务层在读取主体前拒绝受限身份。此项增加纵深防护，未复现原 HTTP 接口越权成功。

### CHECK-13 Realm 修订

存储运行时在读取缓存前和签发后复核当前域状态及修订。RealmDirectoryLiveTests 在两个 MEMBER 实例预热测试凭据，验证暂停后均拒绝旧上下文、恢复后新修订无法命中旧缓存，以及 50 条旧任务未阻塞当前修订的清理。旧缓存允许按 TTL 淘汰，已交付客户端的票据有效期仍由存储端控制。

### 回归结果

JDK 17 定向回归 123 项，122 项通过，1 项缺少 MinIO 环境跳过。启动隔离 MinIO 后重跑 RoleScopeTests 和 RealmStorageTests 共 16 项全部通过，覆盖跳过项。MySQL 8.0 和 PostgreSQL 16 各通过 1 项多实例集成测试。各组覆盖有重合，不累加。未使用真实云账号。

## 双库真实进程恢复

关联 FRS-0009、FRS-0132、FRS-0137、FRS-0138。使用 JDK 17、MySQL 8.0.46 和 PostgreSQL 16.16。每轮新建仅绑定本机的容器，测试后删除容器及其数据卷。两个 Catalog JVM 共享一个物理库，分别通过独立 TCP 代理连接。对象和签发端点使用本机 moto S3 和测试 STS，不能据此认定真实公有云验收通过。

### 跨实例作废

在 `03f4b31` 上，两种数据库均复现同一问题。B 预热后，A 执行目录凭据作废并返回成功，B 仍可返回原 Paimon、Iceberg 票。Lance 此路径没有复用旧票。直接撤销 USE_CREDENTIAL 可正常阻断访问。

V24 为目录新增独立的 `credential_epoch`。作废持有目录行锁递增代数，缓存键包含代数，签发后复核已提交状态。[并发回归](v24-realm-pressure.md) 后，显式只读 READ_COMMITTED 事务复用当前连接，其余路径保留独立复核。目录配置版本保持不变，避免干扰已排队的物理清理。回执只统计当前实例清除的条数。其他实例的旧条目到淘汰前可能仍占用缓存，但不会被新请求复用。云端已签发的票仍由提供方控制。

升级时先停旧服务，再迁移各物理库并启动新版。不能依靠 V23 实例执行新作废语义。此次在 SINGLE 库由 V23 创建三格式目录及各一张 orders 表，停机升级 V24，核对原表、初始代数 0，启动第二个 V24 实例。未演练跨版本混跑或托管 Realm 在线切换。

| 场景 | MySQL | PostgreSQL | 判定依据 |
| --- | --- | --- | --- |
| 存量升级及三格式取票 | 通过 | 通过 | A 撤权和停用后 B 返回 403，恢复可取票。作废后无旧票命中 |
| STS 在途签发 | 通过 | 通过 | 暂停 B 的 STS 响应，A 作废后放行，三个协议均拒绝旧请求，下一次重新签发 |
| Paimon 物理删除后终止 | 通过 | 通过 | 对象端执行删除但尚未返回时，按租约 PID 对持有者发送 SIGKILL。幸存者等租约自然到期后接管 |
| Iceberg 物理删除后断连 | 通过 | 通过 | 切断存活实例所有数据库连接并拒绝新连接，管理请求失败，恢复网络后同一进程可读并完成重放 |
| Lance 注销及相邻路径保护 | 通过 | 通过 | 注销不创建物理清理任务，两次故障恢复后仍可读到原对象及对应相邻前缀的保护对象 |

两条物理清理记录都从 SENDING、attempt=1 收敛到同一行 CONFIRMED、attempt=2，栅栏令牌递增。为缩短测试，仅将测试行的 updated_at 回拨 310 秒越过五分钟回收窗口，未改租约或数据库时钟。验证的是重复投递后结果一致，外部删除调用可能多次执行。

### Spark 清理重放

两种数据库分别在 Spark 3.5 和 4.1 下运行 Paimon、Iceberg、Lance 实表，共 12 组。Spark 使用 local[2] 和临时本地仓库。清理完成写入检查点后以退出码 73 强制终止，另起 JVM 重放同一 SQL。通过 POSIX 目录权限制造部分文件删除失败，恢复权限后重复执行清理。逐个比对有效文件、主表 1 至 7 和对照表 99。Paimon、Iceberg 清除过期孤儿，Lance 保留未验证的新文件。此项验证 Spark 执行进程恢复，服务端租约与断连由上表单独验证。

### 复验步骤

提前在独立工作目录打包 `03f4b31` 服务端作为 V23_JAR，当前工作区打包新版服务端。准备本地 mysql:8.0、postgres:16 镜像、Python moto[server] 5.1.22 和两版 Spark 离线 Maven 依赖。使用普通用户运行以验证文件权限。

```bash
set -e
mvn -B -pl :lakehouse-rest-server -am package -Dfrontend.skip=true -DskipTests
for vendor in mysql postgresql; do
  python3 scripts/test-process-recovery.py --vendor "$vendor" --from-v23 "$V23_JAR"
  SPARK_VERSIONS="3.5 4.1" python3 scripts/test-process-recovery.py --vendor "$vendor" --maintenance
done
```

### 配套回归

V24 定向 Maven 回归共 82 项，首次通过 81 项，跳过 1 项需要本地 MinIO 的用例。启用独立 MinIO 后重跑 RealmStorageTests、RoleScopeTests 共 16 项全部通过，包含该跳过项。Realm CLI 离线检查 4 项通过。两份 V24 维护日志各包含 6 次 PARTIAL_DELETE_OK、6 次 RECOVERY_OK 和 1 次 MAINTENANCE_DB_OK。
