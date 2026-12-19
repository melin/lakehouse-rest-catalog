# P1 第四批数据质量与写入恢复验收

基于 [cc345d8](https://github.com/melin/lakehouse-rest-catalog/commit/cc345d83560e4d3ca20444bc3c3c811773b81d53) 加本批修改。9 条需求、13 个开放场景通过。可从[验收台账](acceptance.md#frs-0016)和[数据质量规范](../../openspec/specs/data-quality/spec.md)交叉核对。

JDK 17，Spark 3.5.9 和 4.1.2，Paimon 2.1.0、Iceberg 1.11.0、Lance Spark bundle 0.8.0。实表使用本地文件、临时 H2 和独立 REST 服务。以下为 MultiFormatQualityLiveTests 输出的写入运行 ID 和提交引用。临时库销毁后不能再通过管理接口查询这些 ID。

| Spark | 格式 | 运行 ID | 主表 | 隔离表 | 主表追加后 |
| --- | --- | --- | --- | --- | --- |
| 3.5.9 | paimon | 43f4ac41-6bc1-4efb-9534-6a90c9f14d10 | snapshot:1 | snapshot:1 | snapshot:2 |
| 3.5.9 | lance | 91dac977-ad89-486c-9b5b-eadfdac80b16 | version:2 | version:2 | version:3 |
| 3.5.9 | iceberg | c1e7712e-91c2-4bc1-8953-3622074d76f4 | snapshot:6816849833372844058 | snapshot:1729364581532161177 | snapshot:5711509267068795442 |
| 4.1.2 | paimon | 5a87b0aa-fff2-496d-8317-b72894702a13 | snapshot:1 | snapshot:1 | snapshot:2 |
| 4.1.2 | lance | 6646ba44-7f13-4727-af6b-7721a40a81dc | version:2 | version:2 | version:3 |
| 4.1.2 | iceberg | ae6cb16b-420e-4c8d-9013-056f8759c9b3 | snapshot:1121350305956827252 | snapshot:6768567025254191074 | snapshot:2504482106308637132 |

每组使用独立表，Paimon 取最大 snapshot ID 的变化量，Iceberg 比较 snapshots 数量，Lance 比较 version 变化量。相对建表基线，恢复后主表、隔离表各增加一次提交，显式追加后分别累计增加两次、一次。该判据用于本次单写者测试。

## FRS-0016

QualityEnhancedTests 在两个 Spark 版本上都用两行验证 FLAG 与 DROP 重叠，各规则通过 1 行、失败 1 行，批次违规、丢弃各 1 行，保留 id=2。六组实表另用零行输入巡检，规则计数全零，返回 NO_DATA。QualityRuleContractTests 验证零行通过率为空。

## FRS-0017

DataPolicyApiTests 固定两条规则，分别漏报任意一条的成功结果均收到 400，运行仍为 QUEUED。完整结果换序重报后回读，按规则 ID 排序，统计一致，质量 FAIL，主表 COMMITTED，引用 snapshot:2。

## FRS-0018

启用派发的管理员提交错误格式、0 和 9223372036854775808，均收到 400。六组各追加 id=5，固定原引用巡检读到 2 行，新引用读到 3 行。合法但不存在的 Long.MAX_VALUE 版本返回 ERROR，提交状态 NOT_APPLICABLE。巡检没有改变两表提交数。

## FRS-0021

先向隔离表追加，再抛出 I/O 异常模拟响应丢失。此时隔离 UNKNOWN、主表 NOT_STARTED。核实并补报隔离引用后，只恢复主表写入。主表追加成功后再抛异常，主表 UNKNOWN，隔离引用不变。查表确认后只补主表引用。另用两行重复键触发 FAIL 阻断，两表提交数均不变。

## FRS-0022

QualityScheduleTests 用两个管理员身份通过 MockMvc 并发提交同一 etag，一次 200、一次 409。GET 回读保留成功方的间隔和执行人。部署计划只读，PUT、DELETE 均返回 409。控制台遇冲突重新获取计划并提示核对。六组实表分别暂停再启用计划，确认新版本巡检一次成功，旧 etag 删除收到 409，再按当前版本清理。

## FRS-0122

DataPolicyApiTests 复现发布时未拦截 BIGINT 与 VARCHAR 比较的问题。修复后该比较与非法操作符均返回 400，原有版本保持不变。校验作用于新发布请求，未批量迁移历史规则。Spark 已支持服务端的 gte，同时保留 ge。

## FRS-0124

QualityRuleContractTests 以 7 行验证，跳过 3 行，评估 4 行，通过 2、失败 1、未知 1，通过率为 2/4，结论 FAIL。质量结论与两表是否提交独立，见 [FRS-0021](#frs-0021) 和 [FRS-0125](#frs-0125)。

## FRS-0125

六组均输入 6 行。唯一性隔离两条 id=1 及空键，时效性丢弃未来 1 毫秒的 id=3，id=2 位于时间下界，id=4 仅命中 FLAG，两行保留。唯一性 FAIL 阈值为 0.5，本批达到阈值。FLAG 谓词为 3 ≥ id，通过、失败、未知分别为 4、1、1，其他三条规则各为 3、2、1。去重违规 5 行，隔离 3 行、丢弃 1 行、主表 2 行。

本地代理把主表对账结果转发给真实服务，服务保存后代理向客户端返回 HTTP 504。重报结果与首次保存内容相同，连续重报都未改变提交数和引用。此处为受控网关故障，实际客户端超时另见下节。

## FRS-0126

无执行器时手动巡检返回 503，按 ID 查询返回 404。QualityScheduleTests 模拟目录查表，使用本机 HTTP 接收器让首次响应延迟 11 秒，触发 10 秒客户端超时。目录 snapshot 从 11 变为 12 后，同窗口重试仍发送同一运行 ID 和 snapshot:11。收到 202 后下一次轮询不重复发送，状态仍为 QUEUED、INDETERMINATE。

控制台 qualityPanel.test.mjs 通过 Vue 渲染器运行真实组件 setup，模拟 fetch，覆盖无执行器禁止提交、计划启停与只读、409 刷新、503 后重试复用运行 ID 与授权、等待执行、待判定和两表状态。未进行浏览器端到端测试。

## 复现

服务端定向测试 28 项、两版 Spark 各 3 项批处理测试及各 3 项实表测试，共 40 项通过。控制台 Node 测试 162 项通过，Vite 生产构建通过。以下命令依赖本地 Maven 缓存和已安装的前端依赖，使用空闲端口和隔离仓库。

```bash
mvn -o -pl :lakehouse-rest-server -am test -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest=DataPolicyApiTests,QualityRuleContractTests,QualityScheduleTests
mvn -o -pl :lakehouse-rest-spark-3.5,:lakehouse-rest-spark-4.1 -am test -Dsurefire.failIfNoSpecifiedTests=false -Dtest=QualityEnhancedTests --fail-at-end
mvn -o -pl :lakehouse-rest-server -am package -DskipTests -Dfrontend.skip=true
export SERVER_ADDRESS=127.0.0.1 SPARK_LOCAL_IP=127.0.0.1
export LAKEHOUSE_REST_DEFAULT_WAREHOUSE="$(mktemp -d)"
QUALITY=1 PORT=35841 bash scripts/e2e-lance-spark.sh
(cd lakehouse-rest-console && npm test && node_modules/.bin/vite build --outDir "$(mktemp -d)")
```
