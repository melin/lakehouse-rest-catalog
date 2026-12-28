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
