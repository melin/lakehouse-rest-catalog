# P1 需求复核与开发验收计划

基线 [41e4464](https://github.com/melin/lakehouse-rest-catalog/commit/41e4464) · [需求台账](../../FRS.md#待验收复核) · [场景证据](acceptance.md)

本轮将台账“其余模块”作为建议的 P1 范围。62 条中 [FRS-0020](acceptance.md#frs-0020) 已通过，以下逐项安排 61 条、67 个未通过场景。P0 的 [0075](acceptance.md#frs-0075)、[0078](acceptance.md#frs-0078) 仍等真实云资源。31 条待规划需求不属于本次复核。

本轮做静态复核，未重新运行产品测试。按尚需的主要工作分类，1 条开发、2 条定界、21 条补测、32 条联调、5 条外部环境验收。后 58 条均缺完整证据，复验发现行为不符时再转为开发。代码入口用于定位，点击编号可看完整未通过场景和原始依据。

## 当前进度

[第一批 13 条已通过](p1-catalog-acceptance.md)。0042 按直接分区键精确求值，0045 只对视图提供改名，0057 由原生客户端维护版本标签。[第二批 7 条已通过](p1-coordination-acceptance.md)，覆盖 V14 升级、双实例调度、接管与事件恢复。[第三批 13 条已通过](p1-warehouse-acceptance.md)，包含两版 Spark 三格式读写、血缘和两版 Flink 双格式写入。[第四批 9 条已通过](p1-quality-acceptance.md)，覆盖数据质量与写入恢复。[第五批 11 条已通过](p1-scan-console-acceptance.md)，覆盖扫描、预览与控制台。[第六批 3 条已通过](p1-maintenance-acceptance.md)，包括分发包与三格式维护。累计通过 57/62，剩余 5 条、5 个场景，等待真实集群联调及外部发布验收。以下保留复核时的建议与估算。

## 先处理的三个决定

1. **0042 按项目精确过滤要求开发。** [Paimon 协议副本](../../spec/rest-catalog-open-api-paimon.yaml#L1161)允许结果超集，当前 listByFilter 只按名称模式收窄，符合该协议下限。[项目规范](../../openspec/specs/paimon/spec.md#requirement-分区与统计)要求精确命中。先保存 Paimon 2.1 客户端谓词样本，以官方客户端求值结果作对照。复用可用的谓词解析和类型转换能力，避免自行解释任意表达式。保留无谓词与名称过滤行为，验证谓词和名称取交集、过滤后分页及统计一致。对未知谓词先测客户端兼容性，再约定明确错误或兼容模式，禁止将超集结果计作精确匹配。
2. **0045 建议按资源拆分。** 保留视图改名，函数只承诺当前协议的定义维护与删除。若采纳，先同步 OpenSpec 中按对象划分的场景，再测试。若要求函数改名，则另评估路由、同名冲突、权限及旧名失效。
3. **0057 建议区分标签维护者。** 由原生客户端维护标签，服务端只读定位。补客户端与 REST 的交叉验证，保留 REST 拒写。若改为服务端维护，需另设计写授权和版本并发控制。此处指 Lance 版本标签，与治理标签独立。

## 建议顺序与工作量

以数据正确性、故障影响和环境复用安排先后。按一名熟悉仓库的开发者估算共 **31–50 人日**，未计资源等待、新增写接口及复验新发现的缺陷。第一批先提交 0042 的反例与实现，0045、0057 在边界确认前保持待验收。同步准备双库、引擎与集群环境。

| 顺序 | 需求 | 未通过场景 | 估算人日 |
| --- | ---: | ---: | ---: |
| 1 目录协议与数据正确性 | 13 | 13 | 6–10 |
| 2 存量库与多实例一致性 | 7 | 7 | 5–8 |
| 3 真实表读写与血缘 | 13 | 15 | 6–9 |
| 4 数据质量与写入恢复 | 9 | 13 | 5–8 |
| 5 扫描、预览与控制台 | 11 | 11 | 4–7 |
| 6 维护与交付环境 | 8 | 8 | 5–8 |

## 1 目录协议与数据正确性

优先处理 0042，同时冻结 0045、0057 的验收边界。先在本地构造最小反例，再补协议回归。

| 需求与原记录 | 主任务 | 代码或测试入口 | 开发与验收条件 |
| --- | --- | --- | --- |
| [FRS-0042 分区与统计](acceptance.md#frs-0042) | 开发 | [PartitionService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/PartitionService.java) | 在分页前按分区字段类型求值，先覆盖等值、范围、组合和空值。对照独立期望集核对多页结果和统计，非法表达式明确报错。 |
| [FRS-0041 表结构与快照提交](acceptance.md#frs-0041) | 补测 | [TableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)、[TableMetadataService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableMetadataService.java) | 两个客户端基于同一版本交错提交，核对冲突响应及重载后的 schema、快照和最新指针，失败方不得覆盖赢家。 |
| [FRS-0040 表类型与位置](acceptance.md#frs-0040) | 补测 | [TableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)、[Paths](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/support/Paths.java) | 逐表型覆盖分配路径、显式外部路径和越界注册，拒绝后重查无残留表。 |
| [FRS-0035 目录生命周期](acceptance.md#frs-0035) | 补测 | [ManagementCatalogService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ManagementCatalogService.java)、[StorageConfigs](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/StorageConfigs.java) | 对空白名、保留名、重名和非法仓库位置逐项核对错误及目录数量。 |
| [FRS-0036 目录属性与默认值](acceptance.md#frs-0036) | 补测 | [PaimonRestCatalogApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)、[IcebergRestCatalogApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java) | 修改目录默认值前后各建一表，核对旧表不变、新表继承、显式配置优先。 |
| [FRS-0039 配置发现与数据库管理](acceptance.md#frs-0039) | 补测 | [DatabaseService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/DatabaseService.java)、[Paging](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/Paging.java) | 两目录放入同名数据库，以小页遍历到末页，核对集合、重复项和目录隔离。 |
| [FRS-0043 分支与快照标签](acceptance.md#frs-0043) | 补测 | [BranchService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/BranchService.java)、[TagService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TagService.java) | 删除分支及快照标签后，重查同名治理标签仍在，其他引用不变。 |
| [FRS-0044 消费者进度](acceptance.md#frs-0044) | 补测 | [ConsumerService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/ConsumerService.java) | 两个消费者交错推进及重置，逐次对比各自的下一快照。 |
| [FRS-0045 视图与函数](acceptance.md#frs-0045) | 定界 | [ViewService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/ViewService.java)、[FunctionService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/FunctionService.java) | 分开验收视图替换、改名、删除与函数定义增改删。验证失效名称及重复请求，函数改名建议留作扩展。 |
| [FRS-0046 实验性语义视图](acceptance.md#frs-0046) | 补测 | [SemanticViewService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/SemanticViewService.java) | 提交缺失、空串及纯空格的格式或内容，拒绝后重读原定义。 |
| [FRS-0052 视图与函数投影](acceptance.md#frs-0052) | 补测 | [IcebergFunctionService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergFunctionService.java)、[IcebergViewService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergViewService.java) | 对照 Iceberg 函数 list/load 与写入拒绝，确认失败后映射不变，区分可写视图。 |
| [FRS-0057 表标签与版本引用](acceptance.md#frs-0057) | 定界 | [LanceTagService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTagService.java)、[LanceTagApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceTagApiTests.java) | 用原生客户端新建、移动、删除标签，每步通过 REST 查询目标版本，同时维持服务端拒写断言。 |
| [FRS-0170 接口文档与兼容检查](acceptance.md#frs-0170) | 补测 | [ApiDocEndpointTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ApiDocEndpointTests.java)、[verify-management-contract.py](../../scripts/verify-management-contract.py) | 从四组公开契约生成路由对照表，补 Paimon 和管理端错误码、未实现操作及文档声明核对。 |

## 2 存量库与多实例一致性

先锁定数据库迁移和时钟基线，再注入双实例故障。可在第一批期间准备隔离数据库。

| 需求与原记录 | 主任务 | 代码或测试入口 | 开发与验收条件 |
| --- | --- | --- | --- |
| [FRS-0163 数据库初始化与升级](acceptance.md#frs-0163) | 联调 | [FlywayBaselineTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java) | H2、MySQL、PostgreSQL 跑空库初装、存量升级至 V14、重复启动，复查历史数据和迁移历史，记录耗时与锁等待。 |
| [FRS-0160 实体映射与唯一性](acceptance.md#frs-0160) | 联调 | [AuditedEntity](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/domain/entity/AuditedEntity.java)、[FlywayBaselineTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java) | 在 MySQL 和 PostgreSQL 写入同标识、摘要冲突样本，核对唯一索引、回滚及重启后标识稳定性。 |
| [FRS-0137 租约与失效接管](acceptance.md#frs-0137) | 联调 | [SchedulerLease](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SchedulerLease.java)、[DatabaseClock](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/support/DatabaseClock.java) | 使用数据库时钟记录申请、续约、释放、过期及新持有者接管，断言旧持有者更新被拒。 |
| [FRS-0136 多实例调度](acceptance.md#frs-0136) | 联调 | [OptimizationDispatcher](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationDispatcher.java)、[OptimizationApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) | 两副本竞争同一窗口，终止持有者后检查接管及有效批次数，排除双派发。 |
| [FRS-0138 外部副作用幂等](acceptance.md#frs-0138) | 联调 | [SideEffectOutbox](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutbox.java)、[SideEffectOutboxDispatcher](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SideEffectOutboxDispatcher.java) | 在事务提交后和外部成功但回执未落库时分别重启，按业务键核对重试次数与最终副作用。 |
| [FRS-0139 领域事件与监听](acceptance.md#frs-0139) | 补测 | [CatalogEventPublisher](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/CatalogEventPublisher.java)、[AuditEventPersistListener](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/event/AuditEventPersistListener.java) | 注册匹配、非匹配及抛错监听器，分别提交和回滚，检查审计持久化、监听隔离与主操作结果。 |
| [FRS-0131 扫描策略与参数控制](acceptance.md#frs-0131) | 补测 | [ExecutionClusterService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClusterService.java)、[ExecutionClusterApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java) | 覆盖并发 1、50 及超时 300、86400 秒的端点值与相邻越界值，拒绝后复查原配置。 |

## 3 真实表读写与血缘

复用独立服务与临时文件仓库。Spark 3.5、4.1 的报告分别归档，Flink 1.20、2.3 单独确认实际执行数。

| 需求与原记录 | 主任务 | 代码或测试入口 | 开发与验收条件 |
| --- | --- | --- | --- |
| [FRS-0084 扩展加载与路由](acceptance.md#frs-0084) | 联调 | [ManagementSparkExtensions](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/ManagementSparkExtensions.scala)、[ManagementSqlExecutionTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/ManagementSqlExecutionTests.scala) | 交换管理扩展和原生扩展顺序，在同一会话核对目标目录路由及其他目录原生 SQL。 |
| [FRS-0085 Paimon 实表读写](acceptance.md#frs-0085) | 联调 | [PaimonTableDdlTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PaimonTableDdlTests.scala)、[TableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java) | 两版 Spark 通过 REST 建库、建主键分区表并写入，关闭会话后重新读取并核对主键与分区。 |
| [FRS-0047 托管表物化](acceptance.md#frs-0047) | 联调 | [TableMetadataService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableMetadataService.java)、[TableMetadataMaterializationTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TableMetadataMaterializationTests.java) | 复用 0085 的物化仓库，以新引擎进程打开最新指针，核对实际文件与行值。 |
| [FRS-0086 Iceberg 实表读写](acceptance.md#frs-0086) | 联调 | [IcebergTableDdlTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/IcebergTableDdlTests.scala)、[IcebergTableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java) | 两版 Spark 建 Iceberg 表并写入，核对重读行集、分区变换和提交快照。 |
| [FRS-0053 分区与统计展示](acceptance.md#frs-0053) | 联调 | [IcebergPartitions](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPartitions.java)、[IcebergTableView.vue](../../lakehouse-rest-console/src/views/IcebergTableView.vue) | 复用 0086 的两个快照，切换选中版本，对比控制台统计与对应文件清单。 |
| [FRS-0087 Lance 实表读写](acceptance.md#frs-0087) | 联调 | [LanceCatalogLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LanceCatalogLiveTests.scala)、[LanceTableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java) | 两版 Spark 连接 Lance 执行建表、读写、维护，覆盖缺库及不支持操作，重读确认无意外修改。 |
| [FRS-0055 表声明与客户端建表](acceptance.md#frs-0055) | 联调 | [LanceTableService](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)、[LanceVersionApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java) | 补 Lance 原生客户端建表并重开数据集，核对详细描述、版本与数据，不能用 declare 替代。 |
| [FRS-0088 Flink 连接 Paimon](acceptance.md#frs-0088) | 联调 | [LakehouseRestFlinkCatalogs](../../lakehouse-rest-flink/shared/src/main/java/io/github/melin/lakehouse/rest/flink/LakehouseRestFlinkCatalogs.java)、[PaimonFlinkSqlTests](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/PaimonFlinkSqlTests.java) | 配置 Flink 服务地址，两版写入相同主键，重查更新行与服务端主键定义。 |
| [FRS-0089 Flink 连接 Iceberg](acceptance.md#frs-0089) | 联调 | [LakehouseRestFlinkCatalogs](../../lakehouse-rest-flink/shared/src/main/java/io/github/melin/lakehouse/rest/flink/LakehouseRestFlinkCatalogs.java)、[IcebergFlinkSqlTests](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/IcebergFlinkSqlTests.java) | 两版 Flink 连续提交 Iceberg 两批数据，核对可见行和服务端快照元数据。 |
| [FRS-0113 Spark 读写关系采集](acceptance.md#frs-0113) | 联调 | [LineageExtractor](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)、[LineageLiveServerTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala) | 两版 Spark 运行覆盖写，按运行 ID 对照 SQL 与实际来源、目标，避免仅凭计划断言。 |
| [FRS-0114 列依赖解析](acceptance.md#frs-0114) | 补测 | [LineageExtractor](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractor.scala)、[LineageExtractorTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractorTests.scala) | 添加别名碰撞和来源未知算子，断言不生成虚构列边，其他可归因列仍保留。 |
| [FRS-0115 异步上报与故障隔离](acceptance.md#frs-0115) | 补测 | [LineageReporter](../../lakehouse-rest-spark/lakehouse-rest-spark-common/src/main/java/io/github/melin/lakehouse/rest/spark/lineage/LineageReporter.java)、[LineageReporterTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageReporterTests.scala) | 注入延迟、超时和重试，核对主作业成功以及每次投递使用同一运行 ID。 |
| [FRS-0027 运行快照](acceptance.md#frs-0027) | 联调 | [LineageService](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/LineageService.java)、[LineageLiveServerTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala) | 两版 Spark 执行 INSERT → MERGE → 再写入，比较首次运行列边快照，变更隐藏策略后复查可见性。 |

## 4 数据质量与写入恢复

规则及 API 反例可以提前做，真实提交验收复用第三批环境。按格式、版本和故障点记录主表与隔离表引用。

| 需求与原记录 | 主任务 | 代码或测试入口 | 开发与验收条件 |
| --- | --- | --- | --- |
| [FRS-0017 运行回写](acceptance.md#frs-0017) | 补测 | [QualityRunController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)、[DataPolicyApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java) | 多规则结果换序重报应幂等，缺任一快照规则的成功结果应拒绝，复核持久化内容。 |
| [FRS-0016 批次判定](acceptance.md#frs-0016) | 补测 | [QualityBatch](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)、[QualityRuleContractTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java) | 同一行命中 FLAG 和 DROP，逐规则分别计数，批次违规及丢弃各一次。零行输入单独验证 NO_DATA 和空通过率。 |
| [FRS-0122 完整性与有效性](acceptance.md#frs-0122) | 补测 | [QualityRuleContract](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java)、[QualityRuleContractTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/QualityRuleContractTests.java) | 补跨列类型错误与非法有效性表达式，验证规则不能发布且已生效版本不变。 |
| [FRS-0124 逐规则统计与质量结论](acceptance.md#frs-0124) | 补测 | [QualityResultChecks](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityResultChecks.java)、[QualityRuleContract](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/QualityRuleContract.java) | 构造通过、失败和跳过混合批，复算分母及质量结论，独立核对主表和隔离表提交状态。 |
| [FRS-0021 写入阻断与隔离](acceptance.md#frs-0021) | 联调 | [QualityEnhancedTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala)、[MultiFormatQualityLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatQualityLiveTests.scala) | Iceberg、Lance 主表提交后丢失响应，核对 UNKNOWN、仅补主表引用、隔离引用不变和重报零新提交。 |
| [FRS-0125 批量写入与响应丢失](acceptance.md#frs-0125) | 联调 | [QualityBatch](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityBatch.scala)、[QualityEnhancedTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/QualityEnhancedTests.scala) | 两版 Spark × 三格式逐一跑 FLAG、DROP、FAIL、隔离，注入提交后回写超时，逐表核对行数及新增提交次数。 |
| [FRS-0018 自动巡检](acceptance.md#frs-0018) | 联调 | [QualityRunController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityRunController.java)、[QualityProfileWorker](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/QualityProfileWorker.scala) | 拒绝错格式及越界版本。固定后追加一行，旧版读 2 行、新版读 3 行、失效版本报 ERROR，巡检不写表。 |
| [FRS-0022 三格式表级巡检计划](acceptance.md#frs-0022) | 联调 | [QualityScheduleController](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityScheduleController.java)、[QualityScheduleService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/QualityScheduleService.java) | 两个管理员并发编辑，旧版本返回 409，页面保留最新计划。部署配置只读，直接请求修改也被拒绝。 |
| [FRS-0126 巡检派发与控制台](acceptance.md#frs-0126) | 联调 | [QualityProfileScheduler](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityProfileScheduler.java)、[QualityProfileDispatch](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/QualityProfileDispatch.java) | 分别模拟无执行器、派发超时、重试，记录同窗口固定版本及控制台启停和运行详情，未执行不得显示成功。 |

## 5 扫描、预览与控制台

先做服务端反例，再用独立浏览器上下文验收。保留脱敏网络记录及操作前后状态。

| 需求与原记录 | 主任务 | 代码或测试入口 | 开发与验收条件 |
| --- | --- | --- | --- |
| [FRS-0031 多格式元数据扫描和标签迁移](acceptance.md#frs-0031) | 补测 | [LanceGovernanceSchema](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceGovernanceSchema.java)、[SensitivityScanService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivityScanService.java) | 混合正常、丢失及损坏 manifest 的 Lance 表，核对 tablesFailed 和正常表仍完成扫描。 |
| [FRS-0107 探测与分类分级](acceptance.md#frs-0107) | 补测 | [SensitivityDetectors](../../lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/src/main/java/io/github/melin/lakehouse/rest/scan/SensitivityDetectors.java)、[SensitivityScorer](../../lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/src/main/java/io/github/melin/lakehouse/rest/scan/SensitivityScorer.java) | 用仅注释命中、自定义类型白名单内外及阈值两侧样本，核对候选与自动生效结果。 |
| [FRS-0099 预览读取器](acceptance.md#frs-0099) | 联调 | [PaimonPreviewTable](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewTable.java)、[IcebergPreviewTable](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTable.java) | Paimon、Iceberg 真实表逐列核对类型、空值和投影，检查不支持读取方式的提示。 |
| [FRS-0100 分区过滤与采样](acceptance.md#frs-0100) | 联调 | [PartitionPlanner](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PartitionPlanner.java)、[TablePreviewService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java) | 组合分区裁剪、普通列过滤与采样，逐行检查谓词以及返回上限。 |
| [FRS-0101 游标和读取上限](acceptance.md#frs-0101) | 联调 | [PreviewCursorCodec](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PreviewCursorCodec.java)、[TablePreviewService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java) | 小页连续读到预算耗尽，按主键去重核对上下文、截断原因和结束条件。 |
| [FRS-0090 控制台托管与连接自检](acceptance.md#frs-0090) | 联调 | [SettingsView.vue](../../lakehouse-rest-console/src/views/SettingsView.vue)、[ConsoleApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java) | 切换可达与不可达地址，检查诊断请求指向新地址且展示正确失败原因。 |
| [FRS-0092 三格式目录浏览](acceptance.md#frs-0092) | 联调 | [BrowseView.vue](../../lakehouse-rest-console/src/views/BrowseView.vue)、[IcebergBrowseView.vue](../../lakehouse-rest-console/src/views/IcebergBrowseView.vue) | 三格式逐级打开目录、库、表与详情，核对路由编码、请求路径及返回对象。 |
| [FRS-0094 列表自动刷新](acceptance.md#frs-0094) | 补测 | [composables/index.js](../../lakehouse-rest-console/src/composables/index.js)、[autoRefresh.js](../../lakehouse-rest-console/src/utils/autoRefresh.js) | 使用可控延迟及模拟时钟，切换页码和筛选后倒序回包，卸载后验证定时器已停止。 |
| [FRS-0095 目录配置及并发编辑](acceptance.md#frs-0095) | 联调 | [CatalogDetailView.vue](../../lakehouse-rest-console/src/views/CatalogDetailView.vue)、[ManagementApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java) | 两个浏览器上下文交错修改概览、存储和默认值，检查冲突提示及落库结果。 |
| [FRS-0097 表详情与操作保护](acceptance.md#frs-0097) | 联调 | [TableView.vue](../../lakehouse-rest-console/src/views/TableView.vue)、[IcebergTableView.vue](../../lakehouse-rest-console/src/views/IcebergTableView.vue) | 三格式对照结构、分区、快照及配置入口，取消危险操作后确认未发修改请求。 |
| [FRS-0141 增量读取和分页](acceptance.md#frs-0141) | 联调 | [ConsoleEventService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleEventService.java)、[EventsView.vue](../../lakehouse-rest-console/src/views/EventsView.vue) | 按时间及类别切换筛选和翻页，对照事件 ID 全集、顺序及无重漏。 |

## 6 维护与交付环境

提前申请隔离资源。先本地验证分发包，再使用可销毁数据集验收维护和发布。没有相应环境时按项保留待验收。

| 需求与原记录 | 主任务 | 代码或测试入口 | 开发与验收条件 |
| --- | --- | --- | --- |
| [FRS-0162 JDK 17 与分发包](acceptance.md#frs-0162) | 联调 | [release.xml](../../lakehouse-rest-spring-parent/lakehouse-rest-server/assembly/release.xml)、[server.sh](../../lakehouse-rest-spring-parent/lakehouse-rest-server/assembly/bin/server.sh) | JDK 17 激活 release，解压核对脚本、配置及依赖，启动服务并加载控制台。 |
| [FRS-0130 集群类型与探活](acceptance.md#frs-0130) | 环境 | [ExecutionClusterProbeService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClusterProbeService.java)、[ExecutionClusterApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java) | 自建集群、EKS 和 AKS 分别验证认证成功与失败、探活失败阶段及界面提示。 |
| [FRS-0134 优化任务执行](acceptance.md#frs-0134) | 环境 | [OptimizationJobService](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/OptimizationJobService.java)、[OptimizerJob](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/submit/OptimizerJob.java) | 真实 Spark 集群运行和取消优化任务，核对无权回调不变更状态、合法回调与详情一致。 |
| [FRS-0132 维护动作与格式适配](acceptance.md#frs-0132) | 联调 | [PaimonProcedures](../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/PaimonProcedures.java)、[IcebergProcedures](../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/IcebergProcedures.java) | 在隔离 Paimon、Iceberg 表维护前后核对行集、文件数、保留快照及孤儿文件，检查未选范围不变。 |
| [FRS-0135 Lance 维护](acceptance.md#frs-0135) | 联调 | [LanceProcedures](../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/LanceProcedures.java)、[TableOptimizerJob](../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/TableOptimizerJob.java) | 在 Lance 实表分别执行 OPTIMIZE 和 VACUUM，对照版本、文件统计及数据完整性。 |
| [FRS-0165 双架构镜像发布](acceptance.md#frs-0165) | 环境 | [build-image.sh](../../scripts/build-image.sh) | 手工指定测试标签并通过 PUSH=1 脚本发布 ACR，回读 amd64、arm64 两个清单和摘要。 |
| [FRS-0166 共享仓库持久化](acceptance.md#frs-0166) | 环境 | [warehouse-pvc.yaml](../../deploy/kubernetes/warehouse-pvc.yaml)、[lakehouse-rest.yaml](../../deploy/kubernetes/lakehouse-rest.yaml) | 用独立 Longhorn RWX 卷核对原挂载路径和迁移前清单，跨节点读写，卸载测试应用后检查卷与数据保留。 |
| [FRS-0167 滚动升级与服务探针](acceptance.md#frs-0167) | 环境 | [lakehouse-rest.yaml](../../deploy/kubernetes/lakehouse-rest.yaml) | 在测试命名空间滚动升级，记录新旧 Pod 时序、探针和 NodePort 连续请求，检查控制台及鉴权行为。 |

## 如何判定通过

- 每次保存提交号、环境与版本、命令、实际执行数、跳过数、运行标识和脱敏断言。真实表保留快照或版本、提交次数和读回结果。零执行、跳过及只有源码的用例继续待验收。
- [LineageLiveServerTests](acceptance.md#frs-0027) 已有 MERGE 链路，[MultiFormatQualityLiveTests](acceptance.md#frs-0021) 已有主表丢响应及固定版本断言，先定向复跑。Flink 需配置测试服务的 `-De2e.management.url` 并检查实跑数。0077 的对象探针不替代 0085–0087 的实表读写。
- 故障注入、数据清理和发布使用独立资源。某环境不可用时单列阻塞项，其他组合继续执行。环境验收计划不触发镜像发布、集群升级或卷操作。
- 每批逐场景更新 [验收记录](acceptance.md) 和 [FRS](../../FRS.md)，仅在契约变化时同步正式规范。运行 `python3 scripts/verify-frs.py` 和 `openspec validate --specs --strict --no-interactive`，确认需求计数与场景一致。
