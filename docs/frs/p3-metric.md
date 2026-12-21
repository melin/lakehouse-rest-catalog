# 受治理的支付客户数

FRS-0153 交付一个固定的指标模板。服务端按已审批的字段标识和版本编译计划，直接使用 Iceberg 和 Paimon 的原生读取器。业务规则、描述、依据中的文本不会成为 SQL。Lance 工单只能作为独立上下文，不进入扫描和计数。其他聚合仍用于登记口径。

## 定义及发布

在业务语义控制台依次创建下列定义。每一层都需要先送审，由其他拥有 PUBLISH 的主体发布，再建立下一层依赖。读者需要域 READ 和两张表的 SELECT。表名或列名变化时按稳定 ID 核对，不能用同名对象替换。

| 标识示例 | 类型 | 绑定或依赖 |
|---|---|---|
| orders | ENTITY | Iceberg 订单表的字符串客户键 |
| customers | ENTITY | Paimon 客户表的字符串客户键 |
| relation | RELATION | 依次引用 orders、customers，基数 MANY_TO_ONE |
| status | DIMENSION | 订单表字符串支付状态 |
| test | DIMENSION | 客户表布尔测试标志 |
| paid | METRIC | 订单客户键、支付时间字段、客户粒度，聚合 PAID_CUSTOMERS，依赖依次为 relation、status、test |

指标草稿示例中的标识和字段号需与实际资产一致。

```json
{
  "kind":"METRIC","name":"支付客户数","grain":"客户",
  "aggregate":"PAID_CUSTOMERS","timeField":3,
  "binding":{"catalogId":"ice","tableId":"orders","fieldId":1},
  "dependencies":["relation","status","test"]
}
```

仅统计支付状态严格为 SUCCESS、非空且非纯空白客户键、能匹配到唯一客户且测试标志为 false 的订单。客户键按字符串原值去重，不自动修剪或忽略大小写。按 Asia/Shanghai 上一自然月计算，起点包含、终点排除。带时区时间按瞬时值比较，无时区时间按上海本地时间解释。退款不追溯，区域限制由行策略施加，接口不接受任意筛选或 SQL。

## 运行与质量门禁

在「当前生效」点击「计算上月」，或请求 `POST /api/management/v1/business-domains/sales/metrics/paid/versions/1/execute`。版本必须仍然生效，调用者不能提交表名、快照、列或执行结果。过期版本和无访问权限的定义不返回口径内容。不同表使用各自独立的快照，不保证跨表事务一致性。

1. 为每张表配置至少一条启用的质量规则。示例对支付状态、测试标志做完整性检查。由服务管理员对当前快照发起非抽样全量巡检，使用 `snapshot:<id>` 作为输入。执行前需已有成功回写，本接口不启动巡检。
2. 两侧必须完整读取，按当前调用者的行策略裁剪，依赖字段被隐藏或掩码时禁止计算。单表试点限制为 10 万行、8 个文件或分片、64 MiB 读取预算、5 秒读取时间预算。文件与字节统计遵循原生读取器口径。未穷尽输入或超预算时丢弃部分结果。
3. 取同表同快照最近记录。必须是 24 小时内的管理员全量巡检，状态 SUCCEEDED、提交 NOT_APPLICABLE。当前每个启用规则版本都必须有通过记录，不能有失败或未知行，统计输入行数需与过滤前实读行数一致。即使质量记录通过也会检查可见客户键唯一性。
4. 成功响应包含 value、executionId、定义版本、时间窗口和 inputs。每项输入包含表 ID、快照字符串、策略摘要和巡检 ID。执行日志记录主体与执行依据，不打印数据行。快照用字符串传输，避免浏览器对长整数舍入。

| 原因 | 处理方式 |
|---|---|
| UNSUPPORTED_PLAN | 检查聚合、依赖及固定版本，必要时重新送审 |
| DUPLICATE_CUSTOMER | 修复客户键重复，刷新快照与巡检 |
| QUALITY_UNAVAILABLE | 核对两份最新全量巡检、规则版本与结果时效 |
| POLICY_OR_ENGINE_UNAVAILABLE | 检查策略、字段身份、存储读取、预算或运行中权限变化 |

降级响应不含 value，控制台不能把缺失结果显示为零。当前没有任意指标表达式、跨表统一事务快照或独立执行历史库。

## 复验

使用 JDK 17。以下命令在临时 Python 环境创建真实 Lance 表，Java 测试创建本地 Iceberg 与 Paimon 表并写入 Parquet。省略 METRIC_LANCE_PYTHON 时只登记 Lance 上下文，不写五条工单。

```bash
envdir=$(mktemp -d)
python3.11 -m venv "$envdir"
"$envdir/bin/python" -m pip install pylance==15.0.0
export METRIC_LANCE_PYTHON="$envdir/bin/python"
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest='BusinessMetricTests,MetricInputTests,IcebergPreviewTableTests,PaimonPreviewReadTests,PolicyPreviewTests,QualityScheduleTests,BusinessMcpTests,BusinessSemanticTests,BusinessAccessTests,*ArchitectureTests,FlywayBaselineTests,*DdlGeneratorTests,MultiFormatGovernanceTests,DataPolicyApiTests' test
```

另用 Chrome 验收时，在运行上面的 Maven 命令前构建控制台并配置测试依赖。浏览器测试访问临时回环服务，点击「计算上月」，检查本人范围内的值和两侧快照字符串，并验证未知策略只展示定义和原因。

```bash
(cd lakehouse-rest-console && npm run build)
deps=$(mktemp -d)
npm install --prefix "$deps" --ignore-scripts playwright-core@1.56.1
export NODE_PATH="$deps/node_modules" CHROME_BIN=/path/to/chrome METRIC_BROWSER=true
```

业务定义经申请、送审、独立发布后执行。质量验收用真实规则和运行申请、单次令牌及结果接口，替代远程派发，在测试进程对已知完整行数的输入逐行求值。没有启动外部 Spark 质量作业。测试验证 A 两单、B 一单、测试客户、空键、边界和失败订单，结果为 2。加入五条 Lance 工单后仍为 2。仅能看到 A 的调用者通过管理 API 得到 1。额外覆盖撤销 SELECT、巡检缺失及过期、重复客户、未知策略算子、长键、错位字段 ID 与不完整读取。
