# 数据质量治理设计（Data Quality / DQ）

> 现行规范与回归测试见 [数据质量](../openspec/specs/data-quality/spec.md)。

> Paimon、Iceberg 和原生 Lance 均可通过管理 API 发布规则、申请普通批次运行并幂等回写结果。三种格式的表详情共用手动巡检、调度管理、运行历史和详情。

> 已支持完整性、有效性、批内唯一性、时效性以及 FLAG、DROP、FAIL、QUARANTINE。巡检需要配置派发服务。其余维度、动作和页面按目标设计阅读。

> 外部参照：[Databricks Data Quality Management](https://www.databricks.com/discover/pages/data-quality-management)
> 的质量维度、Constraints、Expectations 与监控。Expectations 内建 warn、drop、fail，隔离属于组合模式。
>
> 本文回答五个问题：**规则存在哪、怎么表达（§4–§5）、Spark 侧怎么执行（§6）、
> 怎样跨表格式复用规则判定并分别验收写入（§6.2）、这条规则到底拦得住谁（§7）**。
> §8 是 API，§9 是控制台，§10 是与现有模块的边界，§11 是分期与验收。
>
> 配套产品原型：[`data-quality-mockup.html`](data-quality-mockup.html)——五个画面
> （规则列表 / 新建·编辑 / 运行历史与违规 / 通过率趋势 / 表详情联动），`#hash` 可直达。

---

## 1. 问题与结论

### 1.1 要解决的两个问题

**规则散落在引擎脚本里。** 同一个「订单金额不得为负」，Paimon 的 Flink 作业里写一遍、
Iceberg 的回填 Spark 脚本里写一遍、Lance 的导入任务里再写一遍。三份定义各自演进，
口径漂移无人察觉；规则本身不进 catalog，**「这张表到底有哪些质量约束」在目录里查不到**。

**坏数据处置不统一。** 有的作业直接失败、有的静默丢行、有的写进各自的 `bad_records` 目录。
处置方式写在代码里而不是登记在元数据里，出了问题无法回答「这条规则上次拦住多少行」。

### 1.2 一句话结论

**把质量规则变成 catalog 的一等元数据（集中登记、带版本与审计），由 Spark 在执行侧统一消费；
规则作用于 DataFrame 层，因此同一套规则可以由 Paimon、Iceberg 和 Lance 的 DataFrame 读取路径复用，写入动作需要逐连接器验收。**

> 注意「零改动」说的是**同一套规则、同一段 enforcer 代码可复用**，不是「不可绕过」。
> 本方案的强制点只落在「经过 enforcer 的写路径」上，覆盖面有明确边界——展开见 §7。

这正好补上 [`README.md` §6.1](../README.md) 所引文章里「Catalog 不只是表注册中心」缺的那块——
本仓已有权限、脱敏、血缘、审计，数据质量规则也按稳定表 ID 管理。

### 1.3 范围

| 做 | 不做 |
| --- | --- |
| 质量规则作为 catalog 实体：CRUD + 启停 + 版本/etag + 审计 | 替代调度系统的「任务依赖」——那是调度器的事 |
| 六维模型与四类处置的演进方向，一期使用 §11 的子集 | 自动发现/推断规则（profile 后自动建规则，P2 再议） |
| Spark 侧格式无关执行（ON_WRITE 写前校验、ON_READ 读后画像） | 在服务端重算数据（服务端不读数据文件，只存元数据与结果） |
| 运行结果、违规采样、指标快照落 catalog，控制台出趋势 | AI/模型层审计、SQL 执行限制——那些在 AI 应用层 |
| 敏感数据「识别后可挂脱敏规则」的挂钩点 | 敏感数据自动分类识别（独立能力，见 §12） |

---

## 2. 参考基线：Databricks 怎么做的，我们哪里不同

### 2.1 Databricks 的四块能力

| 能力 | 形态 | 关键点 |
| --- | --- | --- |
| 六维模型 | 概念框架 | 完整性 / 唯一性 / 有效性 / 一致性 / 准确性 / 时效性 |
| Constraints | 表属性（`NOT NULL` / `CHECK`） | 在 Delta 表上持久化；写入即校验，违反整事务回滚 |
| Expectations | 写在 Lakeflow/DLT 管道代码里 | 声明式 `EXPECT` / `expect_all`，配 `ON VIOLATION`（Fail / Drop / Retain） |
| Monitoring | Lakehouse Monitoring | 自动生成 Metric Tables（Delta）+ Dashboard，含 drift / 自定义指标 |

### 2.2 刻意的差异

| 维度 | Databricks | 本方案 |
| --- | --- | --- |
| 规则存放 | 写在管道代码里，绑 Delta + DLT | **集中存 catalog 元数据**，与引擎、格式解耦 |
| 生效范围 | 该管道 / 该 Delta 表 | 一条规则对 paimon / iceberg / lance 同源生效 |
| 消费方 | DLT 运行时 | 任何能读 catalog 的引擎（本期 Spark，Flink 留位） |
| 结果去向 | Event Log（Delta 表） | catalog 的 run / violation / metric 三张表 + 控制台 |
| 处置动作 | Fail / Drop / Retain | Fail / Drop / Quarantine / Flag（Quarantine 显式建隔离表） |

> 取舍一句话：**Databricks 把规则绑进「怎么算」，我们把它抽出来放进「目录是什么」。
> 代价是执行侧要自带一个 enforcer；收益是多格式、多引擎、可发现、可审计。**
> 本仓的定位是「Lakehouse REST Catalog」，规则属于目录资产，这个取舍是顺的。

---

## 3. 总体设计

一期使用受管 Spark 批作业和 Paimon 单目标表写入。目录服务管理规则、执行授权和运行记录。
执行器在申请运行后取得不可变的规则清单，锁定输入，再计算每行命中和每条规则统计。它根据规则
判定是否允许目标写入，并异步补报已确认的提交结果。控制台展示运行摘要和逐规则结果。

**当前覆盖范围**是经过 `QualityBatch` 的批量写入以及手动或定时只读巡检。上线前先升级 Spark 执行器，再发布新增维度和动作。
覆盖面、实际输入范围和采样口径随运行保存。作业未通过执行器的写入不计为已校验。

---

## 4. 数据模型

### 4.1 规则及版本

规则以稳定的 `ruleId` 为主键，使用 catalog 内稳定的表 ID 定位目标，逻辑表名仅供展示。
每次发布生成新的 `ruleVersion`，保存结构化 AST、作用域、列引用、严重程度、动作、阈值和启用状态。
更新以 `baseVersion` 作比较并返回 409 冲突。重命名由稳定表 ID 跟随，删表后停止新运行并保留历史，
同名新表有独立身份。一期同一表内按规则名约束唯一，允许同一列或维度挂多条规则。
表达式在发布与执行前均绑定 schema，缺列或类型漂移报 `SCHEMA_MISMATCH`。

### 4.2 作业运行与快照

一次作业对应一条 `QualityRun`，按 `runId` 查明细。每条结果由 `runId + ruleId + ruleVersion`
唯一标识，保存已发布规则的快照和最终统计，后续编辑或删除规则不会改写历史。运行另存表 ID、
schema 版本、输入版本或批次标识、范围、引擎版本、`evaluatedAt`、触发者和触发类型。
固定输入由快照、可重放批次或受控物化提供。只读巡检如果无法锁定输入，应记录一致性和覆盖限制。

分别记录以下状态：

- 执行状态为 `QUEUED`、`RUNNING`、`SUCCEEDED`、`ERROR`，发起和结束时间单独记录。
- 质量结论为 `PASS`、`FAIL`、`NO_DATA` 或 `INDETERMINATE`，数据不达标和执行故障可单独查询。
- 目标提交状态为 `BLOCKED`、`NOT_APPLICABLE`、`NOT_STARTED`、`COMMITTED` 或 `UNKNOWN`。确认提交须带目标提交标识。
  `UNKNOWN` 只能经查询目标提交记录后继续处理。上报暂未确认由执行器的持久记录跟踪，服务端不会把沉默当作写入失败。

### 4.3 统计、采样和保留

逐规则结果保存 `inputRows`、`evaluatedRows`、`passedRows`、`failedRows`、`unknownRows`、
`notApplicableRows`、实际阻断或丢弃计数及通过率。作业汇总按行去重并分别呈现违规、保留与丢弃数量。
指标同时记录扫描范围、全量或采样、采样率和统计方法，趋势只比较相同口径。
一期不保存原始坏行、主键或文件偏移。后续采样、隔离数据、运行及指标分别定义保留期和访问权限。
表实体和迁移由仓库现行 Flyway 和 DDL 生成流程管理，运行快照随运行记录清理。

---

## 5. 规则语义

### 5.1 判定与统计

一期支持 `COMPLETENESS` 的 `IS NOT NULL` 和 `VALIDITY` 的确定性布尔谓词。
发布时逐层核对谓词操作数类型，允许数字类型间比较，拒绝 BIGINT 与 VARCHAR 直接比较。Spark 同时识别服务端的 gte 和已有的 ge。详见[数据质量与写入恢复验收](frs/p1-quality-acceptance.md)。
复用行列策略的 AST 校验基础，DQ 只开放布尔谓词所需的子集，拒绝任意 SQL、UDF、子查询、
聚合及非确定性函数。规则先判适用性，再将布尔真、假、NULL 分别记为 `PASS`、`FAIL`、`UNKNOWN`。
一期未配置适用条件时所有输入行均适用；`UNKNOWN` 单列计数，并与 `FAIL` 一起计为违规。
`NOT_APPLICABLE` 不进入分母。通过率为 `passedRows / evaluatedRows`，
其中 `evaluatedRows = passedRows + failedRows + unknownRows`。分母为零时通过率为 null，
以 `NO_DATA` 展示。发布规则时校验类型以及阈值必须有限且位于 [0, 1]。

### 5.2 动作和冲突

`severity` 决定告警级别，`action` 决定行和批次处置。一期 `FLAG` 仅上报，保留输入 schema；
`DROP` 只丢弃命中该规则的失败或未知行。一行只命中 `FLAG` 时保留，同一行命中多条 DROP 时只丢一次。
先汇总全部规则并计算质量结论，再规划一次写入。只读巡检只报告判定，所有写动作均标记未执行。

动作 `FAIL` 可配置最小通过率 `minPassRate`（0 到 1，最多九位小数），缺省为 1.0，仅在评估行数大于零且通过率小于
阈值时阻断整批。写入时先判整批阻断；未阻断时逐行按
`QUARANTINE > DROP > FLAG` 路由，并保留全部命中规则 ID。

### 5.3 批内唯一性与时效性

通过 `POST /api/management/v1/catalogs/{catalog}/quality/rules` 分别发布以下规则。两种规则都要求单个顶层列，不接受自定义表达式。

```json
{"tableId":"<表ID>","name":"唯一订单号","dimension":"UNIQUENESS","column":"order_id","action":"QUARANTINE","severity":"ERROR"}
```

```json
{"tableId":"<表ID>","name":"一小时内入库","dimension":"TIMELINESS","column":"event_time","maxAgeSeconds":3600,"action":"FAIL","minPassRate":0.99,"severity":"ERROR"}
```

- 唯一性按本次输入分组，同一非空键出现多次时整组失败，空键记 UNKNOWN。只读全快照巡检覆盖所读快照。写入不与历史数据比对，不提供并发唯一约束。
- 时效性只接受时间戳，窗口为 `[evaluatedAt - maxAgeSeconds, evaluatedAt]`。评估时刻在申请时固定，使用 UTC，无时区时间戳按 UTC 解释。允许 1 至 315360000 秒。过旧、未来值失败，空值记 UNKNOWN。
- 低于阈值返回 `execution=SUCCEEDED`、`commit=BLOCKED`，两个写入器都不调用。通过率等于阈值允许写入。阈值只控制是否阻断，违规仍使质量结论为 FAIL。空批次为 NO_DATA。只读巡检始终为 NOT_APPLICABLE。

---

## 6. Spark 实现

### 6.1 执行顺序

1. 使用调度调用 ID 为手动巡检去重，写任务使用稳定的作业和批次标识申请运行。目录原子保存运行与规则版本。
2. 绑定同一份输入和 schema，在同一投影产生各规则命中，合并汇总和去重行数。后续处置使用逐规则标记。
3. 写前锁定要写的输入。需要计数与写入两次消费时，按预算物化并复用同一结果，结束后释放资源。
4. 记录主表和可选隔离表各自的提交标识，按 `runId` 幂等回写执行和逐规则统计。
   相同结果重报返回原响应，内容冲突返回 409。超时重试先根据持久作业记录和目标提交标识对账。
   已提交则补报，已确认未提交才重试写入，未知则挂起人工或自动对账。

### 手动巡检派发

控制台提交 Paimon 或 Iceberg 的 `snapshot:<id>`，Lance 提交 `version:<id>`。编号为正的 64 位有符号整数，全程使用字符串传输。Spark 在读取前后校验稳定表 ID，Iceberg 和 Lance 使用 VERSION AS OF。指定版本不存在或已过期时记录 ERROR，不回退到最新数据。服务端提交运行快照后，向
`lakehouse.rest.quality.dispatch-url` 发起派发，并使用
`lakehouse.rest.quality.dispatch-token` 认证。未配置执行器或未收到接收确认时显示 503。
请求重试保留原运行 ID 和回写令牌。

执行器通过 `spark-submit --class io.github.melin.lakehouse.rest.spark.QualityProfileWorker`
启动，使用与受管 Spark 作业相同的对应格式 catalog 配置与依赖。进程读取
`LAKEHOUSE_QUALITY_MANAGEMENT_URL`（以 `/api/management/v1` 结尾）、
`LAKEHOUSE_QUALITY_API_TOKEN`（仅授予所巡检表的读取权限）、
`LAKEHOUSE_QUALITY_DISPATCH_TOKEN`（与服务端配置一致）及
`LAKEHOUSE_QUALITY_PORT`（缺省 18082）。执行器只监听本机回环地址。跨主机时由部署方提供
受信任的 HTTPS 代理。执行器按运行 ID 合并正在处理的重复请求，已完成运行从目录服务确认后直接跳过。
若执行器退出前未完成回写，重试会重新读取固定快照，因为巡检没有目标表提交。

### 定时巡检

升级服务端时应用 MySQL 或 PostgreSQL 的 V11 迁移，先更新 Spark 执行器。调度默认关闭，配置 `scheduler-enabled: true` 后重启服务端。可在表详情的「数据质量」中创建、修改、暂停、恢复或删除计划。下列 YAML 中的 schedules 列表可选，同表的部署配置优先且在控制台只读。派发地址和执行器配置与手动巡检相同。

```yaml
lakehouse:
  rest:
    quality:
      scheduler-enabled: true
      schedules:
        - catalog: paimon_catalog
          table-id: "<稳定表ID>"
          principal: "<有服务管理员及目标表读取权限的主体>"
          interval-minutes: 60
```

每 30 秒检查一次，按数据库时间从 Unix 纪元划分固定窗口（1 至 525600 分钟）。每个窗口首次触发时固定最新 Paimon 或 Iceberg 快照、Lance 版本，无可用版本时跳过。使用 `quality.profile` 租约，按表 ID、间隔和窗口生成稳定运行 ID。派发未确认时，在当前窗口下一次检查中使用相同的运行编号、原快照及回写授权重试。各副本需共用稳定的派发密钥。执行器确认后本副本不再重发。切换副本可能重复派发只读任务，目录只保存一次结果。不补跑停机期间错过的窗口。暂停或删除不撤销已派发的任务。更改间隔将进入新的去重窗口。

### 6.2 覆盖与成本

写前校验使用全量批次。只读巡检可按快照、分区与列裁剪，画像采样必须报告覆盖范围和样本量。
先执行轻量规则，再独立测量全局唯一性带来的 shuffle。记录扫描行数、扫描和 shuffle 字节、执行、
写入及上报耗时。统一 DataFrame 层负责判定，连接器的快照固定、提交识别和可重试写入须分别验证。

规则取不到、AST 不支持或 schema 漂移时，受管写入中止并记录执行错误；只读巡检记录错误及扫描范围。
Spark 3.5 和 4.1 用同一组判定、目标数据和回写断言验证一期。

---

## 7. 强制点：这条规则到底拦得住谁

**先把话说死：本方案的 `QualityBatch` 落在「引擎内、本写路径」这一层，它不是不可绕过的约束。**
设计里凡是出现「统一」「强制」「保证」，都得能回答「在哪个强制点、覆盖哪些写入方」；答不上来，
承诺就会被读成「谁写都拦得住」——那是另一层能力，本方案没有。

这一节对照 Databricks 的四套机制，定位我们自己在哪一级，并说明三格式为什么**做不到**同等强度的约束。

### 7.1 Databricks 的四套机制，落在四个不同位置

| 机制 | 声明在哪 | 执行点 | 违反时 | 覆盖面 |
| --- | --- | --- | --- | --- |
| Expectations（`@dp.expect*` / `CONSTRAINT ... EXPECT`） | **只能挂在数据集定义上**（streaming table / materialized view / view 的建表语句），不是任意 SQL | 管道运行时，包在写入之前 | `warn`：写进目标表并计数；`drop`：写前丢弃；`fail`：整次更新失败并回滚 | 只覆盖**经过这条管道**的数据 |
| 表约束（`NOT NULL` / `CHECK`） | `CREATE TABLE` / `ALTER TABLE ADD CONSTRAINT` | **提交时**，存储层 | 整个事务失败（`DELTA_VIOLATE_CONSTRAINT_WITH_VALUES`） | **所有写入方**：管道、notebook、`MERGE`、外部客户端 |
| 行过滤 / 列脱敏（`SET ROW FILTER` / `SET MASK`） | 表属性 | **扫描时注入执行计划** | 不报错，静默改写结果 | **所有读取方** |
| Lakehouse Monitoring | 监控配置 | 定时任务算 metric 表 | 只出报表 | 不拦截 |

> 只有第三处在动**查询**的执行计划，而那是它正常工作的方式（对用户不可见）。
> 第一处的 `fail` 也会动计划，但目的完全不同——见 7.2。
> 另外，`warn` / `drop` / `fail` 三档里**没有 quarantine**，官方口径是「自己实现」，见 7.6。

### 7.2 Expectations 具体怎么「执行」

规则是**建表定义的一部分**，编译进管道的流图。运行时对每条 expectation 统计 `passed_records` /
`failed_records`，写进 event log 的 `flow_progress.data_quality.expectations`；`drop` 另有
`flow_progress.data_quality.dropped_records`。

所以「执行」的本质是：**在写入路径外面套一层过滤 + 计数**，不是往用户的查询里插节点。

`warn` / `drop` 都不动计划，**只有 `fail` 会动**。官方原文：

> Expectations configured to fail pipelines modify the Spark query plan of your transformations
> to track information required to detect and report violations.

目的很具体：让报错能带出**违规行本身**，便于定位是哪条输入导致的：

```text
[EXPECTATION_VIOLATION.VERBOSITY_ALL] Flow 'sensor-pipeline' failed to meet the expectation.
Violated expectations: 'temperature_in_valid_range'.
Input data: '{"id":"TEMP_001","temperature":-500,...}'
Output record: '{"sensor_id":"TEMP_001","temperature":-500,...}'
```

**是诊断，不是执行**——规则本身仍在写路径上判定。两个容易踩的点：

- `fail` **反而不产度量**：更新失败就没有计数，监控只能靠「更新失败」这条信号。
- `fail` 只停**自己那条 flow**；triggered 模式下并行 flow 照跑，continuous 模式才会停依赖链。

### 7.3 表约束才是真正「不可绕过」的那层

- **提交时**校验：不管写入来自管道、notebook 的 `INSERT` 还是 `MERGE`，一律拒绝。
- **读时不校验**：所以历史脏数据不会让查询失败（反过来讲，别指望靠加约束清理存量）。
- 加约束时会先验一遍存量行；代价是 writer protocol 升到 3，影响外部 Delta 客户端的兼容性。
- `PRIMARY KEY` / `FOREIGN KEY` / `UNIQUE` 是 **informational，不强制**（`UNIQUE` 仍是 preview）——
  设了主键不防重，这是最常见的误解。

### 7.4 本方案的位置：比行过滤还低一档

[`row-filter-column-mask-design.md`](row-filter-column-mask-design.md) §2.3 已给过一套强制等级
（L0–L3），DQ 直接沿用，不另造一套：

| 等级 | 含义 | 代表实现 | 本方案 |
| --- | --- | --- | --- |
| 应用层自觉 | 调不调校验，看作业作者自己 | 任何 SDK / 门面 | **当前的 `QualityBatch.write()`** |
| **L0** | 引擎内注入，但凭据在客户端 | 本仓的行过滤（自定义逻辑节点） | 可升级，见下 |
| L1 | 网关代理，用户只有 SQL 连接 | Kyuubi + Ranger | 超出 DQ 范围 |
| L2 | 凭据唯一来源 + 存储层拒绝旁路 | EMR + Lake Formation | 超出 DQ 范围 |
| L3 | 隔离执行，用户代码与引擎不共享进程 | Databricks Lakeguard | 超出 DQ 范围 |

> 行过滤那边的结论是「本仓在 L0，升级路径是加网关（L1）或收掉凭据来源（L2）」。DQ 在同一张表里
> 的位置**更低**：行过滤由引擎插件强制执行，作业作者改不了；DQ 只是一个「建议你调用的门面」——
> 写 `df.write(...)` 而不是 `QualityBatch.write(...)`，规则就**静默失效**。

升级到 L0 的路径是现成的：行过滤已经用自定义逻辑节点改写了**读**路径，DQ 可以在**写**路径做
同构的事（拦截 `lakehouse.*` 的写入并前置校验节点）。这是 Spark 侧的新增能力，属于 P3 之后的
独立工作，不在本期范围；本期只能承诺「**经过门面的写入被校验**」。

两件明确做不到的事，别在设计里暗示能做：

1. **服务端 commit 前校验**——catalog 不读数据文件、不参与写入路径（§3 的三条不变量），
   它无法在提交前看到待写入的行。
2. **凭据直连写入**——`credential.providers` 默认开三家、relay 档还会转发长期 AK，拿到凭据的
   调用方可以直接落文件。这与行过滤「凭据下发后直连文件无法拦截」是**同一条硬边界**，
   不是 DQ 的实现缺陷。

### 7.5 三格式的约束能力不对等

想从「软规则」升到「格式级硬约束」，只能靠各格式原生的 schema 能力，而三家**不对等**：

| 格式 | 非空 | 值域（`CHECK` 类） | 唯一性 |
| --- | --- | --- | --- |
| Paimon | 字段 `NOT NULL`（required） | 无通用 `CHECK`，只能靠计算列或写入侧 | 主键表按主键**合并去重**，不是「拒绝重复」 |
| Iceberg | 字段 `required` | spec 不提供 `CHECK` | 无 |
| Lance | `nullable = false` | 无 | 无 |

> 表里是「当前版本的实际能力」，落地前必须按各格式版本实测——这一行比任何文档都容易过期。
> 另外，格式级约束是**格式协议内的拒绝**，不是 L2 的存储层拒绝：正常写入都必须经 writer，
> 所以覆盖面接近全部写入方；但直接落文件会破坏表本身，那属于「破坏性绕过」，是另一类问题。

**结论：「统一 DQ」和「硬约束」是两件事。**

- 前者可以跨格式承诺：规则是 catalog 元数据、执行在 DataFrame 层。
- 后者不能：跨格式只有「非空」勉强对齐，值域与唯一性都得逐格式实现，且语义各不相同
  （「合并去重」不等于「拒绝重复」）。
- 控制台必须**按格式灰掉不可用的选项**。否则用户以为勾了「唯一性硬约束」就真拦得住，
  最后表现为「脏数据进表了、但规则是绿的」——比不配更糟。

**本方案的取舍**：`UNIQUENESS` / `VALIDITY` 一律按软规则执行（enforcer 判定 + 处置动作），
不承诺格式级硬约束；只有 `COMPLETENESS` 在支持 `NOT NULL` 的表上可以「顺带」落成格式约束，
但要在控制台显式标出「已下推」，别让两种强度混在一个绿灯里。

### 7.6 隔离和流式写入

隔离采用两个独立提交。为每个目标记录同一批次标识、提交状态及提交引用，可按照既定顺序写隔离表和
主表。写入顺序只减少特定失败窗口。失败后查询两端状态，只重试缺失的提交；无法确认的一端进入对账。
使用 `QualityBatch.evaluateWithQuarantine(input, run)(isolate, append)` 显式绑定两个写入器。隔离表由部署方预建并配置独立 ACL 与保留期。隔离行包含原始列、`_dq_run_id STRING` 和全部命中规则 `_dq_rule_ids ARRAY<STRING>`，与保留列重名时拒绝执行。目录只保存计数和提交引用。`batch.quarantinedRows` 表示分配到隔离表的行数，是否落表看 `quarantine.commit`。

隔离写入异常时回写隔离 UNKNOWN、主表 NOT_STARTED。调用方先按运行标识核对真实提交记录，确认后用原令牌回写隔离 COMMITTED 和 commitRef，或确认未写入后回写 NOT_STARTED。用目录返回的详情和同一固定输入重新调用双写入口，已确认提交的一端会跳过。两端提交不提供跨表原子性，调用方负责并发互斥、固定输入以及持久化回执，不能只凭相同计数判断输入相同。

若某格式具有跨表事务，需要单独验收后才能声明跨表原子性。

Spark `foreachBatch` 默认至少一次。流式按稳定查询身份、checkpoint 世代及 batchId 派生运行与
目标写入幂等键，在目标确认幂等能力前不提供流式写门禁。覆盖半成功、重复微批、checkpoint 重建和
提交成功后上报中断。

---

## 8. API 契约

统一使用 `/api/management/v1/catalogs/{catalog}/quality`。现有 Bearer 拦截器覆盖该基址；
表级和操作级授权由控制器或服务显式判定。请求中的规则 ID、运行 ID 和表 ID 均须与路径
catalog 一致。管理接口、执行申请和结果回调分别验证相应授权。

- `GET /rules?tableId=...` 与 `GET /rules/{id}` 检查 DESCRIBE。列表按表查询。
- `POST /rules` 创建规则。`PUT /rules/{id}` 和 `DELETE /rules/{id}` 校验 baseVersion，删除以新增停用版本归档。写操作检查服务管理员身份和 ALTER。
- `POST /runs` 检查服务管理员身份和 SELECT，要求固定 inputRef 及 32–256 字符的 `X-Quality-Run-Token`。返回 202 和运行快照。指定 `profile=true` 时要求与格式匹配的固定版本与已配置的派发服务。事务提交后派发，重放尚无结果的请求可能再次派发。
- `GET /runs` 和 `GET /runs/{id}` 查询运行历史与逐规则详情。
- `PUT /runs/{id}/result` 验证单次运行令牌。成功结果必须覆盖快照中的全部规则版本，禁止重复、未知版本和输入行数不一致。相同结果可重放。已保存的 UNKNOWN 提交状态仅允许在执行状态、规则结果和批次统计不变时确认成 COMMITTED 或 NOT_STARTED。

违规样本和指标查询仍属规划。

## 9. 控制台

调度接口为 `/schedules/{tableId}`。GET 返回全局开关、派发配置状态和计划。仅服务管理员可管理计划，要求目标表 SELECT，每次触发重检权限。PUT 提交 enabled、intervalMinutes，更新时携带 etag，DELETE 使用查询参数 etag。并发修改返回 409，控制台刷新最新配置并提示重新核对。每张表最多一份控制台计划，执行人为最近一次保存的管理员。

当前表详情页的 `TableQualityPanel.vue` 支持申请巡检、查看运行历史和逐规则详情。以下为目标交互。

### 9.1 页面清单

下表涵盖全部阶段。P1 启用规则管理和运行摘要及逐规则结果，采样与趋势按后续阶段交付。

| 页面 | 路由（建议） | 内容 |
| --- | --- | --- |
| 数据质量总览 | `/quality` | 规则数、启用数、近 7 天通过率趋势、失败 run 列表 |
| 规则列表 | `/quality/rules` | 按目标/维度/严重级/动作过滤；启停开关；立即运行 |
| 新建/编辑规则 | 抽屉 | 目标级联（catalog.db.table.col）+ 六维 + 表达式 + 四动作 + 阈值 + 触发 |
| 运行历史 | `/quality/runs` | run 列表、通过率、违规行、状态 |
| 违规明细 | run 详情 | 采样行定位 + 命中表达式 |
| 表详情联动 | 表详情页新增「数据质量」页签 | 该表的规则与其最近通过率 |
| 趋势监控 | `/quality/monitor` | 指标曲线（null_ratio / freshness / pass_rate） |

### 9.2 原型

[`data-quality-mockup.html`](data-quality-mockup.html) 五画面（`#rules` / `#edit` / `#runs` /
`#monitor` / `#table`），与真实控制台的 Element Plus 风格一致，含：
- 规则列表（格式/维度/严重级/动作/通过率条/启停）
- 新建抽屉（目标级联 + 六维 + 表达式 + 四动作 + 阈值 + 触发方式）
- 运行历史 + 违规采样明细
- 通过率趋势（示意折线）
- 表详情页「数据质量」页签联动

> 状态口径：静态原型用于表达目标页面，实际功能以表详情组件为准。

---

## 10. 与现有模块的关系

| 模块 | 关系 |
| --- | --- |
| 行过滤 / 列脱敏（`DataPolicyEntity`） | **互补不重叠**：policy 是「访问控制层」（谁能看哪行/哪列），DQ 是「数据本身质量层」。两者都挂 catalog 元数据、复用同一套 Principal 与审计 |
| 血缘（`Lineage*`） | 正向协同：DQ 失败可沿血缘定位下游影响面；metric 变化可与血缘 run 关联（AIOps 的输入） |
| 审计（`AuditedEntity`） | 规则与 run 都带审计列；写规则/运行记审计事件 |
| 事件框架（`event-framework.md`） | 发 `quality.run.completed` 等事件，供告警与 AIOps |
| 凭据下发 | 无直接关系；执行器用受管身份和运行授权访问数据，巡检遵循查询主体的表策略。**但凭据一旦到调用方手上，直连文件写入就不受 DQ 约束**——强制点只在「经过 enforcer 的写路径」上（§7.4），这与行过滤那条硬边界同源 |
| 表元数据（`lakehouse_table`） | 规则绑定稳定表 ID，逻辑名称用于展示；删表后归档规则，已申请但未启动的运行记 `TABLE_NOT_FOUND` |

**明确不做的边界**（与所引文章一致）：
- 任务依赖 → 调度器；
- Agent 工具权限、SQL 执行限制、模型 I/O 审计、高风险审批、回滚 → AI 应用层 / 数据服务层；
- 敏感数据自动识别/分类 → 独立能力（见 §12），DQ 只提供「识别后可挂脱敏规则」的挂钩点。

---

## 11. 落地分期与验收

### 11.1 后续计划

- **P2 扩展**。批内唯一性、时效与 FAIL 已接入 Spark。已接入[固定版本采样、限时证据和两种参照规则](frs/p2-governance.md)。
- **P3 恢复与调度**。已接入隔离双提交、回执对账和三格式定时巡检及调度管理。受管微批在可核验提交凭证时自动对账，缺失凭证转人工。告警投递见[第一批记录](frs/p2-preview-monitoring.md)。

### 11.2 P1 验收

1. 同一批对完整性和有效性分别记录真、假、NULL 与空批次；空批次返回 `NO_DATA` 和 null 通过率。
2. 一行仅命中 FLAG 时保留，命中 DROP 时只丢一次。多规则命中的总违规数按行去重，目标 schema 稳定。
3. 作业固定输入和规则版本。运行中发布规则或重命名表，不改变历史结果；缺列在提交前拒绝，删后同名重建不继承规则。
4. 模拟已提交、回写超时及重复回调。相同结果重报只补记录，冲突内容返回 409，目标只提交一次。未知提交不得盲重试。
5. 验证并发改规则 409、跨目录访问拒绝、普通指标读取不返回样本、执行凭据不能跨 run 上报。
6. Spark 3.5 和 4.1 使用真实 Paimon 表跑同一组用例，核对入库数据、逐规则统计和最终提交状态。
7. 手动巡检只读，报告范围与覆盖限制。无数据、未达标、超时和权限错误在控制台可区分。

### 11.3 Iceberg 与 Lance 双目标写入验收

使用 JDK 17 和已缓存的依赖，在仓库根目录执行以下命令。先完成服务端打包，再启动测试，避免运行期间覆盖同一 JAR。

```bash
mvn -o -pl :lakehouse-rest-server -am package -DskipTests -Dfrontend.skip=true
QUALITY=1 ./scripts/e2e-lance-spark.sh
```

脚本启动本机 H2 目录服务。Spark 3.5.9、4.1.2 分别通过 Iceberg 1.11.0 和 Lance 0.8.0 的 REST 连接器创建独立源表、主表和隔离表，数据文件保存在本地临时仓库。规则由管理 API 发布，批次由 `QualityBatch.evaluateWithQuarantine` 运行。

| 验收项 | 预期结果 |
|---|---|
| 批内唯一性、60 秒时效性和唯一性 FAIL | 每条规则各 3 行通过、2 行失败、1 行未知，去重违规 4 行。时间窗口包含两个端点，超前或过期 1 毫秒均违规。 |
| 通过率等于 50% 阈值 | 6 行输入中，主表仅保留 ID 2 和 4，隔离 3 行，丢弃 1 行。隔离行带运行 ID 和全部命中规则 ID。 |
| 隔离提交后丢失响应 | 主表保持未提交，查验隔离数据并确认提交引用后仅写主表。 |
| 主表提交后丢失响应 | 查验主表后补报真实提交引用，重复上报得到同一结果。 |
| 仅含重复键的第二批 | 通过率为零，整批 BLOCKED，两个写入器均未调用，两表提交引用与首批运行详情保持不变。 |

Iceberg 使用 `current-snapshot-id`，Lance 使用详细描述中的 `version`。验收只在独占测试表上读取最新版本并核对数据，未测试并发写入。生产对账应通过运行标识或作业持久回执定位提交。脚本追加第三行后分别检查旧版本两行、新版本三行、失效版本 ERROR，随后启用控制台计划，验证定时任务读取新版本且不产生额外写入。

## 12. 风险与未决

- 全量批次和全局规则在大表上的扫描、shuffle 与物化预算需单独压测。
- 若连接器无法根据提交标识确认写入结果，先保留只读巡检和 FLAG 观测能力，写入故障进入对账。
- 裸存储访问和未接入执行器的写入没有质量结果。覆盖率应以可观测的受管作业和目标提交为口径。
- 静态原型包含后续阶段界面。实现时按 §11 收敛一期动作、规则维度和样本可见性。

---

## 参考

- 六维模型 / Constraints / Expectations / Monitoring：Databricks Data Quality Management（见文首链接）
- 表达式白名单与 AST： [`row-filter-column-mask-design.md`](row-filter-column-mask-design.md) §13
- 事件框架： [`event-framework.md`](event-framework.md)
- 数据模型与审计列： [`data-model.md`](data-model.md)
- 表优化与 expire： [`table-optimization.md`](table-optimization.md)
