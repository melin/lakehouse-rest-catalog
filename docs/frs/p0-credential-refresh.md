# FRS-0077 引擎取票与刷新

[需求台账](../../FRS.md) · [验收记录](acceptance.md#frs-0077) · [协议约定](../../openspec/specs/vending/spec.md#requirement-引擎取票与刷新)

在 JDK 17 下运行打包后的 Catalog 服务、H2 、两个 Spark 版本和两个 Flink 版本的本地连接器。通过真实 REST 路由创建三个目录和表，Lance 使用 declare。STS 和 S3 仅绑定回环地址，使用合成会话。探针 GET 要求会话未过期、由对应协议实际返回，并校验读取内容。该测试覆盖连接器取票和对象读取，不覆盖表数据 SQL 扫描、云端签名校验或 IAM 权限。FRS-0075、0078 继续等待真实云资源。

## 多云凭据复核

基线为 `5b01552` 加本轮修改。JDK 17，Spark 3.5.9、4.1.2，Flink 1.20.5、2.3.0。连接器、SQL、文件格式、Flink 状态和跨 JVM 恢复均实际执行。测试使用两条独立链路。

| 链路 | 实际验证 | 证据边界 |
| --- | --- | --- |
| Catalog、H2、回环 STS 与 S3 | Spark 两版各 3 项，Flink 两版各 1 项。撤权、STS 拒签和恢复覆盖三协议 | Paimon、Iceberg 复用 FileIO，Lance 0.9.0 使用显式 describe 重取，Flink 此组仅验证 Paimon |
| OBSA、COSN 与回环 REST、对象端 | 4 个引擎版本 × 2 种表格式 × 2 种后端。跨期读写、拒签恢复和原生 SQL 分别验证 16 组组合 | Paimon 和 Iceberg 使用会话插件，不覆盖 Lance。真实目录服务签发与云 IAM 未串联 |
| Flink Checkpoint | 两版各 4 组。强制终止第一进程，在新进程重放输入，逐组回读 20,000 行 | 状态目录在本机，表数据及元数据由回环端点保存 |

**修复与复验**

- Iceberg 在途流原先校验目标区域，但同一 InputFile 重新开流只检查前缀。回环测试先复现区域变化时仍调用客户端工厂，再验证更改 OBS 端点或 COS 区域时均在建连前拒绝，恢复原目标后可以重试。委派区域与前缀一起保留，规划器关闭后任务无需保留原票。见 [CloudSessionTests](../../lakehouse-rest-engine-storage/src/test/java/io/github/melin/lakehouse/rest/engine/storage/CloudSessionTests.java)。
- Flink 2.3 恢复期间，Paimon 的 OBS 客户端曾在初始化过程中耗尽 3.5 秒票期。客户端完成初始化时若首票已过期，先关闭它，再通过原表授权重取一次。拒签、区域变化或新票已过期均失败，不重试一般网络错误。CloudSessionTests 的四个冷启动分支单独验证重取次数和关闭次数。
- 定时屏障曾在重放到总计 10,590 行时形成部分提交。改成每批一条包含 10,000 个 ID 的源记录，由 flatMap 顺序发出各行。屏障只能在两次调用之间进入。故障仍注入在发出第二批的前 499 行之后，源状态、算子状态、两次快照及逐行核对均保留。此约束只适用于测试，生产 Checkpoint 不保证固定行数。
- 首轮遇到主机时钟跳变，另一次并发编译导致 Spark 4.1 在截止时间前仅就绪 3 组流。失败轮次未计入通过数。保留首票时长和拒签断言，在低负载下按版本重跑。建议顺序执行，测试期间避免主机休眠。原生 SQL 回环服务对 204 响应在写完头后立即结束，避免客户端关闭后再写空正文。

**分组结果与命令**

服务端默认打包组 31 项通过，12 项因插件未启用跳过。开启两个插件后 17 项通过，包含全部 12 个跳过项。存储认证与配置组 126 项、旧客户端组 7 项、引擎会话组 9 项及控制台存储组 17 项通过。工作负载身份脚本验证了 EKS Pod Identity、IRSA、EC2 IMDSv2。各组有重合，不能累加。使用下方复验章节的 Python 环境并激活虚拟环境，从仓库根目录分组执行。

```bash
server_tests() {
  mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false "$@"
}
server_tests package -Dtest=ObsAgencyTests,CosCamTests,WriteTicketTests,IcebergDelegationAccessTests,LanceCredentialAccessTests,StorageMatrixApiTests,StorageCredentialCacheTests,CredentialRevokeApiTests,CloudWorkloadIdentityTests
server_tests test -Pobs-agency,cos-cam -Dtest=ObsAgencyTests,CosCamTests,StorageAuthenticationTests
server_tests test '-Dtest=StorageRealmAuthTests,StorageConfigApiTests,VendingCredentialProviderTests,ServerSideCredentialTests,StoragePolicyApiTests,ConsoleApiTests#storageProbe*,StorageCredentialResolutionTests,StorageConfigDtosTests'
server_tests test '-Dtest=StaticCredentialApiTests#newCloudCatalogCannotSilentlyUseProcessIdentity+changingLocalCatalogToCloudRequiresCredentials+workloadCatalogsRoundTripWithoutSecretFields+capabilitiesExposeChoicesWithoutCredentials,StaticCredentialDisabledApiTests'
mvn -o -pl :lakehouse-rest-engine-storage -am test -Dtest=CloudSessionTests -Dsurefire.failIfNoSpecifiedTests=false
(cd lakehouse-rest-console && node --test tools/storage-tests/*.test.mjs)
python scripts/test-storage-workload.py
python scripts/test-storage-refresh.py
python scripts/test-cloud-refresh.py
python scripts/test-native-cloud.py
JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xms32m -Xmx768m" \
  MAVEN_OPTS="-Xmx320m" CLOUD_ENGINES=flink-2.3,flink-1.20 python scripts/test-native-cloud.py --checkpoint
```

原生 SQL 与引擎跨期组覆盖 Iceberg 区域修复。随后补入 Paimon 冷启动重取逻辑，用引擎会话单测及双版本 Flink 跨进程恢复验证。恢复组在高负载下曾因等待第二个 JVM 退出超过 45 秒而失败。最终复验限制 JVM 资源并串行运行，保留原始票期、退出超时与逐行断言。

**尚缺真实云端证据**　FRS-0077 的第三个场景保留待验收。取得专用 OBS 委托、COS CAM 角色与隔离桶后，分别在 Paimon、Iceberg 上核对服务端实际签发与请求身份、允许和拒绝的前缀、首票到期前后读写、撤权后拒签及恢复。只记录脱敏的请求标识、状态、作用域和时间，不留存密钥、令牌或签名 URL。FRS-0075 的云权限边界和 FRS-0078 的真实 S3 保护仍需独立验证。

## 工作负载身份与 Flink 复验

[身份模拟脚本](../../scripts/test-storage-workload.py) 分别启动隔离服务，验证 Java SDK 通过 EKS Pod Identity、IRSA、EC2 IMDSv2 获取签名身份。模拟 STS 核对来源、会话策略与有效期，并覆盖越界位置、撤权、拒签和恢复。身份测试与引擎测试分开运行，引擎使用测试密钥扮演角色。

默认执行 Spark 和 Flink 两组，可用 `REFRESH_ENGINES=flink` 单独复验 Flink。Flink 1.20 和 2.3 通过 Paimon Catalog 加载表，在同一个 FileIO 上读取探针三次，检查首张 12 秒票据到期前后均能用新票读取。测试检查服务端返回的到期时间和对象端实际使用的会话，不覆盖生产集群长作业。

## OBS 与 COS 任务验收

按[部署说明](../integration/object-storage.md#obs-与-cos-长作业自动续期)准备依赖，设置 JAVA_HOME 指向 JDK 17，从根目录运行 `python3 scripts/test-cloud-refresh.py`。脚本只使用 Python 标准库，Maven 以离线模式启用 cloud-refresh。可用 `CLOUD_ENGINES=spark-3.5,flink-2.3` 选择部分版本。

| 本地引擎 | Paimon OBS | Paimon COS | Iceberg OBS | Iceberg COS |
| --- | --- | --- | --- | --- |
| Spark 3.5.9 | 通过 | 通过 | 通过 | 通过 |
| Spark 4.1.2 | 通过 | 通过 | 通过 | 通过 |
| Flink 1.20.5 | 通过 | 通过 | 通过 | 通过 |
| Flink 2.3.0 | 通过 | 通过 | 通过 | 通过 |

每个版本执行一次本地 SQL 查询，通过标量函数 cloud_transfer 向算子传入四个从真实连接器加载的表级 FileIO。Flink 函数关闭确定性优化，Spark 使用 range 列作为入参。验证首张 30 秒模拟票、临期拒签与恢复、新票于首票过期前生效，以及过期后仍能 GET 和 PUT。对象端检查路径、身份标识、会话令牌、有效期及读写内容。Iceberg 额外复用同一个 InputFile，测试越界和缺少会话令牌。每个版本需出现一次 PASS，缺失结果或跳过测试均不算通过。

同一任务同时打开四对流，每个对象长 10 MiB 加 17 字节。先读取 64 KiB 并上传首片，再撤销取票权限，分别检查在途签名器和新流取票被拒。恢复权限后等待所有流首个请求所用的凭据过期。在同一输入流定位到末字节再回到 64 KiB 处，逐字节比对余下内容。在同一输出流写完并提交。回环服务校验跨期 Range 请求、唯一上传 ID、分片编号、ETag、提交清单和拼接内容，拒绝重复上传或重复提交。COSN 另检查 CRC64。

引擎用例模拟 REST 与对象端，使用真实 OBSA 和腾讯云 COSN 客户端。服务端 H2 和云端换票走独立的 ObsAgencyTests 与 CosCamTests。上述函数用例专门验证流操作与拒签恢复。原生 SQL 读写使用下面的独立用例。

### 原生 SQL 写入和扫描

在本地配置 JDK 17 和已缓存依赖的 Maven 仓库，运行 `python3 scripts/test-native-cloud.py`。通过 `CLOUD_ENGINES=spark-3.5,flink-2.3` 可选择版本。每个版本分别启动回环模拟服务和独立的引擎进程，在同一进程依次执行 Paimon OBS、Paimon COS、Iceberg OBS、Iceberg COS。每个版本要求四个 PASS、无过期请求、无未完成的分片上传，且 Maven 构建成功。

1. 原生 `INSERT INTO … SELECT` 生成 10,000 行数据。Spark 使用 range，Flink 用两个 VALUES 数据集交叉连接。每行包含 0 到 9,999 的整数 ID 和由 ID 确定的 1,280 字符内容。连接器生成无压缩 Parquet 文件、清单和快照。模拟 REST 服务接收 Paimon commit 或 Iceberg 快照与 main 引用更新。
2. 票期为 3.5 秒，分片大小为 5 MiB。模拟对象端延迟首片响应至签名凭据过期。后续分片和合并请求必须携带有效新票并沿用原上传 ID，提交清单必须匹配全部分片编号和 ETag。
3. 原生 SELECT 从已提交的表读取数据。模拟端按 Parquet 输入流的每次打开分别记录 Range 请求，延迟首段响应，在同一条流上确认原票过期后又用有效票读取不同偏移。SQL 检查总行数、不同 ID 数、最小值、最大值和内容不符行数，预期分别为 10,000、10,000、0、9,999 和 0。逐行内容校验要求实际扫描数据列。
4. 该组使用原生 Spark SQL 和 Flink 批 SQL，未注册测试 UDF。模拟端只实现本用例所需的单次追加、快照回读和对象操作。没有验证真实云 IAM 与签名接受度、生产 Catalog 提交及并发冲突。流式恢复见下一节。

| 本地版本 | Paimon OBS | Paimon COS | Iceberg OBS | Iceberg COS |
| --- | --- | --- | --- | --- |
| Spark 3.5.9 | 通过 | 通过 | 通过 | 通过 |
| Spark 4.1.2 | 通过 | 通过 | 通过 | 通过 |
| Flink 1.20.5 | 通过 | 通过 | 通过 | 通过 |
| Flink 2.3.0 | 通过 | 通过 | 通过 | 通过 |

本轮共回读 160,000 行。16 组各完成 3 个分片，OBS 每组在一次打开内记录到 4 次 Range GET，COS 每组为 15 次。请求次数受文件布局和预读窗口影响，验收以同一流确实跨期、同一上传 ID 的后续分片与合并使用有效新票、数据完整为准。

### Flink 流式 Checkpoint 与进程重启恢复

使用 JDK 17 和已缓存的 Maven 依赖，在仓库根目录运行 `python3 scripts/test-native-cloud.py --checkpoint`。可通过 `CLOUD_ENGINES=flink-1.20` 或 `CLOUD_ENGINES=flink-2.3` 单独运行。每版应产生四组 RECOVERED 和 PASS，且 Maven 构建成功。单独运行 JUnit 时缺少模拟服务端口会跳过用例。

[流式用例](../../lakehouse-rest-flink/shared/src/it/java/io/github/melin/lakehouse/rest/flink/CloudCheckpointTests.java) 以并行度 1 启动本地 MiniCluster，关闭进程内自动重试。文件源持续监听输入目录，算子用 ListState 记录下一行 ID，Flink SQL 将数据写入 Paimon 或 Iceberg。回环服务跨两次 JVM 启动保留对象和提交历史，包括 Paimon 恢复时用于识别已提交数据的快照文件。

1. 首批写入 ID 0 至 9,999。等待 Checkpoint 完成通知和首个表快照提交后，再投递第二个文件。算子读到 ID 10,499 时阻塞，父进程强制终止该作业 JVM，确认只提交了一个快照。
2. 等待此表旧凭据全部到期。新 JVM 从带有 `_metadata` 的外部化 Checkpoint 目录启动。校验恢复标志、算子状态和源实际输出顺序，要求从 ID 10,000 重放。新上传须使用有效新票，后续 Checkpoint 编号必须递增。
3. 等待第二次 Checkpoint 与第二个快照，取消持续监听的作业。独立批 SQL 扫描两个 Parquet 文件，核对 20,000 行、20,000 个不同 ID、范围 0 至 19,999、内容错误 0 行。两个文件分别执行前述跨期分片上传和同一流跨期 Range 校验。拒签或未完成的分片上传均使测试失败。

| 本地版本 | Paimon OBS | Paimon COS | Iceberg OBS | Iceberg COS |
| --- | --- | --- | --- | --- |
| Flink 1.20.5 | 通过 | 通过 | 通过 | 通过 |
| Flink 2.3.0 | 通过 | 通过 | 通过 | 通过 |

本轮 8 组均从 `chk-1` 恢复到不同 PID 的进程并完成 `chk-2`。合计回读 160,000 行，每组两个文件各上传 3 个分片。OBS 每个文件记录到 4 次 Range GET，COS 每个文件为 15 次。请求次数只作为观测结果。

Checkpoint 和输入文件位于本机文件系统。OBS 与 COS 模拟端承载表数据和表元数据。此用例覆盖作业进程退出后的状态恢复与未提交输入重放，不覆盖将 Checkpoint 放在云端、跨机器 HA 调度、真实云权限或进程退出后沿用原上传 ID。

## 两版 Spark 的历史结果

每版执行三个测试，均无跳过。下表记录服务端传回的到期时间（Unix 毫秒），不记录密钥。Paimon 和 Iceberg 在首票到期前约 4 秒和到期后约 0.5 秒读取同一路径。Lance 在首票过期后显式重取。

| Spark | 协议 | 首票到期 | 临期读取所用票到期 | 跨期读取所用票到期 | 结果 |
| --- | --- | ---: | ---: | ---: | --- |
| 3.5.9 | Paimon | 1797683949000 | 1797683957000 | 1797683961000 | 自动刷新通过 |
| 3.5.9 | Iceberg | 1797683978000 | 1797684866000 | 1797684866000 | 自动刷新通过 |
| 3.5.9 | Lance | 1797683965000 | — | 1797683977000 | 显式重取通过 |
| 4.1.2 | Paimon | 1797683998000 | 1797684006000 | 1797684010000 | 自动刷新通过 |
| 4.1.2 | Iceberg | 1797684027000 | 1797684915000 | 1797684915000 | 自动刷新通过 |
| 4.1.2 | Lance | 1797684014000 | — | 1797684026000 | 显式重取通过 |

- **Paimon 2.1.0** 开启 `data-token.enabled`，通过 Spark Catalog 加载一次表。复用同一 FileIO，观察到 `GET /v1/pa/databases/db/tables/orders/token` 首次取票和后续自动刷新。
- **Iceberg 1.11.0** 使用 `X-Iceberg-Access-Delegation: vended-credentials` 加载表，首票取自委派响应。复用同一 S3FileIO，检查 `client.refresh-credentials-endpoint` 和后台提供方使用的 `credentials.uri` 指向同一个表级 `credentials` 路由。服务端仅对 S3 会话补充后一个相对路径。长期凭据不宣告刷新。
- **Lance 0.8.0** 通过 Spark Catalog 列表获取完整 ID，沿用插件配置连接 Lance Namespace。普通 describe 无密钥，客户端两次用请求体 `vend_credentials=true` 显式申请，调用方分别使用返回的会话和位置经 AWS SDK 读取探针。未验证 Lance 原生数据集读取或长作业自动续期。

首票模拟只剩 12 秒有效期。Iceberg 会提前 5 分钟刷新，若一直给它 12 秒票，客户端会连续调用刷新接口。因此模拟签发器在独立刷新时签发 900 秒票，代理模拟 150 毫秒往返，测试设置缓存比例 0.02。Spark 3.5.9 和 4.1.2 分别发出 3 和 2 次独立刷新请求，每版限定在 1 至 10 次。这个上限是测试断言，不是生产限流。真实部署应确保续票寿命大于连接器的提前刷新窗口。

## 授权与失败恢复

同一普通读者逐协议验证首次获票、撤销 `USE_CREDENTIAL` 后 403、重新授权、清空目录凭据缓存、模拟 STS 拒签后 5xx 且无票、恢复签发后获票。撤权只阻止再次下发，不证明云端已签发票据提前作废。

服务端定向回归共 16 类、126 项通过，无跳过。`LanceRestCatalogApiTests` 覆盖请求体和查询参数冲突、表 ID 不一致。`VendingCredentialProviderTests` 覆盖静态凭据不宣告续期、无到期时间、已过期或缺会话令牌的 STS 响应。`StorageCredentialCacheTests` 覆盖并发签发、失败不缓存以及撤销期间的回填。`MultiFormatGovernanceTests` 和 `StaticCredentialStateTests` 分别覆盖行列保护和静态凭据停用。

## 复验

从仓库根目录执行，设置 `JAVA_HOME` 指向 JDK 17，准备好 Maven 本地依赖与控制台静态资源。使用隔离 Python 环境安装 `moto[server]`。脚本使用已打包的服务端 JAR，改动服务端后先重新打包。

```bash
mvn -o -pl :lakehouse-rest-server -am package -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=VendingCredentialProviderTests,LanceRestCatalogApiTests,StorageMatrixApiTests,MultiFormatGovernanceTests,StaticCredentialStateTests,WriteTicketTests,CredentialRevokeApiTests,StorageCredentialCacheTests,ServerSideCredentialTests,IcebergDelegationAccessTests,LanceCredentialAccessTests,IcebergRestCatalogApiTests,PaimonRestCatalogApiTests,CatalogEndpointAuthorizationTests,GovernanceArchitectureTests,LayerArchitectureTests
python3 -m venv /tmp/lakehouse-refresh-venv
/tmp/lakehouse-refresh-venv/bin/python -m pip install 'moto[server]==5.1.22'
/tmp/lakehouse-refresh-venv/bin/python scripts/test-storage-workload.py
/tmp/lakehouse-refresh-venv/bin/python scripts/test-storage-refresh.py
```

[服务与签发模拟脚本](../../scripts/test-storage-refresh.py) 自动启动 [StorageRefreshTests](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/StorageRefreshTests.scala)。单独执行 Maven 时未提供隔离端口会跳过该类，不能作为通过证据。
