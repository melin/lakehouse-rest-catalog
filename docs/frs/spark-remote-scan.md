# Spark 远程敏感数据扫描验收

[FRS-0183](acceptance.md#frs-0183) · [功能矩阵](format-support-matrix.md) · [执行脚本](../../scripts/e2e-spark-sensitivity.sh)

## 使用与升级

升级前先排空在途 Spark 扫描。MySQL 和 PostgreSQL 的 V21 给扫描表增加可空的 `plan_json`。历史记录保留计数，不推断历史版本。缺少计划的旧任务需要重新申请。服务端和扫描镜像需同步升级，旧执行器无法回传采样版本。

向 `POST /api/management/v1/sensitivity-scans` 提交以下请求。目录需已有可派发执行集群。

```json
{"catalog":"sales","scope":"TABLE","database":"src","table":"contacts",
 "execution":"SPARK","mode":"SAMPLED","columns":["phone"],"sampleSize":500}
```

省略 `columns` 会扫描申请时的全部顶层列。复杂列只做元数据识别。执行器使用 HEAD 限量读取，不保证随机性。版本固定按表生效，不提供跨表事务快照。空表无已提交版本、快照过期或字段身份失效时不能按成功结算。

真实 MySQL 8.0.46、PostgreSQL 16.16 执行 `bash scripts/test-coordination.sh governance` 均通过。V20 旧记录升级后保留计数 7，计划字段为空，可写入新计划，重复迁移执行数为零。

## 复现与判据

JDK 17 下执行 `bash scripts/e2e-spark-sensitivity.sh`。脚本离线复用 Maven 本地依赖。可用 `SPARK_VERSIONS=4.1` 单独复验。服务端绑定回环地址，测试替换集群提交和状态查询，独立 JVM 通过真实目录接口建表、写入和读取，通过扫描令牌获取清单并回报。Spark 使用 local[2] 与临时文件仓库。

| Spark | Paimon | Iceberg | Lance |
| --- | --- | --- | --- |
| 3.5.9 | 通过 | 通过 | 通过 |
| 4.1.2 | 通过 | 通过 | 通过 |

1. 写入 201 行有效手机号与邮箱，仅申请 phone。再追加 201 行无效手机号，确认最新表有 402 行。采样上限 500，固定版本应得值层分数 1.0。
2. 只产生 phone 命中，核对五个样本均为前三后四、中间四个星号。作业完成后、调度结算前重启独立进程，确认清单标记已回报，表数与列数各为 1，命中计数与实际记录一致。
3. SensitivityPushScanTests 另测运行中新增表、跨页恢复、非法列和回调、并发失败重放、冲突及缺项结算。恢复限同一 RUNNING 任务和有效令牌，已回报失败的表不会自动重试。未验证真实 Kubernetes 重调度、云端凭据或节点故障。

[服务端实表用例](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/RemoteSensitivityLiveTests.java) · [独立驱动](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/RemoteScanDriver.java) · [回调回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SensitivityPushScanTests.java)
