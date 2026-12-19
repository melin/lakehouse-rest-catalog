# FRS-0169 存储兼容矩阵

[需求台账](../../FRS.md) · [验收记录](acceptance.md#frs-0169) · [OpenSpec](../../openspec/specs/vending/spec.md#requirement-云存储兼容矩阵)

本次用 JDK 17 验证两个边界。服务端用合成密钥和 H2 中登记的表请求真实 HTTP 路由。Spark 测试用相同键值构造会话的 Hadoop 配置，在本地加载适配器。两组测试独立运行，未把引擎连接到测试服务端，也未访问真实业务存储。表中 200 只证明服务端转发，不能据此认定连接器自动接收了 REST 凭据。

## 18 个组合

每行引擎加载项均已验证。Lance 仅实例化 `LanceNamespaceSparkCatalog`，未验证 Rust 数据面。406 和 501 表示本服务不支持该取票方式。真实读写列的“未实测”表示缺少隔离环境，不能推断底层引擎不支持读写。

| Spark / Hadoop | 格式与连接器版本 | 存储 | 引擎加载项 | 身份来源 | 显式取票 HTTP | 刷新 | 真实读写 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 3.5.9 / 3.3.4 | Paimon 2.1.0 | HDFS | HadoopFileIO / DFS | Hadoop 身份 | 501 | 引擎负责 | 未实测 |
| 3.5.9 / 3.3.4 | Paimon 2.1.0 | COSN | COSNPluginFileIO | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 3.5.9 / 3.3.4 | Paimon 2.1.0 | OBS | 显式 HadoopFileIO / OBS | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 3.5.9 / 3.3.4 | Iceberg 1.11.0 | HDFS | HadoopFileIO / DFS | Hadoop 身份 | 501 | 引擎负责 | 未实测 |
| 3.5.9 / 3.3.4 | Iceberg 1.11.0 | COSN | HadoopFileIO / COSN | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 3.5.9 / 3.3.4 | Iceberg 1.11.0 | OBS | HadoopFileIO / OBS | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 3.5.9 / 3.3.4 | Lance 0.8.0 | HDFS | Lance Catalog 实例化 | 无适配 | 406，code 0 | 不适用 | 未实测 |
| 3.5.9 / 3.3.4 | Lance 0.8.0 | COSN | Lance Catalog 实例化 | 无适配 | 406，code 0 | 不适用 | 未实测 |
| 3.5.9 / 3.3.4 | Lance 0.8.0 | OBS | Lance Catalog 实例化 | 无适配 | 406，code 0 | 不适用 | 未实测 |
| 4.1.2 / 3.4.2 | Paimon 2.1.0 | HDFS | HadoopFileIO / DFS | Hadoop 身份 | 501 | 引擎负责 | 未实测 |
| 4.1.2 / 3.4.2 | Paimon 2.1.0 | COSN | COSNPluginFileIO | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 4.1.2 / 3.4.2 | Paimon 2.1.0 | OBS | 显式 HadoopFileIO / OBS | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 4.1.2 / 3.4.2 | Iceberg 1.11.0 | HDFS | HadoopFileIO / DFS | Hadoop 身份 | 501 | 引擎负责 | 未实测 |
| 4.1.2 / 3.4.2 | Iceberg 1.11.0 | COSN | HadoopFileIO / COSN | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 4.1.2 / 3.4.2 | Iceberg 1.11.0 | OBS | HadoopFileIO / OBS | 目录静态密钥 | 200，静态转发 | 不续期 | 未实测 |
| 4.1.2 / 3.4.2 | Lance 0.8.0 | HDFS | Lance Catalog 实例化 | 无适配 | 406，code 0 | 不适用 | 未实测 |
| 4.1.2 / 3.4.2 | Lance 0.8.0 | COSN | Lance Catalog 实例化 | 无适配 | 406，code 0 | 不适用 | 未实测 |
| 4.1.2 / 3.4.2 | Lance 0.8.0 | OBS | Lance Catalog 实例化 | 无适配 | 406，code 0 | 不适用 | 未实测 |

## 部署和配置

- Spark 3.5.9 使用 Scala 2.12，4.1.2 使用 Scala 2.13。按版本选用 `paimon-spark`、`iceberg-spark-runtime` 或 `lance-spark-bundle`。新增依赖仅供矩阵测试，未打进服务端和引擎发行包。
- HDFS 使用 `storageType=FILE` 与 `hdfs://`。独立的 `storageType=HDFS` 返回 400。服务端和引擎各自配置 Hadoop 身份，控制台显示依赖运行环境。DFS 指 `org.apache.hadoop.hdfs.DistributedFileSystem`。服务端已有 HDFS FileIO，未验证 NameNode 连接、Kerberos 或委派令牌更新。
- 腾讯云 COS 使用 `storageType=COS` 和 `cosn://`。Paimon 加载 `paimon-cosn:2.1.0`，服务端也已包含该插件。Hadoop 路径加载 `hadoop-cos:3.4.3`、`cos_api-bundle:5.6.69` 和 `org.apache.hadoop.fs.cosn.CosNFileSystem`。保留 `fs.cosn.userinfo.secretId`、`fs.cosn.userinfo.secretKey`、`fs.cosn.bucket.region` 的大小写，`fs.cosn.useHttps` 默认 true。端点后缀见已有键族用例。
- 华为云 OBS 使用 `storageType=OBS` 和 `obs://`。加载 `hadoop-huaweicloud:3.4.3`、`esdk-obs-java:3.20.4.2`（含 OkHttp 3.14.2）和 `org.apache.hadoop.fs.obs.OBSFileSystem`。使用 `fs.obs.access.key`、`fs.obs.secret.key`、`fs.obs.endpoint`。Paimon 自动探测会请求桶，验收显式配置 HadoopFileIO。默认服务端无 OBS 原生 FileIO，打开文件时报缺少实现，需另行部署插件。
- Paimon `GET /token` 和 Iceberg `GET /credentials` 沿用表级 `USE_CREDENTIAL` 和长期密钥 `USE_SECRET` 校验。COSN 和 OBS 仅支持匹配的 URI 与完整静态密钥。仅有定位信息、错误的 `cos://` 或跨后端键族不会得到凭据。Iceberg 可选委派省略不支持的凭据，静态转发不提供刷新地址。Lance `describe` 显式请求 `vend_credentials=true` 返回协议不支持错误，普通描述不附密钥。

## 复验

[服务端矩阵测试](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageMatrixApiTests.java) 按后端参数化，覆盖默认插件、三协议 HTTP、可选委派、授权拒绝和不支持组合。权限拒绝另用授权桩验证缓存命中后的复核。[Spark 矩阵测试](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/StorageMatrixTests.scala) 每版三个用例，每个用例核验三种格式的加载项。复验时应看到每版均有三项通过和三行 `FRS-0169` 输出，不能将未激活参数时的跳过计为通过。

```bash
bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=StorageMatrixApiTests,StorageConfigApiTests,StorageCredentialResolutionTests,CatalogCredentialSourceTests
mvn -pl :lakehouse-rest-spark-3.5,:lakehouse-rest-spark-4.1 -am test \
  -Dstorage.matrix=true -Dtest=StorageMatrixTests -Dsurefire.failIfNoSpecifiedTests=false
```
