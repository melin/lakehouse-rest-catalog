# 统一资产搜索使用与验收

[正式规格](../../openspec/specs/asset-search/spec.md) · [范围决策](backlog-review-plan.md#frs-0154)

## 入口和示例

控制台「概览 → 资产搜索」对应 `/console/search`。例如分析师输入“支付客户数”，找到已发布的业务指标后进入所属业务域查看口径。输入 `customer`，选择“字段”，可以比较三个表格式下可见的同名字段。要精确定位订单表的字段，可输入 `ice.sales.orders.customer`。普通单词不会因为父表名相似而召回整表字段。

搜索接口为 `POST /api/management/v1/asset-search/query`。沿用管理面身份。示例请求如下。

```json
{"query":"customer","kind":"COLUMN","format":"ICEBERG","offset":0,"limit":20}
```

| 参数 | 规则 |
| --- | --- |
| query | 必填，最多 128 个字符。统一大小写、全半角和连续空白。空格分词，所有词必须在同一对象匹配。% 和 _ 按字面量处理。 |
| kind | 省略时搜索所有类型。物理类型为 TABLE、COLUMN、TAG。业务类型为 TERM、METRIC、ENTITY、DIMENSION、RELATION。 |
| catalog / format | 按目录前缀和目录格式精确筛选。业务定义按直接绑定的目录筛选，未绑定定义没有目录。 |
| domain / owner | 指定域时只返回业务定义。负责人分别取表负责人和业务域负责人。 |
| offset / limit | 从 0 开始，默认每页 20 条，最多 100 条。在授权、匹配和排序后分页。 |

返回 hits、total、可选的 ticket 和管理员可见的 stats。表、字段和标签点击后进入所属表详情。业务结果包含 domain、key、version，点击后查看当前生效定义。命中标签的说明为标签值。重复查询会重新验权，旧结果不构成访问凭证。

## 权限与排序

- 只检索元数据。物理资产要求表 SELECT，治理标签额外要求目录 DESCRIBE。仅返回已启用且引用匹配的标签。排除当前策略隐藏或脱敏的字段及其标签。表级标签使用空列名。
- 业务定义须已发布且生效，当前主体有域读取权，依赖和绑定有效。MCP 仍使用用户和应用的可见版本交集，统一入口不会扩大 MCP 工具范围。
- 相关性按名称或标识精确、别名精确、名称前缀、名称包含、别名包含、说明包含、多字段命中的顺序排列。同分用类型、名称和坐标稳定排序。按显式别名支持中英文对应，不自动推断同义词。
- 直接读取现有元数据，未增加索引服务或外部模型。Paimon、Iceberg 使用目录 schema，Lance 按现有治理读取器读取 manifest。物理表按主键每批最多 512 行投影，不读取 Iceberg 整份 metadata_doc。业务定义沿用看板权限与有效版本判断。

## 统计口径

首屏搜索统计一次，命中率为有结果搜索数除以搜索数。后续分页通过 URL 参数 ticket 传回首屏返回的随机标识。点击时请求 `POST /api/management/v1/asset-search/click`，正文为 `{"ticket":"首屏返回值"}`。同一主体的一次有效搜索只统计首次点击。点击率为发生点击的搜索数除以有结果搜索数。无分母时显示“—”。点击代表用户选择结果，不代表详情已加载成功。

仅服务管理员收到本实例启动以来的 searches、hits、misses、clicks。计数不含关键词、主体或资产名称。点击校验仅在本机内存保留随机凭证、主体、条件摘要和过期时间，最多 4096 条，15 分钟过期。重启清零，跨实例分页和点击可能丢失统计。原业务反馈与引用统计继续单独计算。

## 回归记录

基线 ca4fe5f 加本次工作区。JDK 17、H2、本地真实文件表和 Chrome。脚本使用已有的 Playwright、Chrome 和 Lance 验收环境，不新增运行依赖。执行以下命令前设置 NODE_PATH、CHROME_BIN 和 METRIC_LANCE_PYTHON，分别指向提供 playwright-core 的目录、浏览器和已安装 lance / pyarrow 的 Python。

```bash
(cd lakehouse-rest-console && npm test && npm run build)
python3.11 scripts/verify-console.py
METRIC_BROWSER=true mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true \
  -Dtest='AssetSearchTests,BusinessSemanticTests,BusinessAccessTests,BusinessMcpTests,BusinessMetricTests,DataPolicyApiTests,*ArchitectureTests' \
  -Dsurefire.failIfNoSpecifiedTests=false test
python3.11 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
```

| 验收项 | 观测 |
| --- | --- |
| FRS-0173 | 管理员命中三种格式的 customer。授权用户只看见 Iceberg 和 Paimon 两列。Chrome 从空结果再次查询，点击“支付客户数”进入指标详情，原有计算与阻断提示均通过。 |
| FRS-0174 | 精确名称、前缀、包含、说明的顺序符合预期。别名排在说明之前。单条分页、重复查询、全角输入和多词匹配通过。 |
| FRS-0175 | 撤销订单表权限后，依赖指标和订单表不再出现，customer 只剩一列。模拟字段策略、停用与失效标签、无权业务域和应用撤权均通过。 |
| FRS-0176 | 翻页、跨主体、重复与过期点击未重复计入。三次搜索、两次命中、一次无结果、一次有效点击。管理端有汇总，普通用户无汇总。 |

服务端定向回归 47 项、前端测试 167 项、控制台离线检查 266 项通过。浏览器用例已计入服务端回归。

## 真实数据库并发复验

[双库性能、验收与配置](asset-search-load.md)覆盖 10,100 张表、按授权缩小加载范围、事务前排队与 48 并发。搜索繁忙时可能返回 HTTP 503，客户端应退避重试。[双实例持续压测](asset-search-soak.md)记录每实例连接预算、权限切换和清单读取。

## 第五批大目录性能对比

[性能用例](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AssetSearchPerformanceTests.java)使用 JDK 17、H2 内存库、本地 FILE 和单请求串行执行。两个目录各有 2,000 张 Paimon 或 Iceberg 元数据表，另一个目录有 100 张 Lance 表，每张表使用独立的测试清单。每表一列 amount，无标签、无业务定义。reader 在每个目录只拥有 orders_0 的 SELECT。这里测量目录服务搜索，未启动 Spark，也不读取业务数据。

以 `2bdb9a3` 加相同测试文件为基线。每项预热一次，随后连续执行五次，每页 20 条。耗时与当前线程分配字节取中位数，SQL 为最后一次 Hibernate 准备语句数，清单为最后一次 LanceCatalogSupport.manifest 调用数。线程分配量不代表峰值堆占用。每次断言命中总数及整页结果与预热一致，两个版本的五组序列化结果摘要逐项一致。

| 查询 | 总数 | 毫秒，前 → 后 | 分配 MiB，前 → 后 | SQL，前 → 后 | 清单，前 → 后 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 管理员 TABLE orders 首屏 | 4,100 | 157.43 → 41.56 | 20.56 → 13.20 | 9 → 15 | 0 → 0 |
| 管理员 TABLE orders 偏移 3,000 | 4,100 | 141.05 → 62.81 | 20.57 → 13.25 | 9 → 15 | 0 → 0 |
| reader COLUMN amount | 3 | 1,939.15 → 52.22 | 216.07 → 5.27 | 12,315 → 35 | 1 → 1 |
| 管理员 TAG none | 0 | 651.59 → 4.27 | 116.42 → 0.15 | 12,309 → 13 | 100 → 0 |
| 管理员全部类型 amount | 4,100 | 328.19 → 277.30 | 132.05 → 37.99 | 12,310 → 28 | 100 → 100 |

- 表名搜索增加了分批往返，减少了单批加载量。精确总数仍需遍历筛选范围。排名堆最多保留 `min(命中数, offset + limit)` 条，深页所需空间随偏移量增长，跨请求不固定目录快照。
- 每次请求按目录建立有效授权与策略索引。显式掩码分批查询，显示标签或展开标签策略时读取目录标签。大量策略、标签、业务定义和远端对象存储延迟需单独评估。
- 物理表通过授权后才解析字段。仅表名、无可用标签的纯标签查询跳过清单。全类型查询为保证精确召回仍检查全部可见候选。受保护 Lance 表共用一次读取，下一次请求重新定位版本，详见[字段漂移回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)。
- 本节数字仅用于 H2 本地对照，未覆盖生产 MySQL、PostgreSQL 执行计划或高并发，也不设耗时通过阈值。

在仓库根目录执行以下命令。复测旧版时将上述性能用例单独复制到基线工作树的同一相对路径，两次使用相同 JDK 和参数，比较 BENCH 输出。

```bash
export JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=3 -XX:MaxRAMPercentage=10"
mvn -B -ntp -pl :lakehouse-rest-server -am -Dfrontend.skip=true \
  -Dsurefire.failIfNoSpecifiedTests=false -Dtest=AssetSearchPerformanceTests -Dsearch.benchmark=true test
mvn -B -ntp -pl :lakehouse-rest-server -am -Dfrontend.skip=true \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='AssetSearchTests,BusinessSemanticTests,BusinessAccessTests,BusinessMcpTests,BusinessMetricTests,MultiFormatGovernanceTests,*Authorization*Tests,*Policy*Tests,*TagMask*Tests,*ArchitectureTests' test
```

第五批定向回归 134 项全部通过，性能用例单独执行 1 项通过。范围包括搜索、权限、行列策略、标签脱敏、三格式治理、业务语义和架构约束。OpenSpec 严格校验 38 项通过，FRS 正式场景通过 321/328，保留原有 7 项待验收。
