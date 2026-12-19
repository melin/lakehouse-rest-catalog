# P1 第三批真实表读写与血缘验收

[需求台账](../../FRS.md) · [场景证据](acceptance.md) · [开发计划](p1-review-plan.md#3-真实表读写与血缘)

被测基线为 [ee8f9f3](https://github.com/melin/lakehouse-rest-catalog/commit/ee8f9f3a976896e25caff6a4d6231b9e759cf49f) 加前三批工作区改动。JDK 17，独立的本地 Spring Boot 服务、H2 元数据库和文件仓库，Spark local 和 Flink 本地作业读写真实文件。测试数据与云端资源隔离。

| 最终运行 | Spark 3.5.9 | Spark 4.1.2 |
| --- | ---: | ---: |
| LineageExtractorTests | 27 | 27 |
| LineageReporterTests | 5 | 5 |
| LineageLiveServerTests | 8 | 8 |
| WarehouseLiveTests 两个 JVM | 2 | 2 |
| LanceCatalogLiveTests | 9 | 9 |
| 合计 | 51 | 51 |

Flink 1.20.1、2.3.0 各执行 Paimon 与 Iceberg 各 3 项。总计 114 项通过，零跳过。控制台客户端检查另计。只计算每组最终通过的测试，不累计排错时的重复执行。Spark 使用 Paimon 2.1.0、Iceberg 1.11.0、Lance Spark bundle 0.8.0。

## 复验

先使用 JDK 17 构建项目并缓存 Maven 依赖。下列脚本各自启动本机测试服务，依次执行。控制台客户端检查用 Node 25.5，需支持 JSON.parse 的 context.source。

~~~bash
export SPARK_LOCAL_IP=127.0.0.1
mvn -o -pl :lakehouse-rest-server -am package -DskipTests -Dfrontend.skip=true
mvn -o -pl :lakehouse-rest-spark-3.5,:lakehouse-rest-spark-4.1 -am test \
  -Dsurefire.failIfNoSpecifiedTests=false -Dtest=LineageExtractorTests,LineageReporterTests
PORT=35429 bash scripts/e2e-flink-sql.sh
PORT=35436 bash scripts/e2e-lineage.sh
PORT=35443 bash scripts/e2e-warehouse.sh
PORT=35452 bash scripts/e2e-lance-spark.sh
~~~

[仓库验收脚本](../../scripts/e2e-warehouse.sh) 在输出的临时目录分别保留两个版本写入、重读的 Surefire 报告。其余报告位于各版本模块的 target/surefire-reports。脚本检查本次报告的新鲜度、执行数和跳过数。

## FRS-0084

[WarehouseLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/WarehouseLiveTests.scala) 写入时先加载管理扩展，重读时将管理扩展置于 Paimon 与 Iceberg 扩展之后。两个进程各自用同一个 Spark 会话运行管理 SQL 和两种原生表查询。只在 paimon_catalog 授予测试角色建库权限，按目录查询授权时 iceberg_catalog 没有该角色的权限。

## FRS-0085

通过 REST 建库，创建主键 (id, dt)、分区键 dt、单桶 Paimon 表。连续两次提交，第二次更新同键并新增分区。写入和重开后均只读到 (1, 20, 2025-01-01)、(2, 30, 2025-01-02)，REST 返回联合主键和分区字段。

## FRS-0047

退出写入 JVM，在另一个 JVM 中使用相同服务与仓库。检查分桶数据文件非空，读取 snapshot/LATEST 指向的快照并核对 id 与对应 schema 文件，重新查询行值。

## FRS-0086

从上述 Paimon 表按 id 分两次写入 Iceberg，按 days(ts) 分区。确认服务端 transform 为 day，读回 (1,20)、(2,30)。按运行 ID 检查两次写入的三条映射，id、amount 分别来自同名列，ts 来自 dt。

## FRS-0053

[控制台客户端检查](../../scripts/check-iceberg-snapshots.mjs) 直接使用 icebergApi、previewApi，按第一版、第二版、第一版切换。检查快照 ID 精度，文件数和记录数依次为 1、2、1，汇总字节数与所选快照一致。Spark 从原生表按 snapshot ID 调用 planFiles，逐文件比较名称、字节数和记录数。未做浏览器视觉验收。四段 SQL 标识符 daily.files 会被解析为多级命名空间，仍有[元数据表限制](../spark-iceberg-rest-e2e.md)。

| 实测标识 | Spark 3.5.9 | Spark 4.1.2 |
| --- | --- | --- |
| Paimon 覆盖运行 | f2a2470d-0b6c-45c7-bf06-02d0f5540b27 | 2aad823f-3b5e-48b7-9764-ea97f67d3ed7 |
| Paimon MERGE 运行 | e36228f6-45cf-44fb-a1ad-3a6f1402bda6 | e6a34a22-2a52-4939-8ba7-19fe451e7d67 |
| Iceberg 两次写入运行（新到旧） | bec980a7-171e-4ac3-bbd3-41dcb18eed5e、f928bc86-85dd-4660-bbdc-f60ac9680f0c | 51024185-e116-44a9-abe9-0e680528bdce、8a17bcf4-36de-4611-817c-970718e6186c |
| Iceberg 快照（旧到新） | 3614823680211698017、419557572221032166 | 7496289133847958134、1993358703120717491 |
| Lance 写入运行 | 57806453-609b-467b-aefe-7bfa2cfb38de | b90a9474-87c6-4813-afa2-62a159a8c112 |

这些编号用于关联本轮记录。测试服务使用临时元数据库，复跑时会分配新编号。

## FRS-0055

[LanceCatalogLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LanceCatalogLiveTests.scala) 由 Lance Spark 连接器声明位置、建真实数据集、写入 (1,a)、(2,b)。对照详细描述的 location、schema、version 和声明状态，再以 org.lance.Dataset.open 重开，行数为 2，版本相同。另测仅声明的表。

## FRS-0087

验证缺库失败、权限拒绝、原生标签、OPTIMIZE 和 VACUUM。两版 Spark 的 DELETE 都能执行，不能用来验证未支持操作。使用 Lance DropTable 接口检查 HTTP 406 与业务码 0，再确认 Spark ADD COLUMNS 被拒，结构、两行数据和原生版本未变化。另执行 Spark DROP TABLE，确认注销后目录查询返回 404，原生数据集仍可打开，版本不变，行数为 2。Lance 表间 INSERT SELECT 读回 (11,origin)，运行详情的 key_id、copied 分别来自输入表 id、label。

## FRS-0088

[PaimonFlinkSqlTests](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/PaimonFlinkSqlTests.java) 两版均验证同键更新不增加行数，主键 1 对应 apple-2 和 99.00，并读取 REST 主键元数据。

## FRS-0089

[IcebergFlinkSqlTests](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/IcebergFlinkSqlTests.java) 两批写入后验证新增行、两次提交的父子关系、当前快照和记录数 3 → 4。仅覆盖这两种 Flink 连接器。

## FRS-0113

[LineageLiveServerTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageLiveServerTests.scala) 先追加常量行，再执行 INSERT OVERWRITE。实际只剩 (1,2,a)。按新的 runId 查询，目标是 dst，列来源只有 src。累计表图保留首次 ~values 追加及后续 src 覆盖，两种返回分别核对。

## FRS-0027

Paimon INSERT → MERGE → 再次 INSERT。MERGE 读回 1→100、2→21、3→700。按原 ID 复查首次写入和 MERGE，后续写入不改变历史列边。隐藏 amount 后，受限读者重查首次写入和 MERGE 时仍能看到 id，不能看到 amount。

## FRS-0114

[LineageExtractorTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageExtractorTests.scala) 两个输出同名 v，分别映射到左表 a 和右表 b。TRANSFORM 只分析计划，不执行外部脚本。未知输出为 UNRESOLVED，没有猜测同名列边，左侧直传依赖仍保留。

## FRS-0115

[LineageReporterTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/lineage/LineageReporterTests.scala) 在发送线程等待时执行 Spark count 并得到 5。模拟两次 SocketTimeoutException 后第三次成功，三次使用相同 runId，成功计数为 1。使用测试接收器注入故障，未模拟真实网络中断。
