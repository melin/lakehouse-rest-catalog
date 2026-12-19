# P1 第一批目录协议验收

[需求台账](../../FRS.md) · [原计划](p1-review-plan.md) · [逐场景记录](acceptance.md)

基于 `ee8f9f3` 及本轮工作区变更。JDK 17、H2，14 个服务端测试类 119 项通过。新打包服务端使用临时本地仓库，Spark 3.5、4.1 各执行 8 项 Lance 测试。三组均无失败或跳过。13 条需求各补齐一个场景。真实双库并发与升级留在第二批，未使用云端资源。

## 范围和限制

- [分区过滤](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/PartitionFilter.java) 采用 Paimon 2.1 的谓词反序列化和分区值类型转换。分区键索引独立于字段 ID。只接受直接引用分区字段的谓词，未知表达式返回 400。仍需读取整表登记的分区，在应用内求值后分页。
- [快照提交](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java) 在更新事务中锁定目标表，再检查基础快照。测试以相同的非空基础 UUID 竞争同一快照序号。无基础 UUID 的旧客户端未增加版本前置条件。
- [协议端点](../../docs/catalog-api-endpoints.md) 按仓库内规格核对。官方 Management 只承诺三个权限操作。历史 Polaris 管理规格未作为当前官方契约。Lance 标签写入由原生客户端负责。Paimon 视图支持改名，函数没有改名接口。

## 复验命令

需缓存依赖并设置 `JAVA_HOME` 为 JDK 17。在仓库根目录运行，Spark 两版都要有非零执行数。

```bash
mvn -o -pl :lakehouse-rest-server -am package -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=PaimonRestCatalogApiTests,IcebergRestCatalogApiTests,ManagementApiTests,CatalogEndpointAuthorizationTests,LanceTagApiTests,LanceRestCatalogApiTests,ApiDocEndpointTests,AllowedLocationTests,TableMetadataMaterializationTests,GovernanceArchitectureTests,LayerArchitectureTests,ProtocolIsolationTests,LanceEndpointAuthorizationTests,AuthorizationTests
PORT=19538 bash scripts/e2e-lance-spark.sh
python3 scripts/verify-iceberg-endpoints.py
python3 scripts/verify-lance-endpoints.py
python3 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
```

## FRS-0035

空白名称、保留前缀、空白仓库位置返回 400，目录列表不变。重复前缀返回 409。

[ManagementApiTests.catalogLifecycleAndVersioning](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java)

## FRS-0036

Paimon 旧表不受新默认值影响，显式属性优先。Iceberg 修改默认压缩后，旧表仍为 zstd，新表使用 gzip。

[PaimonRestCatalogApiTests.catalogTableDefaultsApplyToNewPaimonTables](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)、[IcebergRestCatalogApiTests.tableDefaultsApplyToNewIcebergTables](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)

## FRS-0039

两个目录含同名库。按每页 2 条读取三个库，末页令牌为空，其他目录独有库未混入。

[PaimonRestCatalogApiTests.databasePagesStayInsideCatalog](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

## FRS-0040

原生表按模板分配位置，注册外部表检查允许路径。Format、Object、Lance 表使用允许的外部位置，越界创建返回 400。

[PaimonRestCatalogApiTests.nonPaimonTableHonoursClientPathAsItsLocation](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)、[createTableWithNonPaimonFormats](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

## FRS-0041

两个线程以同一基础 UUID 提交快照 2，只有一方成功，重读 UUID 与胜方一致，表结构不变。另验证快照文件和最新指针。

[PaimonRestCatalogApiTests.sameBaseOnlyOneSnapshotWins](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)、[TableMetadataMaterializationTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TableMetadataMaterializationTests.java)

## FRS-0042

按 INT 比较 2 < p ≤ 12 或空值，单页一条依次核对完整命中集及行数。真实客户端请求体经 MockMvc 验证 DATE、INT 多列组合与分区键顺序。非法条件返回 400。

[PaimonRestCatalogApiTests.partitionFilterUsesTypedKeysBeforePagination](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)、[ManagementApiTests.partitionPredicateRoundTripsThroughRest](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java)

## FRS-0043

删除分支与快照标签后，两类引用列表为空，同名治理标签仍可按 ID 读取。

[PaimonRestCatalogApiTests.tableLifecycleCoversSchemaChangesSnapshotsAndTags](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

## FRS-0044

交替推进两个消费者，删除其中一条后另一条仍指向快照 9。

[PaimonRestCatalogApiTests.viewsFunctionsConsumersAndCredentials](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

## FRS-0045

视图改名后旧名 404，新名可更新方言。函数原名更新及删除定义，重建冲突 409，重复删除视图或函数返回 404。函数改名不在当前协议内。

[PaimonRestCatalogApiTests.viewsFunctionsConsumersAndCredentials](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

## FRS-0046

格式或内容分别为 null、空串、空白时返回 400，原有语义视图内容保持不变。

[PaimonRestCatalogApiTests.semanticViewsAreUpsertedAndSizeLimited](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)

## FRS-0052

视图可管理。函数仅支持列举和加载，对单函数路径 POST、DELETE 均返回 405，重新加载 UUID 不变。

[IcebergRestCatalogApiTests.functionsAreProjectOntoTheIcebergShape](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)、[viewLifecycle](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)

## FRS-0057

两版 Spark 建表并插入数据，原生 Dataset.tags 创建指向版本 1 的标签，再移动至当前版本。REST 列表与单查一致，删除后列表无标签且单查 404。REST 三个写操作均返回 406、code 0。

[LanceCatalogLiveTests.nativeTagsAreResolvedAfterMoveAndDelete](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LanceCatalogLiveTests.scala)、[LanceTagApiTests.tagWritesStayUnsupported](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceTagApiTests.java)

## FRS-0170

按方法和路径比对 Paimon 60 项、官方管理 10 项。权限操作 3 项已注册，labels 4 项及 policies 3 项未注册。Iceberg、Lance 使用各自的路由校验和错误响应回归。

[CatalogEndpointAuthorizationTests.paimonAndManagementOperationsMatchPublishedScope](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogEndpointAuthorizationTests.java)、[ApiDocEndpointTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ApiDocEndpointTests.java)
