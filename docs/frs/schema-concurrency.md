# 第四批 Schema 并发演进与治理验收

基于 `066ebdb` 后的第四批工作区，延续[第一批字段身份复验](schema-governance.md)。使用单个回环 H2 服务、独立临时表、真实连接器和管理接口。测试范围对应 [FRS-0179](acceptance.md#frs-0179) 和 [FRS-0182](acceptance.md#frs-0182)。

## 验收结果

服务端定向回归 98 项通过。下表记录 [MultiFormatPolicyLiveTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala) 的 6 组实表结果。每组均核对 note_a、note_b 和相同基线发布的两个 HTTP 状态码。

| Spark | Paimon 2.1.0 | Iceberg 1.11.0 | Lance Spark Bundle 0.9.0 |
| --- | --- | --- | --- |
| 3.5.9 | 两列保留，200 / 409 | 两列保留，200 / 409 | 两列保留，200 / 409 |
| 4.1.2 | 两列保留，200 / 409 | 两列保留，200 / 409 | 两列保留，200 / 409 |

## 竞争与结果

| 场景 | 验收判据 |
| --- | --- |
| 首次发布 | 同表两个请求同时创建策略，成功与冲突各一次 |
| 修改与并发加列 | 两次独立新增 note_a、note_b，同时两份不同的隐藏列策略均提交 baseVersion=1。最终两列均存在，策略版本为 2，内容与唯一成功请求一致 |
| 改名与发布 | phone 改为 mobile，同时提交绑定 phone 的更新。允许更新在改名前生效或校验时被拒绝，按响应核对版本。重新新增 phone 后解析和预览必须返回 409，受管 Spark 查询拒绝，质量运行申请冲突 |
| 人工复核 | 重新绑定 mobile 后预览恢复，旧手机号不可见。复用列名后上报新运行，新运行展示一条映射，旧运行在新上报前后均不展示过期列边 |
| 历史记录 | 接口测试另将存量运行的表身份、列身份及聚合边摘要置空。显式查询上游验证无法证明身份的受管列映射不展示，新上报恢复当前边且不改写旧运行 |

## 运行方式

设置 JAVA_HOME 为 JDK 17，在仓库根目录执行下列命令。实表脚本只对本机测试实例运行。两版 Spark 共享服务端，每个格式使用独立命名空间。

```sh
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -DskipTests package
PORT=35869 POLICY=1 bash scripts/e2e-lance-spark.sh
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false   '-Dtest=*Policy*Tests,*Lineage*Tests,MultiFormatGovernanceTests,*ArchitectureTests' test
```

[双版本实表用例](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)使用线程屏障触发竞争。Paimon 与 Iceberg 使用 Spark SQL，Lance 表由 Spark 创建和写入、原生 Dataset 客户端更新清单。Iceberg 拒绝过期元数据、Lance 拒绝并发 Merge 时，仅在明确的提交冲突后重新读取并重试一次。测试客户端负责重试，服务端不代重放 DDL。受保护表不通过直接取票读取数据来检查列名，使用 Schema 与受控预览分别核对。

[服务端用例](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)另验证同表四轮并发掩码发布及无身份记录。运行列映射通过管理 API 显式上报，未以 Spark 自动采集结果代替。

## 边界

同表策略创建、更新、删除先锁定目录表行再读取策略行。目录外写入 Lance manifest 不受数据库行锁约束，保存前复核引用字段，读取时继续校验。未证明跨存储原子提交，也未验证多实例数据库隔离。旧运行保留原始审计快照与既有表级可见性，不从当前列名推断缺失的历史字段身份。已完成改名和同名复用之后发起的全新策略请求按当时可见的 Schema 绑定，baseVersion 只代表策略版本。
