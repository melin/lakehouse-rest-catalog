# 三格式 Schema 演进与治理校验

策略和质量规则中的列名需要与发布时的字段身份一致。以客户表为例，管理员隐藏 phone，写入方随后将它改名为 mobile，再新增一个同类型的 phone。此时只查列名会继续隐藏新 phone，暴露真正包含手机号的 mobile。服务端在返回受保护数据前拒绝解析旧绑定，管理员需要审核并将保护改到 mobile。表 ID 不变的表改名和无关加列不要求重发。

## V20 升级与恢复

1. 升级前备份数据库和治理配置，清点启用的策略、标签掩码、ABAC 配置及质量规则。暂停相关调度和结构变更，避免旧实例继续按名称处理请求。
2. 通过 Flyway 应用 V20。旧策略、列标签、规则没有发布时的可靠字段 ID，保留空绑定。不要用当前同名字段批量回填。新实例遇到未绑定的有效策略、命中的标签掩码或启用的质量规则时，拒绝解析或新运行并返回 409。
3. 核对表 ID、字段名、字段 ID、类型与是否必填。显式策略通过管理接口携带 baseVersion 发布完整定义。列标签在标签清单中显示「字段身份待复核」，不计入已分类列。仍适用的标签携带 entityVersion 重新确认，改名时先给新列打标再撤旧标。质量规则携带 baseVersion 重新发布或归档，既有运行的快照保留。
4. [ABAC 配置示例](p2-governance.md)中的 field-ids 需要覆盖 row-column 和 hidden 引用的顶层字段。取实际字段 ID，不能使用列序号。缺失或不匹配时拒绝访问。仅按主体属性判断且不引用列的规则无需填 ID。
5. 分别用受限主体检查引擎解析和预览，再恢复写入、巡检与扫描。测试环境关闭 Spark 策略缓存。已获取的凭据、已分析的执行计划和执行中的作业不能通过一次配置发布撤销。

## 验收结果

| 检查 | 通过 | 范围 |
| --- | ---: | --- |
| 服务端定向回归 | 243/243 | 含架构、Flyway 基线、策略、预览、标签传播、质量、血缘和业务语义 |
| Spark 3.5.9 / Scala 2.12 | 3/3 | Paimon 2.1.0、Iceberg 1.11.0、Lance Spark Bundle 0.9.0 |
| Spark 4.1.2 / Scala 2.13 | 3/3 | 同上。目录级标签绑定按每次演进使用独立键 |
| 数据库升级 | 2/2 | MySQL、PostgreSQL，独立于 243 项回归 |
| 控制台 | 168/168 | 前端单测，另有构建及 266 项静态检查通过 |

上述服务端、Spark 与数据库测试均无跳过。两个 Spark 版本均实际检查受限用户的查询拒绝、历史版本保护、旧标签失效和重新确认。ABAC 属性映射、同名表注销重建与标签传播的证据来自下列服务端用例。

## 验收范围

| 路径 | 核对点 |
| --- | --- |
| [真实 Spark 会话](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala) | JDK 17，Spark 3.5.9 和 4.1.2，独立 FILE 目录及临时 H2 服务。每版按 Paimon、Iceberg、原生 Lance 运行三项。Paimon、Iceberg 用 SQL 添加无关列、改名、复用原名。Lance 由 Spark 写入，原生 Dataset 客户端改名并补列。 |
| 受管访问 | 改名前发布隐藏列、标签与完整性规则。改名并复用后检查表 ID 不变、策略解析和预览返回 409、受限 Spark 查询被拒绝、新质量运行返回 409。重发后预览一行，原值不可见，新的 phone 可见，质量运行可申请。原快照或版本因结构与当前策略不匹配返回 409。再单独激活旧标签的脱敏绑定，解析返回 409，复核同名新列上的标签后恢复。 |
| [服务端治理](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java) | Iceberg REST 与 Lance 清单夹具检查 ABAC、跨命名空间改名、同名重建及旧运行隔离。Lance 清单模拟身份恢复，原始列快照仍可读。构造类型变化、比较列、字典键及无绑定场景。 |
| [敏感标签传播](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPropagationTests.java) | Paimon 测试表的下游列 ID 变更后，既有直接边不能继续传播敏感标签。 |
| [数据库升级](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/BusinessMigrationLiveTests.java) | 独立 MySQL 8.0.46、PostgreSQL 16.16 实例从 V19 带存量策略升级 V20。Flyway 记录的 V20 执行时间分别为 364 ms、142 ms。旧策略字段为空，新增列可写，重复迁移执行 0 项。小数据集结果不能估算生产锁等待。 |

### 复验命令

在 JDK 17 和已准备 Maven 本地依赖的环境中执行，数据库脚本使用本机临时容器。

~~~bash
(cd lakehouse-rest-console && npm test && npm run build)
python3 scripts/verify-console.py
bash scripts/test-coordination.sh business
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=MultiFormatGovernanceTests,DataPolicyApiTests,*Quality*Tests,*Sensitivity*Tests,*Tag*Tests,*Lineage*Tests,*Preview*Tests,*ArchitectureTests,FlywayBaselineTests,BusinessSemanticTests,AssetSearchTests' package
PORT=35541 POLICY=1 bash scripts/e2e-lance-spark.sh
~~~

## 适用边界

- 以校验时目录可见的最新结构为准。只校验顶层字段，不自动重写表达式。外部在原路径替换整个数据集且复用全部身份、校验后的并发改写、跨进程原子锁定均未验收。
- 新运行按上报时解析到的表 ID 和字段摘要过滤历史详情，当前图按两端身份过滤列边。使用管理接口显式上报常量列映射来验证展示和隔离。运行原文不改写。改名时清理旧名的聚合边，新图由后续上报建立，不迁移历史名称。[第四批](schema-concurrency.md)进一步限制 V20 前的历史列边。当前可定位到受管表时，缺少身份的旧列映射不展示，不用于新标签传播。
- 质量校验覆盖新运行申请，保留已有请求的幂等语义。未验证云端票据、对象存储、外部集群和在途写入切换。
