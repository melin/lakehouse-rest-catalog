# 故障定位与复验

[接入指南](README.md) · [文档首页](../README.md)

先固定一次失败请求的主体、目录、表、版本与时间，再沿身份、元数据、文件、执行器的顺序缩小范围。

## 最小排查路径

使用[REST 指南](rest-api.md)的 catalog_api 函数。以下只读取已登记的测试目录，执行前替换目录名。不要对陌生前缀直接发自动登记握手。

~~~bash
catalog_api "$BASE/api/management/v1/catalogs/paimon_catalog"
catalog_api "$BASE/v1/paimon_catalog/databases/shop/tables/orders"
~~~

管理接口可能需要更高权限。将同一条表请求与实际执行 SQL 的主体、连接地址、会话配置相比较。

| 现象 | 优先检查 | 复验 |
| --- | --- | --- |
| 401 或作业运行一段时间后失败 | 令牌到期、刷新窗口、签名配置 | [换票](authentication.md)后重新加载表 |
| 403、列表少表 | 主体、角色、目录范围和资源权限 | 使用原主体分别验证读表与取票 |
| 404 | 名称层级、Lance parent、快照是否过期 | 比较当前元数据与原始快照引用 |
| 409 | 目录冲突、旧版本写入或预览游标已失效 | 重读元数据或从第一页开始 |
| 406、501 | 具体端点和存储组合 | 对照[兼容矩阵](../frs/p0-storage-matrix.md) |
| 表可见但文件不可读 | 实际读取进程、挂载点、票据寿命 | 在同一引擎确认仓库路径与身份 |
| Spark 扩展未生效 | 会话创建时间、类路径、Scala 版本 | 新进程执行[读写复验](spark.md) |
| Flink 无法发现工厂 | 连接器版本、provider 所在类加载器 | 核对 lib 并重启相应进程 |
| 质量回写超时 | 主表、隔离表各自的提交凭证 | 按[运行恢复](../architecture/data-quality.md)先对账 |
| 历史血缘为空 | 采集开关、主体可见性、旧运行快照 | [区分历史不可用与零依赖](../architecture/lineage.md) |
| 监控无数据 | 开关、独立令牌、抓取状态 | [指标验证](monitoring.md) |

## 提交问题时附带

提供服务提交号、引擎及连接器版本、操作时间和时区、请求 ID、表 ID、快照或版本、最小 SQL、HTTP 状态和脱敏后的错误。隐藏密钥、Authorization 头、预签名参数与业务样本。

## 核对依据

规范 · [engineering](../../openspec/specs/engineering/spec.md)、[coordination](../../openspec/specs/coordination/spec.md)

实现与测试 · [CatalogEndpointAuthorizationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogEndpointAuthorizationTests.java)、[PolicyPreviewTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PolicyPreviewTests.java)、[SideEffectOutboxTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SideEffectOutboxTests.java)

[文档索引](README.md)
