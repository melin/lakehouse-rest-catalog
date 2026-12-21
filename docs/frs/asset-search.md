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
- 直接读取现有元数据，未增加索引服务或外部模型。Paimon、Iceberg 使用目录 schema，Lance 按现有治理读取器读取 manifest。当前实现会遍历所选范围并在内存排序，宽范围查询的成本随表和版本数增长。未验证大规模并发性能。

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
