# FRS-0077 引擎取票与刷新

[需求台账](../../FRS.md) · [验收记录](acceptance.md#frs-0077) · [协议约定](../../openspec/specs/vending/spec.md#requirement-引擎取票与刷新)

在 JDK 17 下运行打包后的 Catalog 服务、H2 、两个 Spark 版本和两个 Flink 版本的本地连接器。通过真实 REST 路由创建三个目录和表，Lance 使用 declare。STS 和 S3 仅绑定回环地址，使用合成会话。探针 GET 要求会话未过期、由对应协议实际返回，并校验读取内容。该测试覆盖连接器取票和对象读取，不覆盖表数据 SQL 扫描、云端签名校验或 IAM 权限。FRS-0075、0078 继续等待真实云资源。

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

每个版本执行一次本地 SQL 查询，通过标量函数 cloud_transfer 向算子传入四个从真实连接器加载的表级 FileIO。Flink 函数关闭确定性优化，Spark 使用 range 列作为入参。验证首张 18 秒模拟票、临期拒签与恢复、新票于首票过期前生效，以及过期后仍能 GET 和 PUT。对象端检查路径、身份标识、会话令牌、有效期及读写内容。Iceberg 额外复用同一个 InputFile，测试越界和缺少会话令牌。每个版本需出现一次 PASS，缺失结果或跳过测试均不算通过。

同一任务同时打开四对流，每个对象长 10 MiB 加 17 字节。先读取 64 KiB 并上传首片，再撤销取票权限，分别检查在途签名器和新流取票被拒。恢复权限后等待所有流首个请求所用的凭据过期。在同一输入流定位到末字节再回到 64 KiB 处，逐字节比对余下内容。在同一输出流写完并提交。回环服务校验跨期 Range 请求、唯一上传 ID、分片编号、ETag、提交清单和拼接内容，拒绝重复上传或重复提交。COSN 另检查 CRC64。

引擎用例模拟 REST 与对象端，使用真实 OBSA 和腾讯云 COSN 客户端。服务端 H2 和云端换票走独立的 ObsAgencyTests 与 CosCamTests。覆盖 SQL 算子内的流读写，未覆盖原生表扫描、SQL INSERT 提交、生产集群、真实云 IAM 或进程重启恢复。

## 两版 Spark 的实际结果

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
