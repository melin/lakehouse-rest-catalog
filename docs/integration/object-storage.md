# 文件仓库与对象存储

[接入指南](README.md) · [文档首页](../README.md)

先用 FILE 验证目录和表读写，再按后端逐项核对仓库 URI、签名身份、允许位置与引擎取票。

## 配置顺序

1. 从[目录登记](rest-api.md)的 FILE 示例开始。分布式环境要求所有读写方能在相同路径看到同一份文件。容器内的本地路径不会自动共享。
2. 切换对象存储时新建隔离测试目录，将 allowedLocations 限制到测试仓库前缀。分别验证服务端列表、实际写入和引擎读取。检查角色来源与签名配置，避免把存储显示名当作身份。
3. 以普通读者检查 SELECT 和适用的 USE_CREDENTIAL。对照可读表和受保护表。受保护表不能依靠下发原始存储密钥来执行行过滤。
4. 记录申请时间、到期时间、协议及状态码。撤权后检查新请求，同时等待旧会话到期。不要把密钥、签名完整 URL 或响应正文写进日志。

按[厂商与认证字段表](../catalog-storage-auth-plan.md)选取凭据。AWS 平台身份用于服务端扮演目标角色，需预先配置[部署与租户授权](../management-api-contract.md#catalog-存储认证)。连接测试默认只读，写入测试会创建并尝试删除探针对象。测试后检查清理结果。

## 按协议检查取票

| 入口 | 请求方式 | 本地验收结论 |
| --- | --- | --- |
| Paimon | data-token.enabled=true，访问表级 token 路由 | 复用 FileIO 自动刷新 |
| Iceberg | 加载时设置 header.X-Iceberg-Access-Delegation=vended-credentials | S3 会话通过表级 credentials 路由续期 |
| Lance | describe 请求体指定 vend_credentials=true | 过期后显式重取，未验证原生长作业自动刷新 |

HDFS 使用引擎身份，Paimon、Iceberg 显式取票返回 501。原矩阵中的 COSN、OBS 使用静态转发。OBS 和 COSN 分别支持下述委托及 CAM 角色模式。Lance 对这三类显式取票返回 406。详见[18 组加载与接口矩阵](../frs/p0-storage-matrix.md)。

## 不访问真实云资源的复验

使用 JDK 17、打包后的服务端、本地 Maven 缓存及隔离 Python 环境。脚本使用回环地址模拟 STS 与对象端点。

~~~bash
python3 -m pip install 'moto[server]==5.1.22'
python3 scripts/test-storage-workload.py
python3 scripts/test-storage-refresh.py
~~~

核对[完整复验条件](../frs/p0-credential-refresh.md)。真实 S3、Azure、GCS、OSS 与受保护表的云端证据仍见 [FRS-0075](../frs/acceptance.md#frs-0075) 和 [FRS-0078](../frs/acceptance.md#frs-0078)。

## P1 本地复验

使用 JDK 17 和已备好依赖的 Maven 本地仓库。执行下列命令无需云账号或真实密钥。

```bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=CloudWorkloadIdentityTests,StorageRealmAuthTests,StaticCredentialApiTests,OssStsVendingTests,AzureSasVendingTests,GcsDownscopeVendingTests test
```

CloudWorkloadIdentityTests 在测试传输层将云请求转到本机随机端口。检查 ACK OIDC 投射令牌、ECS 元数据会话、Azure IMDS 与委托密钥、GKE 元数据服务与 Google STS。每种身份均覆盖未开启、目录越界、拒签、恢复、表级和目录级签发、撤权。测试不验证真实云端 IAM、签名接受度、对象读写或引擎长作业续期。真实联调前按[管理契约](../management-api-contract.md#p1-平台身份)配置并核验源身份。

## OBS 委托本地复验

JDK 17 下运行以下命令。需要本地 Maven 缓存含 Hadoop OBS 连接器 3.4.3、华为 OBS SDK bundle 3.25.10。构建生产服务时保留 `-Pobs-agency` 并按正常流程打包控制台。具体授权见[管理契约](../management-api-contract.md#p21-华为云-obs-委托)。

```bash
mvn -o -Pobs-agency -pl :lakehouse-rest-server -am -Dfrontend.skip=true \
  -Dsurefire.failIfNoSpecifiedTests=false -Dtest=ObsAgencyTests,StorageAuthenticationTests package
```

核实 ObsAgencyTests 的 5 个测试均实际运行。缺少插件时会跳过该类，跳过不算验收通过。测试将 IAM 请求和对象请求转到本机随机端口，无需云账号。

| 验证范围 | 本地结果 |
| --- | --- |
| 管理 API 与协议 | Paimon 和 Iceberg 可创建、回读并取得表级临时凭据。新建 Lance 委托目录被拒绝。 |
| 模拟 IAM | 检查委托方与委托名、读写策略、令牌轮换、越界、未授权租户、撤权、拒签、过期和缺少安全令牌。 |
| 实际 OBSA 连接器 | 同桶的目录票和表票分别携带对应的会话令牌完成 GET。3 秒模拟目录票到期后重新取票并读取，再用写票执行 PUT 和 DELETE。 |

本机回环端点仅在测试中使用 HTTP，生产下发配置启用 TLS、证书和主机名校验。模拟端验证请求携带的身份与策略内容，不验证真实云端签名或 IAM 权限执行。引擎侧需要另装 OBS 连接器，并确认其消费服务端下发的 fs.obs.* 配置。Spark、Flink 另按下文配置续期插件。

## COS CAM 本地复验

用 JDK 17 在仓库根目录运行以下命令。检查 CosCamTests 确实执行，未安装插件时该组会跳过。

```sh
mvn -Pcos-cam -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=CosCamTests,StorageAuthenticationTests,StorageMatrixApiTests test
```

- 使用 H2、合成身份和回环 STS、COS 端点。验证签名固定样例、源身份轮换、角色与目录授权、只读和读写策略、越界、撤权、拒签、过期、缺少令牌及 Lance 拒绝。测试代理只在本机使用 HTTP。
- 分别从 Paimon 的 token 和 Iceberg 的 storage-credentials 读取配置，保留原始键名填入独立 Hadoop Configuration。通过两种 HadoopFileIO 读取对象，模拟端检查临时 SecretId 和安全令牌。另验证服务端首票过期后重新取票读取、上传和删除。
- 引擎须安装 `com.qcloud.cos:hadoop-cos:3.3.0-8.3.2` 及对应 COS SDK，显式使用 HadoopFileIO。保持 `fs.cosn.userinfo.secretId`、`fs.cosn.userinfo.secretKey`、`fs.cosn.userinfo.sessionToken` 的大小写，沿用返回的 `fs.cosn.impl` 和 `fs.cosn.credentials.provider`。禁止把票交给 Paimon 2.1.0 内嵌的静态 COSN 插件。安装服务端插件不会改动外部引擎的类路径。JDK 17 下保留下发的上传缓冲参数，使用 32 MiB 堆内缓冲池，避免厂商默认磁盘映射操作依赖未开放的 JDK 内部类。
- 服务端测试与引擎续期测试分开执行。模拟端不验证真实云端验签、信任策略或 COS 权限执行。上线前分别验证允许及禁止路径、列举、分段上传和撤权。详见[部署示例](../management-api-contract.md#p22-腾讯云-cos-cam-角色)。

## OBS 与 COS 长作业自动续期

适用于 OBS 委托和 COS CAM 角色。先升级服务端，按前文启用对应签发器。两种协议返回的这两类票在凭据配置中包含 `lakehouse.session.expires-at-ms`，取值为云端会话到期的 Unix 毫秒。Paimon 外层的 `expiresAtMillis` 与这个值一致。

### 引擎部署

1. 用 JDK 17 执行 `mvn -pl :lakehouse-rest-engine-storage -am package`。把 `lakehouse-rest-engine-storage/target/lakehouse-rest-engine-storage-1.1.0-SNAPSHOT.jar` 和需要的下列厂商 JAR 分发给 Spark 驱动与执行器，或 Flink JobManager 和 TaskManager。各节点使用同一套依赖。插件不打包 Spark、Flink、Hadoop 或表格式运行时。
2. 把插件与引擎的 Paimon 或 Iceberg 运行时放在同一类加载器。Spark 可统一放在 `jars/`，Flink 放在 `lib/`。保留引擎自带 Hadoop。确认只有一套 COSN 实现，不能让 Apache 的同名旧类优先加载。
3. 此插件专用于短期会话。Paimon 通过 SPI 注册 `obs` 与 `cosn`，不要同时加载 `paimon-obs` 或 `paimon-cosn`。静态密钥作业保留原有插件与独立类路径。不要把两种云的源身份挂载到引擎。

| 存储 | 连接器 | 对应 SDK |
| --- | --- | --- |
| OBS | `org.apache.hadoop:hadoop-huaweicloud:3.4.3` | `com.huaweicloud:esdk-obs-java-bundle:3.25.10` |
| COS | `com.qcloud.cos:hadoop-cos:3.3.0-8.3.2` | `com.qcloud:cos_api-bundle:5.6.137.2` |

### 目录选项

保留已有的 REST 地址、warehouse 和主体认证。下表为各连接器需要的附加选项。Spark 给键名前加 `spark.sql.catalog.<目录名>.`，Flink 将其写在 CREATE CATALOG 的 WITH 中。Iceberg 的 io-impl 只用于启用对应临时身份的目录。

| 格式 | Spark | Flink |
| --- | --- | --- |
| Paimon | `metastore=rest`，`data-token.enabled=true` | `type=paimon`，`metastore=rest`，`data-token.enabled=true` |
| Iceberg | `type=rest`，另加下面两项 | `type=iceberg`，`catalog-type=rest`，另加下面两项 |

```properties
header.X-Iceberg-Access-Delegation=vended-credentials
io-impl=io.github.melin.lakehouse.rest.engine.storage.IcebergSessionIO
```

Paimon 使用 RESTTokenFileIO 的表级 token 接口。2.1.0 的提前刷新窗口为一小时，短票会频繁访问 Catalog，服务端按授权和缓存有效期复用云会话。Iceberg 首次使用表委派凭据，剩余时间进入初始剩余寿命的三分之一（最多提前五分钟）后，下次访问通过目录认证请求表级 credentials。新票必须匹配原表前缀。续票被拒时该次操作失败，恢复后可再次访问。作业是否重试由引擎策略决定。

### 同一条流跨期读写

升级服务端后再分发新版插件。Paimon 的表级 token 附带目录、库名、表名、表 ID、根路径、主体及适用的委派标识，以隔离进程内缓存。新版插件需要这些表级信息，旧服务端缺少必要字段时会拒绝打开流。Iceberg 使用表返回的刷新地址和原始授权前缀。无需新增 Catalog 配置。

OBS 与 COSN 在每次请求签名前检查凭据。剩余寿命进入三分之一窗口（最多提前五分钟）时，同一个客户端内的并发请求串行取票。续票会校验会话字段、有效期和原端点或区域。原票到期后，客户端保留到最后一条在途流关闭。Range GET 沿用原读偏移，分片上传沿用同一上传 ID，新分片和最终提交使用有效凭据。使用方应及时关闭流，读取期间保持源对象不变。

原生 SQL 作业需要更新引擎侧插件并重新启动使用它的作业。Flink 规划器关闭 Catalog 后，任务副本可用原表前缀重新授权。Paimon 异步写入沿用开流时的作业类加载器，Iceberg 的 Parquet 读写流保留底层包装器直到关闭。安装步骤和目录配置沿用上文。见[原生 SQL 验证](../frs/p0-credential-refresh.md#原生-sql-写入和扫描)。

Flink 作业进程退出后，可以从已完成且仍可访问的外部化 Checkpoint 恢复。恢复时要保留兼容的作业图、可重放的数据源和有效的平台授权。引擎恢复算子状态，连接器核对已提交的快照并为后续对象请求获取新凭据。Checkpoint 存储的访问权限需单独配置。见[本地进程重启验证](../frs/p0-credential-refresh.md#flink-流式-checkpoint-与进程重启恢复)。

续传以 SDK 请求为边界。已发出的单次 HTTP 请求无法中途重签。进程退出、任务重启、源对象被覆盖或授权被拒后的恢复由应用和引擎处理。主体令牌和平台源身份须另行维护。撤权不会立即销毁云端已发出的会话。回滚时先停止使用新插件的任务，再回滚服务端。见[本地任务验收](../frs/p0-credential-refresh.md#obs-与-cos-任务验收)。

## 核对依据

规范 · [storage](../../openspec/specs/storage/spec.md)、[vending](../../openspec/specs/vending/spec.md)

实现与测试 · [StorageFileIoFactory.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageFileIoFactory.java)、[StorageCredentialCache.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)、[StorageRefreshTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/StorageRefreshTests.scala)、[LanceCredentialAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java)

[文档索引](README.md) · 下一篇 [主体换票与长作业续期](authentication.md)
