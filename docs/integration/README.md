# 接入指南

[文档首页](../README.md) · [架构指南](../architecture/README.md) · [验收记录](../frs/acceptance.md)

**第一次接入**先按[快速开始](quick-start.md)启动回环服务，然后在[管理接口](rest-api.md)登记测试目录。已有环境先[确认主体](authentication.md)。选择引擎后再看表格式章节，最后核对[文件访问](object-storage.md)。

## 经过实表验证的组合

| 引擎 | Paimon | Iceberg | 原生 Lance |
| --- | --- | --- | --- |
| Spark 3.5.9 / Scala 2.12 | 2.1.0 | 1.11.0 | bundle 0.9.0 |
| Spark 4.1.2 / Scala 2.13 | 2.1.0 | 1.11.0 | bundle 0.9.0 |
| Flink 1.20.1 | paimon-flink-1.20 | iceberg-flink-runtime-1.20 | 未纳入本项目实表验收 |
| Flink 2.3.0 | paimon-flink-2.2 | iceberg-flink-runtime-2.3 | 未纳入本项目实表验收 |

依据[实表读写与血缘报告](../frs/p1-warehouse-acceptance.md)。表中版本为仓库测试组合，不推断其他版本兼容。实表使用本地文件，真实云端状态见[凭据验收](../frs/p0-credential-refresh.md)。

## 示例约定

命令默认在仓库根目录运行。三个隔离测试目录依次命名为 paimon_catalog、iceberg_catalog、lance_catalog。每个格式示例假设使用空测试命名空间。示例会建库写表，重复操作请换新名称。配置中的 <TOKEN> 等占位符由部署系统替换，SQL 和 properties 文件不会自动读取 shell 变量。不要把生产密钥粘贴到命令历史或提交到版本库。

## 阅读导航

| 文档 | 读它的时机 |
| --- | --- |
| [本地快速开始](quick-start.md) | 在本机启动一套可丢弃的 H2 服务，先验证目录 API 与控制台静态资源，再接入引擎。 |
| [Spark 会话与多目录接入](spark.md) | 按 Spark 与 Scala 二进制版本选择连接器，在第一次创建 SparkSession 时同时加载需要的扩展。 |
| [Flink SQL 接入](flink.md) | 在 Flink SQL Client 中分别创建两个 Catalog，验证 Paimon 与 Iceberg 连接器发现和表读取。 |
| [Paimon REST 与主键更新](paimon.md) | 用同一个主键重复写入，检查第二次提交能否覆盖旧值，并在新会话中重读。 |
| [Iceberg REST 与快照](iceberg.md) | 先显式登记 ICEBERG 类型目录，再用两次提交验证按天分区和历史快照的可读性。 |
| [原生 Lance Namespace 接入](lance.md) | 用 Lance Spark 连接器声明位置、创建真实数据集，再对照目录描述与版本。 |
| [文件仓库与对象存储](object-storage.md) | 先用 FILE 验证目录和表读写，再按后端逐项核对仓库 URI、签名身份、允许位置与引擎取票。 |
| [主体换票与长作业续期](authentication.md) | 人机登录使用控制台配置，自动化使用经授权的主体。 |
| [REST API 与测试目录登记](rest-api.md) | 使用管理接口创建目录，再分别调用格式接口。 |
| [Kubernetes 部署与验收](kubernetes.md) | 部署前先确认镜像版本、元数据库、配置来源与共享仓库。 |
| [Prometheus 与质量告警](monitoring.md) | 分别验收服务指标和业务告警。 |
| [故障定位与复验](troubleshooting.md) | 先固定一次失败请求的主体、目录、表、版本与时间，再沿身份、元数据、文件、执行器的顺序缩小范围。 |
