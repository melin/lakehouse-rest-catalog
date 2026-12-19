# 文件仓库与对象存储

[接入指南](README.md) · [文档首页](../README.md)

先用 FILE 验证目录和表读写，再按后端逐项核对仓库 URI、签名身份、允许位置与引擎取票。

## 配置顺序

1. 从[目录登记](rest-api.md)的 FILE 示例开始。分布式环境要求所有读写方能在相同路径看到同一份文件。容器内的本地路径不会自动共享。
2. 切换对象存储时新建隔离测试目录，将 allowedLocations 限制到测试仓库前缀。分别验证服务端列表、实际写入和引擎读取。检查角色来源与签名配置，避免把存储显示名当作身份。
3. 以普通读者检查 SELECT 和适用的 USE_CREDENTIAL。对照可读表和受保护表。受保护表不能依靠下发原始存储密钥来执行行过滤。
4. 记录申请时间、到期时间、协议及状态码。撤权后检查新请求，同时等待旧会话到期。不要把密钥、签名完整 URL 或响应正文写进日志。

## 按协议检查取票

| 入口 | 请求方式 | 本地验收结论 |
| --- | --- | --- |
| Paimon | data-token.enabled=true，访问表级 token 路由 | 复用 FileIO 自动刷新 |
| Iceberg | 加载时设置 header.X-Iceberg-Access-Delegation=vended-credentials | S3 会话通过表级 credentials 路由续期 |
| Lance | describe 请求体指定 vend_credentials=true | 过期后显式重取，未验证原生长作业自动刷新 |

HDFS 使用引擎身份，Paimon、Iceberg 显式取票返回 501。COSN、OBS 在已测组合中使用静态转发。Lance 对这三类显式取票返回 406。详见[18 组加载与接口矩阵](../frs/p0-storage-matrix.md)。

## 不访问真实云资源的复验

使用 JDK 17、打包后的服务端、本地 Maven 缓存及隔离 Python 环境。脚本使用回环地址模拟 STS 与对象端点。

~~~bash
python3 -m pip install 'moto[server]==5.1.22'
python3 scripts/test-storage-refresh.py
~~~

核对[完整复验条件](../frs/p0-credential-refresh.md)。真实 S3、Azure、GCS、OSS 与受保护表的云端证据仍见 [FRS-0075](../frs/acceptance.md#frs-0075) 和 [FRS-0078](../frs/acceptance.md#frs-0078)。

## 核对依据

规范 · [storage](../../openspec/specs/storage/spec.md)、[vending](../../openspec/specs/vending/spec.md)

实现与测试 · [StorageFileIoFactory.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageFileIoFactory.java)、[StorageCredentialCache.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)、[StorageRefreshTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/StorageRefreshTests.scala)、[LanceCredentialAccessTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java)

[文档索引](README.md) · 下一篇 [主体换票与长作业续期](authentication.md)
