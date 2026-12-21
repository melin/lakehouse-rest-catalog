# Paimon、Iceberg、Lance 功能支持矩阵

[需求台账](../../FRS.md) · [正式规格](../../openspec/specs) · [接入指南](../integration/README.md) · [验收记录](acceptance.md)

按 [39ce955](https://github.com/melin/lakehouse-rest-catalog/commit/39ce9550cd2e78121cbc8622106f9accc399f620) 的实现、测试断言和已有验收记录复核，补入[原生 Lance 本地实表验收](lance-preview.md)及[三格式字段身份复验](schema-governance.md)。未访问云资源。已补入 [Spark 远程扫描验收](spark-remote-scan.md)。183 项中 171 项已完成，7 项待验收，1 项待规划，4 项已取消。正式场景通过 318/325。下表按用户操作拆分，编号链接直达验收记录或规划决策。

**选型结论**　三个格式都已有 Spark 实表读写、受管 Spark 策略、批量质量、运行血缘和资产检索。本地服务端预览覆盖三格式。需要 Flink 血缘时选 Paimon 或 Iceberg。需要 Lance 数据集时使用原生 Namespace，客户端负责数据文件和清单。Paimon 内的 `lance-table` 不计作原生 Lance 验收。

**读表方式**　“实测”有对应实表或运行记录。“支持”按现有接口和测试范围判断。“共享”表示复用平台服务，不能推导每种格式均有独立端到端验收。“限”标出约束。“缺证”表示未找到对应组合的实测。“无”指仓库当前没有该入口。“不适用”表示协议模型不同。待验收与待规划沿用 FRS 状态。差异不自动转为新增需求。

## 目录、协议与表生命周期

对照 [Paimon](../../openspec/specs/paimon/spec.md)、[Iceberg](../../openspec/specs/iceberg/spec.md)、[Lance](../../openspec/specs/lance/spec.md) 各自的实现及回归链接。按目录格式路由，协议不匹配时拒绝。下表区分协议提交、引擎写文件和控制台操作。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 目录配置、默认属性、格式校验 | 共享 | 共享 | 共享 | [0004](acceptance.md#frs-0004) [0035](acceptance.md#frs-0035) [0036](acceptance.md#frs-0036) |
| 发现与命名空间 | warehouse、数据库 | 端点发现、多级 namespace | parent 与标识符层级 | [0039](acceptance.md#frs-0039) [0048](acceptance.md#frs-0048) [0054](acceptance.md#frs-0054) |
| 建表与外部资产 | 表种类及指定位置 | 建表、注册已有元数据 | 声明位置、客户端建数据集、注册已有数据 | [0006](acceptance.md#frs-0006) [0040](acceptance.md#frs-0040) [0049](acceptance.md#frs-0049) [0055](acceptance.md#frs-0055) |
| 改名与移除 | 改名保留位置 | 改名保留位置、可卸载 | 支持改名和注销保留文件，DropTable 不支持 | [0005](acceptance.md#frs-0005) [0006](acceptance.md#frs-0006) [0049](acceptance.md#frs-0049) [0058](acceptance.md#frs-0058) |
| 结构演进 | 提交新 schema | 提交新 schema ID | 限客户端清单，Spark ADD COLUMNS 被拒 | [0041](acceptance.md#frs-0041) [0050](acceptance.md#frs-0050) [0056](acceptance.md#frs-0056) [0087](acceptance.md#frs-0087) |
| 版本与并发提交 | 快照、托管物化与故障记录 | 元数据指针、提交前置条件 | 版本清单、单表建版本及批删版本 | [0041](acceptance.md#frs-0041) [0047](acceptance.md#frs-0047) [0050](acceptance.md#frs-0050) [0056](acceptance.md#frs-0056) |
| Iceberg 多表事务 | 不适用 | 支持原子提交 | 不适用 | [0051](acceptance.md#frs-0051) |
| Lance 批量创建版本 | 不适用 | 不适用 | 待规划，未启用 | [0059](backlog-review-plan.md#frs-0059) |
| 分区与统计 | 分区谓词、文件与记录数 | 按快照规划文件、分区统计 | 限版本及分片信息，无同类快照分区页 | [0042](acceptance.md#frs-0042) [0053](acceptance.md#frs-0053) [0097](acceptance.md#frs-0097) |
| 版本引用 | 分支、快照标签 | 随表元数据管理 refs | 限读取客户端标签和版本引用，服务端拒写标签 | [0043](acceptance.md#frs-0043) [0050](acceptance.md#frs-0050) [0057](acceptance.md#frs-0057) |
| 消费者进度 | 支持 | 不适用 | 不适用 | [0044](acceptance.md#frs-0044) |
| 视图与函数 | 视图管理、函数增改删，无函数改名 | 视图管理、函数只读投影 | 无对应协议入口 | [0045](acceptance.md#frs-0045) [0052](acceptance.md#frs-0052) [0058](acceptance.md#frs-0058) |
| 协议语义视图 | 实验性定义存储 | 无 | 无 | [0046](acceptance.md#frs-0046) |

[Lance 版本入口](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceVersionController.java)与[未支持操作处理](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceUnsupportedController.java)分开。FRS-0059 等真实客户端需要 batch-create 后，再验证逐表授权、整批冲突回滚和重试。现有单表建版本、批删版本均不能证明跨表原子创建。

## Schema 演进与治理

[复验方法与 V20 升级要求](schema-governance.md) · [第四批并发验收](schema-concurrency.md)。下表的实测均使用 Spark 3.5.9、4.1.2 和本地 FILE 表。列改名需人工复核表达式，不自动把旧列名替换成新列名。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 同表并发加列与策略竞争 | Spark SQL、REST 实测 | Spark SQL、REST 实测 | 原生客户端改列、REST 发布 | [0179](acceptance.md#frs-0179) |
| 改名并复用原列名 | Spark SQL 实测 | Spark SQL 实测 | Spark 写入，原生客户端改清单 | [0179](acceptance.md#frs-0179) |
| 旧策略、旧标签与历史预览 | 实测拒绝，复核后恢复当前预览 | 同左 | 同左 | [0179](acceptance.md#frs-0179) [0180](acceptance.md#frs-0180) |
| 启用规则申请新质量运行 | 实测冲突与重发 | 同左 | 同左 | [0181](acceptance.md#frs-0181) |
| 旧列映射与新字段隔离 | 显式上报实测 | 同左 | 同左 | [0182](acceptance.md#frs-0182) |
| ABAC 行条件和隐藏列绑定 | 服务端用例 | REST 用例 | 清单夹具 | [0179](acceptance.md#frs-0179) |
| 敏感标签不沿失效列边传播 | 服务端更换目标字段 ID | 共享，未单独验收 | 共享，未单独验收 | [0180](acceptance.md#frs-0180) |
| 同名新表隔离旧运行详情 | 共享，未单独验收 | REST 注销、重建 | REST 注销、重建 | [0182](acceptance.md#frs-0182) |

## 引擎与血缘

[Spark 实表记录](p1-warehouse-acceptance.md)覆盖 3.5.9、4.1.2，使用 Paimon 2.1.0、Iceberg 1.11.0 和 Lance Spark bundle 0.8.0。[0.9.0 复验](lance-preview.md)覆盖两个 Spark 版本及维护任务。[Flink 血缘](p4-flink-lineage.md)覆盖 1.20.5、2.3.0。较早的 Flink SQL 接入报告使用 1.20.1、2.3.0。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| Spark 建表、写入与重读 | 实测主键更新、MERGE | 实测分区写入、历史快照 | 实测声明、写入、重新打开数据集 | [0085](acceptance.md#frs-0085) [0086](acceptance.md#frs-0086) [0087](acceptance.md#frs-0087) |
| Spark 管理 SQL、授权与扩展路由 | 共享 | 共享 | 共享，原生 SQL 仍看连接器 | [0081](acceptance.md#frs-0081) [0082](acceptance.md#frs-0082) [0083](acceptance.md#frs-0083) [0084](acceptance.md#frs-0084) |
| Flink SQL | 实测 | 实测 | 无仓库接入 | [0088](acceptance.md#frs-0088) [0089](acceptance.md#frs-0089) |
| Spark 表边、列边、异步上报 | 实测 MERGE 前后快照独立 | 实测两次写入映射 | 实测 INSERT SELECT | [0113](acceptance.md#frs-0113) [0114](acceptance.md#frs-0114) [0115](acceptance.md#frs-0115) |
| Spark 视图来源 | 限可识别的 View 节点 | 同左 | 同左，非 Lance 原生视图 | [0118](acceptance.md#frs-0118) |
| Flink 列血缘、恢复与重放 | 实测单条 INSERT SELECT | 实测单条 INSERT SELECT | 无 | [0119](acceptance.md#frs-0119) |
| 运行幂等、历史快照、来源授权、图可见性和清理 | 共享 | 共享 | 共享 | [0026](acceptance.md#frs-0026) [0027](acceptance.md#frs-0027) [0028](acceptance.md#frs-0028) [0116](acceptance.md#frs-0116) [0117](acceptance.md#frs-0117) |

Flink 需通过 `FlinkLineage` 提交并确认成功或流式提交。Spark 视图依赖分析计划。旧运行缺少独立列快照时返回 `LEGACY_UNAVAILABLE`。不能据此承诺任意 SQL、任意连接器的自动采集。

## 身份、授权与存储

[三格式策略用例](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)与[凭据刷新](p0-credential-refresh.md)分别验证受管会话和回环对象读取。后者使用合成会话。策略阻止新票，已签发票据受存储侧有效期约束。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 身份、主体、角色、继承、目录授权 | 共享 | 共享 | 共享 | [0001](acceptance.md#frs-0001) [0002](acceptance.md#frs-0002) [0003](acceptance.md#frs-0003) [0037](acceptance.md#frs-0037) [0038](acceptance.md#frs-0038) [0062](acceptance.md#frs-0062) [0063](acceptance.md#frs-0063) [0064](acceptance.md#frs-0064) |
| 登录、OIDC、SSO、组同步、登出 | 共享 | 共享 | 共享 | [0065](acceptance.md#frs-0065) [0066](acceptance.md#frs-0066) [0067](acceptance.md#frs-0067) [0068](acceptance.md#frs-0068) [0069](acceptance.md#frs-0069) [0070](acceptance.md#frs-0070) |
| 引擎令牌交换与长作业续期 | 共享 | 共享 | 共享，区别于对象存储续票 | [0079](acceptance.md#frs-0079) [0080](acceptance.md#frs-0080) |
| 位置限制、来源识别、停用恢复、读写预检 | 共享 | 共享 | 共享 | [0071](acceptance.md#frs-0071) [0072](acceptance.md#frs-0072) [0073](acceptance.md#frs-0073) [0074](acceptance.md#frs-0074) |
| 凭据授权、缓存隔离与作废、内部票和读写隔离 | 共享 | 共享 | 共享 | [0007](acceptance.md#frs-0007) [0008](acceptance.md#frs-0008) [0009](acceptance.md#frs-0009) [0076](acceptance.md#frs-0076) [0168](acceptance.md#frs-0168) |
| 连接器短票 | 实测 token 自动刷新 | 实测 S3 委派刷新 | 限显式 describe 重取 | [0077](acceptance.md#frs-0077) |
| 后端适配与加载 | 按后端 | 按后端 | 限连接器加载，Rust 数据面缺证 | [0169](acceptance.md#frs-0169) |
| 真实云降权、保护后直读与旧票到期 | 待验收 | 待验收 | 待验收 | [0075](acceptance.md#frs-0075) [0078](acceptance.md#frs-0078) |
| 受管 Spark 行过滤、脱敏、隐藏列及别名 | 实测 | 实测 | 实测 | [0010](acceptance.md#frs-0010) [0012](acceptance.md#frs-0012) [0013](acceptance.md#frs-0013) [0014](acceptance.md#frs-0014) [0103](acceptance.md#frs-0103) [0104](acceptance.md#frs-0104) |
| 标签绑定、脱敏决策与 ABAC | 支持 | 支持 | 支持 | [0011](acceptance.md#frs-0011) [0105](acceptance.md#frs-0105) [0106](acceptance.md#frs-0106) |

[后端矩阵](p0-storage-matrix.md)逐项区分 HTTP 转发、引擎加载与真实读写。不能把静态转发计作自动续期，也不能把 Spark 策略推及 Flink 或持有独立存储权限的客户端。

## 控制台、发现与敏感数据

[浏览与扫描](p1-scan-console-acceptance.md)和[历史预览](p2-preview-monitoring.md)使用不同路径。服务端[采样器](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/SensitivitySampler.java)复用[预览服务](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java)，读取器包括 [Paimon](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/preview/PaimonPreviewTableFactory.java) 和 [Iceberg](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPreviewTableFactory.java)，以及[本地原生 Lance](../../lakehouse-rest-spring-parent/lakehouse-rest-native-preview/src/main/java/io/github/melin/lakehouse/rest/lance/preview/LancePreviewTableFactory.java)。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 控制台托管、自检、目录管理、授权和并发编辑 | 共享 | 共享 | 共享 | [0090](acceptance.md#frs-0090) [0091](acceptance.md#frs-0091) [0092](acceptance.md#frs-0092) [0093](acceptance.md#frs-0093) [0094](acceptance.md#frs-0094) [0095](acceptance.md#frs-0095) |
| 仓库浏览、文件下载保护 | 共享授权检查 | 共享授权检查 | 共享授权检查 | [0096](acceptance.md#frs-0096) [0098](acceptance.md#frs-0098) |
| 表详情与操作 | 结构、分区、快照 | 结构、分区、快照 | 版本、结构、属性，无删表按钮 | [0097](acceptance.md#frs-0097) |
| 快照文件清单 | 支持 | 支持 | 无同类接口 | [0098](acceptance.md#frs-0098) |
| 服务端数据预览、行列策略、过滤、采样、续页 | 限原生快照表 | 支持，实测 Parquet | 实测 FILE，按版本续页 | [0177](acceptance.md#frs-0177) [0099](acceptance.md#frs-0099) [0100](acceptance.md#frs-0100) [0101](acceptance.md#frs-0101) [0102](acceptance.md#frs-0102) |
| 历史投影、统计裁剪、超时 | 主键表仅推主键条件 | 限可靠 Parquet 上下界 | 固定版本、超时，无统计裁剪 | [0177](acceptance.md#frs-0177) [0120](acceptance.md#frs-0120) [0121](acceptance.md#frs-0121) |
| 元数据探测、人工复核与标签迁移 | 目录 schema | 目录 schema | 读取最新 manifest 顶层列，坏清单逐表计失败 | [0029](acceptance.md#frs-0029) [0030](acceptance.md#frs-0030) [0031](acceptance.md#frs-0031) [0107](acceptance.md#frs-0107) |
| 进程内值采样 | 限预览可读表 | 限预览可读表 | 实测 FILE，限当前版本 | [0178](acceptance.md#frs-0178) [0108](acceptance.md#frs-0108) |
| 扫描调度、执行路由、回调、传播与结果消费 | 共享 | 共享 | 共享 | [0109](acceptance.md#frs-0109) [0110](acceptance.md#frs-0110) [0111](acceptance.md#frs-0111) [0112](acceptance.md#frs-0112) |
| 资产关键词、相关性、权限和统计 | 实测 | 实测 | 实测，字段依赖 manifest | [0173](acceptance.md#frs-0173) [0174](acceptance.md#frs-0174) [0175](acceptance.md#frs-0175) [0176](acceptance.md#frs-0176) |
| Spark 指定列值扫描、打码回传与重启 | snapshot-id 实测 | snapshot ID 实测 | version 实测 | [0183](acceptance.md#frs-0183) |

[统一搜索](asset-search.md)按权限过滤，统计限当前实例。[第五批大目录复验](asset-search.md#第五批大目录性能对比)覆盖 4,100 张表。分批读取表元数据，按请求复用授权，只保留到页末的候选。Lance 表名与空标签查询跳过清单，物理列搜索每张可见候选表读一次。[双库并发复验](asset-search-load.md)覆盖 MySQL 8.0、PostgreSQL 16 上的 10,100 张表和 24、48 并发。[双实例持续压测](asset-search-soak.md)覆盖每库 15 分钟并发、独立连接池、跨实例撤权与恢复、深页和尾页、Lance 清单更新。云端延迟和跨主机网络仍未验证。[Spark 扫描作业](../../lakehouse-rest-optimizer/src/main/java/io/github/melin/lakehouse/rest/optimizer/SensitivityScannerJob.java)已用独立 JVM 和本地文件仓库验证。容器调度、对象存储及跨节点恢复未纳入本轮。

## 数据质量与业务语义

对照[批次验收](p1-quality-acceptance.md)、[微批和画像](p2-governance.md)、[业务定义](p3-business.md)、[治理](p3-governance.md)和[支付客户数](p3-metric.md)。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 规则发布、运行申请、单次授权、快照与幂等回写 | 共享 | 共享 | 共享 | [0015](acceptance.md#frs-0015) [0016](acceptance.md#frs-0016) [0017](acceptance.md#frs-0017) [0019](acceptance.md#frs-0019) [0123](acceptance.md#frs-0123) [0124](acceptance.md#frs-0124) |
| 完整性、有效性、批内唯一性、时效性 | 实测 | 实测 | 实测 | [0020](acceptance.md#frs-0020) [0122](acceptance.md#frs-0122) |
| FLAG、DROP、FAIL、隔离和提交后恢复 | 实测 | 实测 | 实测 | [0021](acceptance.md#frs-0021) [0125](acceptance.md#frs-0125) |
| 手动、定时、控制台计划与派发 | 固定 snapshot | 固定 snapshot | 固定 version | [0018](acceptance.md#frs-0018) [0022](acceptance.md#frs-0022) [0023](acceptance.md#frs-0023) [0126](acceptance.md#frs-0126) |
| 跨字段一致性、小字典准确性 | 限 FLAG | 限 FLAG | 限 FLAG | [0127](acceptance.md#frs-0127) |
| 微批幂等与对账 | 限可核验回执 | 限可核验回执 | 限可核验回执 | [0128](acceptance.md#frs-0128) |
| 画像与采样巡检 | 实测历史快照 | 实测历史快照 | 实测历史版本 | [0171](acceptance.md#frs-0171) |
| 质量告警 | 共享 | 共享 | 共享 | [0129](acceptance.md#frs-0129) |
| 业务术语、模型、指标、引用、域委派、版本审批 | 共享 | 共享 | 共享 | [0144](acceptance.md#frs-0144) [0145](acceptance.md#frs-0145) [0146](acceptance.md#frs-0146) [0147](acceptance.md#frs-0147) [0148](acceptance.md#frs-0148) |
| 资产绑定 | 支持 | 支持 | 支持 | [0149](acceptance.md#frs-0149) |
| 知识、证据、检索与 MCP | 共享 | 共享 | 共享 | [0150](acceptance.md#frs-0150) [0151](acceptance.md#frs-0151) [0152](acceptance.md#frs-0152) |
| 支付客户数模板 | 实测客户表 | 实测订单表 | 仅工单上下文，不参与计数 | [0153](acceptance.md#frs-0153) |
| 工作台、关系、影响、健康度、反馈与来源运维 | 共享 | 共享 | 共享 | [0155](acceptance.md#frs-0155) [0156](acceptance.md#frs-0156) [0157](acceptance.md#frs-0157) [0158](acceptance.md#frs-0158) [0159](acceptance.md#frs-0159) |

质量写入需接入受管执行链路。微批依赖共享持久账本和可验证的写入键，主表与隔离表没有跨表原子保证。业务指标只验收上述固定模板，其他聚合定义不能直接执行。

## 维护、运行与交付

[维护验收](p1-maintenance-acceptance.md)实测本地文件合并或分片合并均为 4 → 1。Paimon、Iceberg 各清理一个孤儿文件。[第三批复验](maintenance-cleanup.md)覆盖两版 Spark，逐个检查旧文件删除、有效文件保留、并发追加、重复清理和回报重试。

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 执行集群配置、并发与参数 | 共享 | 共享 | 共享 | [0024](acceptance.md#frs-0024) [0025](acceptance.md#frs-0025) [0131](acceptance.md#frs-0131) |
| 外部集群探活、优化任务执行 | 待验收 | 待验收 | 待验收 | [0130](acceptance.md#frs-0130) [0134](acceptance.md#frs-0134) |
| 策略继承、批次重试、终态保护与调度 | 共享 | 共享 | 共享 | [0032](acceptance.md#frs-0032) [0033](acceptance.md#frs-0033) [0034](acceptance.md#frs-0034) [0133](acceptance.md#frs-0133) |
| 历史数据清理及并发写入 | 到期快照实测 | 到期快照实测 | 到期版本实测 | [0034](acceptance.md#frs-0034) [0132](acceptance.md#frs-0132) [0135](acceptance.md#frs-0135) |
| 维护动作 | 合并、快照过期、孤儿清理 | 重写、快照过期、孤儿清理 | OPTIMIZE、VACUUM，无单独孤儿清理 | [0132](acceptance.md#frs-0132) [0135](acceptance.md#frs-0135) |
| 租约、接管、外部副作用去重 | 共享 | 共享 | 共享 | [0136](acceptance.md#frs-0136) [0137](acceptance.md#frs-0137) [0138](acceptance.md#frs-0138) |
| 事件、审计、增量分页、指标与告警 | 共享 | 共享 | 共享 | [0139](acceptance.md#frs-0139) [0140](acceptance.md#frs-0140) [0141](acceptance.md#frs-0141) [0142](acceptance.md#frs-0142) [0143](acceptance.md#frs-0143) |
| 持久化、架构、JDK 17、升级、生产保护、接口契约 | 共享 | 共享 | 共享 | [0160](acceptance.md#frs-0160) [0161](acceptance.md#frs-0161) [0162](acceptance.md#frs-0162) [0163](acceptance.md#frs-0163) [0164](acceptance.md#frs-0164) [0170](acceptance.md#frs-0170) |
| 双架构发布、共享卷、滚动升级 | 待验收 | 待验收 | 待验收 | [0165](acceptance.md#frs-0165) [0166](acceptance.md#frs-0166) [0167](acceptance.md#frs-0167) |

## 范围决策与建议

| 能力 | Paimon | Iceberg | Lance | FRS |
| --- | --- | --- | --- | --- |
| 独立通用表注册、引擎及页面 | 已取消 | 已取消 | 已取消 | [0060](backlog-review-plan.md#frs-0060) [0061](backlog-review-plan.md#frs-0061) |
| 混合检索与开放格式交换 | 已取消 | 已取消 | 已取消 | [0154](backlog-review-plan.md#frs-0154) |
| 外部 Spark 作业故障诊断 | 已取消 | 已取消 | 已取消 | [0172](backlog-review-plan.md#frs-0172) |

以下建议不改变台账状态，也不要求各格式复制其他协议的专属接口。

1. **P0 先核对访问边界。** 有隔离云资源后，对三格式用同一主体执行取票、加策略、再次取票、旧票直读和过期重试。按后端记录拒绝原因与到期时间。对独立存储身份另做负例。交付环境五项沿用原验收条件。
2. **P1 核对远端读路径。** 本地预览和进程内采样已通过。对象存储接入前先验证服务端凭据范围与到期行为，另行验收集群调度与云端取数。
3. **P1 补充跨格式回归。** 字段绑定、并发改列、同名复用和历史列身份已复验。维护后续可补分支与标签引用保护、对象存储删除异常。搜索已记录耗时、线程分配量、SQL 和清单读取次数，已完成双库多实例持续搜索，后续评估高标签密度、远端清单和跨主机压力。
4. **按实际客户端需求启动。** Lance 批量建版本保留 FRS-0059。Flink 接入 Lance、自动续票、指标扫描分别以连接器能力和真实业务用例评估，暂不承诺交付。
