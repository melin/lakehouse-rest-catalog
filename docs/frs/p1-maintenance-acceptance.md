# P1 第六批维护与交付环境验收

基于 [4bdd324](https://github.com/melin/lakehouse-rest-catalog/commit/4bdd3240353fa82717b5801b85df44217cdbdb39) 和本批测试改动。范围限本机执行及现有集群只读核对。通过 0162、0132、0135，保留 0130、0134、0165、0166、0167。真实云端凭据场景沿用原状态。

## FRS-0162

JDK 17.0.13 执行 release profile，构建 lakehouse-rest-catalog-1.0.0.tar.gz。本次归档 SHA-256 为 `a12cbe684daecd98e78aafc9764a6bf0eabf0527148a648f0445a8ab3406e3d6`。实际解压后检查 bin/server.sh 可执行、conf/env.sh 可读、lib/lakehouse-rest-server.jar 内含三种协议模块、H2、MySQL、PostgreSQL 驱动和控制台资源。使用 Java 25 运行脚本被拒绝，切换 JDK 17 并指定 H2 后，控制台、JS、CSS、深链 /console/events、带测试身份的 /api/console/v1/meta 均返回 200。独立 Chrome 上下文实际加载事件列表。

## FRS-0132

[实表测试](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/MaintenanceLiveTests.java) 在临时 FILE 仓库创建独立目录。每个格式向 shop.orders 分四次写入 1、2、3、4，另向未列入计划的 shop.control 写入 99。使用 TableOptimizerJob.run 读取回环 HTTP 测试清单，在真实 REST 服务上完成读写与维护，校验回报状态、指标及 fence=7。重新打开 Spark 会话核对排序后的完整行集与对照表文件路径集合。

| 格式 | 活跃数据文件 | 快照数 | 快照过期 | 孤儿清理 |
| --- | --- | --- | --- | --- |
| Paimon 2.1.0 | 4 → 1 | 4 → 5 | 保留原 4 个 | 删除 1 个，6 字节 |
| Iceberg 1.11.0 | 4 → 1 | 4 → 5 | 保留原 4 个 | 删除 1 个 |

合并下限 2 个文件、目标大小 64 MiB。过期保留 72 小时、至少保留 2 个快照。每张目标表放入一个最后修改时间为 7 天前的未引用文件，清理阈值 96 小时，关闭 dry-run。对照表行集和文件列表均未改变。Paimon 以系统表核对文件与快照，Iceberg 以 REST 元数据中的快照及 summary 核对。此次验证了窗口内保留，未构造到期历史快照。

## FRS-0135

Lance Spark bundle 0.8.0，OPTIMIZE 汇报移除 4 个分片及 4 个文件，新增 1 个分片及 1 个文件。REST 详细元数据独立核对分片 4 → 1。VACUUM 使用 72 小时保留窗口，禁止删除未验证文件，对带标签的旧版本启用保护。实际移除 0 个旧版本、释放 0 字节，manifest 数从 5 增至 7，维护前的 5 份均保留，主表及对照表内容一致。未验收到期版本的物理删除。

## FRS-0134

**部分通过。** Spark 3.5.9 在本机 local-cluster[1,1,1024] 启动独立 worker 和 executor，执行器内存 768 MiB。Paimon 批次成功合并、过期检查、清理孤儿文件并上报。另在 Iceberg 重写的 Spark 作业启动后调用 cancelJob，收到 Job 8 cancelled maintenance-test-cancel，执行器回报 FAILED。重开会话核对原始快照、文件数、行集，对照表未变，后续孤儿删除未执行。

[服务端回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java) 使用替代提交器。运行中错误令牌回调收到 403，明细不变。取消请求使批次进入 CANCELED、明细 FAILED，提交器收到取消指令。携带原令牌的迟到成功回调收到 400，详情保持终态。正常回调的指标与详情一致。

执行器测试使用回环清单和报告接收器。服务端测试、实际 Spark 作业与控制台尚未在同一真实集群批次贯通。仍需在隔离集群从控制台发起、取消并对照同一批次的资源状态、回调与最终详情。

## FRS-0130

ExecutionClusterApiTests 的 16 项回归通过。当前只读可见一个自建集群上下文，4 个 amd64 节点。未在真实自建、EKS、AKS 三类环境联调认证成功、失败阶段及页面提示。

## FRS-0165

使用 scripts/build-image.sh，指定本地标签 local/lakehouse-rest-catalog:frs6，设置 OCI 导出且清空 PUSH。递归读取本地归档的嵌套索引，核验清单与配置摘要及平台一致。未实际运行两种架构的容器，也未推送 ACR 或回读远程清单。

- linux/amd64 清单为 `sha256:78e0dc2d322942fd1ca80b07b28063c1acbf0b82d3cd5392b95609091de2337d`
- linux/arm64 清单为 `sha256:19da5e0c4bd0404c2263406f3fd7401943eb3ab280467b699a443aab8e6c9dac`

## FRS-0166

只读核对 lakehouse-rest 命名空间下 lakehouse-rest-warehouse 为 longhorn、ReadWriteMany、Bound。服务挂载路径为 /tmp/paimon-warehouse。未执行迁移前后清单比对、跨节点写入及卸载后保留检查。

## FRS-0167

只读核对 lakehouse-rest-server 为 RollingUpdate，查询时 1 个就绪副本。清单自洽检查通过。未发起滚动升级，仍需记录新旧 Pod 切换和 NodePort 连续请求。

## 复跑本地验收

JDK 17，Maven 离线缓存包含三格式连接器，前端构建依赖需可用。[分发包与维护验收脚本](../../scripts/e2e-optimizer-release.sh) 仅启动本机 H2 服务，退出时停止该进程。独立集群复验另需配置 Spark 3.5.9 的 SPARK_HOME、Scala 2.12 和执行器可见的连接器，无需访问外部集群。

```bash
mvn -o -Prelease -pl :lakehouse-rest-server -am -DskipTests package
PORT=35964 bash scripts/e2e-optimizer-release.sh
mvn -o -pl :lakehouse-rest-server -am test -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=OptimizationApiTests,OptimizationAuthorizationTests,OptimizerJobTests,ExecutionClusterApiTests,ConsoleApiTests
python3 scripts/verify-k8s-manifests.py
```

服务端定向回归 62 项通过。分发包联调脚本运行优化器测试 59 项通过，其中 4 项覆盖三种实表及重写取消。本地独立执行进程复验单独运行，未重复计入 59 项。
