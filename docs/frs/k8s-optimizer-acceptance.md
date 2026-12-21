# 自建 Kubernetes 优化任务实测

2026-12-21，Catalog 和 Spark 优化执行器均基于 `64fa0bc`。通过管理 API 提交单表 compact，使用 Chrome 核对已部署控制台。仅操作两张隔离测试表，未运行过期或孤儿清理。两张表均保留供复验。

## FRS-0130

原 kubeconfig 在身份阶段返回 401。切换到命名空间 `lakehouse-catalog` 的 `paimon-optimizer-submit` 后，执行集群配置版本 7，状态 HEALTHY。该身份可在本命名空间创建 Job，直接读取 Secret、在服务端命名空间创建 Job 均被拒绝。

在 Catalog 列表打开执行集群配置，点击「验证连接」。实际 API 与界面均显示凭据、TLS 与身份、权限、回调地址通过，准入预演警告。Job dry-run 成功，公开 ACR 未配置拉取凭据。原提示将仓库误判为私有，本轮源码已更正提示，未重新发布服务端。回调地址检查只证明服务端能访问该地址。

当前 kubeconfig 仅含自建集群。AWS 默认配置区域未列出 EKS 集群，Azure 登录已过期，尚缺两类集群的真实认证、失败阶段和页面反馈。

## FRS-0134

执行器使用 `registry.cn-hangzhou.aliyuncs.com/melin_1204/lakehouse-rest-optimizer:git-64fa0bc`。Job 名为 `paimon-optimize-` 加完整批次 ID。

| 批次 | K8s 证据 | 回调和控制台 |
| --- | --- | --- |
| `7b48b14d-a4cb-45e6-b0bd-142c7de7173b` | node5 记录 Pulled、Started。拉取用时 71.805 秒，Pod imageID 摘要为 `sha256:5b79e082f8cd2af1e10f34123ebbb7b17aa82675bdb5ba770115f53a66722b04`。Spark 执行 CALL sys.compact 时 Catalog 返回 NotAuthorizedException。 | 明细 `f15ad492-0373-4b17-bf0b-23e1bcd50d36` 有 reportedAt，值为 1797856233773，早于批次 finishedAt 1797856242577。批次和明细均 FAILED，页面展开行显示测试表及失败，详情显示同一批次。 |
| `075e095f-0e3a-4cc1-9214-d0d9e3fad7b1` | node5 拉取并启动容器，取消后出现 Killing，复查 Job 和 Pod 均已移除。 | RUNNING 时向明细发送错误回调令牌，403 且完整明细未变。Chrome 点击「取消」并确认，HTTP 200。刷新后批次 CANCELED，明细 FAILED。携原批次令牌迟到上报 SUCCESS 返回 400，明细未变。 |

### 原目录的失败边界

Spark 3.5.9 创建了 `paimon_catalog.frs134_64fa0bc.compact_check`，计划分六次写入 id 1 至 6 和对应的 row1 至 row6。首次 INSERT 在获取表凭据时返回 403。目录有受保护表，不能下发未限定范围的长期凭据。使用现有身份对同一 MinIO 端点进行 STS 草稿只读自检，AssumeRole 返回 403，未保存草稿或调整保护策略。两次任务后快照列表和控制台预览均为空。

原执行器保存的 regress-principal 一小时 JWT 已过期。本次未更换其密钥、修改原目录的保护策略或授予长期存储凭据。原 MinIO 端点的 403 仍未解除。以下成功结果只适用于独立的 RustFS 目录。

### RustFS 非空表合并

测试表为 `paimon_rustfs_frs134.frs134.compact_check`，仓库为 `s3://frs134-64fa0bc-paimon/warehouse`。内网测试端点使用 path-style 和 S3 STS。依据 [RustFS STS 文档](https://docs.rustfs.com/zh/security-compliance/iam/sts)，使用绑定仓库前缀策略的普通 IAM 用户签发临时凭据。未使用服务账户调用 AssumeRole。保留内联会话策略，不向 Spark 提供长期密钥。

执行主体 `frs134-rustfs-optimizer` 通过 OAuth client_credentials 获取访问令牌。只授予 default 和 frs134 数据库的 DESCRIBE，以及目标表的 DESCRIBE、SELECT、UPDATE、USE_CREDENTIAL。Spark 初始化时会查询 default。使用 Catalog 下发的同一份临时凭据列举目标表前缀返回 200，列举同级 compact_check_sibling 前缀返回 403。新仓库的 HEAD 自检曾返回 NOT_FOUND，后续以真实读写和目录隔离实测为准。

| 核对点 | 结果 |
| --- | --- |
| 基线 | 单桶追加表，write-only=true。分六次写入，快照 1 至 6 均为 APPEND，有效文件 6 个。 |
| 派发 | 批次 `b5136907-da73-41dd-8fa6-e04991999f62`，node5 的 Pod 事件显示拉取耗时 386 ms，imageID 与上文摘要一致，Job 最终 Complete，成功数 1。 |
| 执行 | Spark 调用 sys.compact，最少输入文件数 5。合并耗时 13554 ms，6 个文件合为 1 个，3.0 KB → 554 B。 |
| 回调 | 明细 `13b1d7b9-7619-461b-8cd0-1026bee131bd` 的 reportedAt 为 1797864316456，早于批次 finishedAt 1797864326233。执行日志和回调指标一致，批次、明细及 Chrome 详情均成功。 |
| 一致性 | 新 Spark 会话读到快照 7 COMPACT、1 个有效文件。两次按 id 排序均为 (1,row1)、(2,row2)、(3,row3)、(4,row4)、(5,row5)、(6,row6)。控制台预览接口也返回相同六行。 |

### 执行器换票

[换票脚本](../../scripts/refresh-optimizer-token.py)供自建集群的 S3 STS 测试表按需使用。客户端文件仅含 clientId 和 clientSecret，由当前用户独占读取。通过 HTTPS 或本机端口转发访问服务，管理令牌通过终端隐藏输入。脚本先验证表访问与临时票，再按实体版本更新执行集群并重新探活。令牌有效期 3600 秒，本次已换票一次，版本 1 → 2，HEALTHY。未部署自动续期。版本 64fa0bc 未包含本轮新增的令牌预检和准入提示修正。

~~~bash
python3 scripts/refresh-optimizer-token.py http://127.0.0.1:8080 paimon_rustfs_frs134 frs134 compact_check \
  --credentials "$HOME/.config/lakehouse-rest/paimon_rustfs_frs134.json"
~~~

### 本地回归

JDK 17 下运行以下定向回归，113 项通过，无跳过。此结果仅覆盖本地代码。

~~~bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=VendingCredentialProviderTests,DataPolicyApiTests,ExecutionCatalogAuthTests,OptimizationAuthorizationTests,TokenExchangeTests,ExecutionClusterProbeServiceTests,ExecutionClusterApiTests,OptimizationApiTests,OptimizerJobTests test
~~~
