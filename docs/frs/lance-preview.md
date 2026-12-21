# 原生 Lance 本地数据预览与敏感采样

[FRS-0177](acceptance.md#frs-0177) · [FRS-0178](acceptance.md#frs-0178) · [使用说明](../integration/lance.md)

## 环境与复验

JDK 17，H2，临时 FILE 数据集。独立的 `lakehouse-rest-native-preview` 模块已从 lance-core 12.0.0 升至 15.0.0，协议模块保留轻量元数据路径，未添加 Lance REST operation。敏感扫描沿用进程内采样与现有评分阈值。

从仓库根目录执行。Chrome 验收需要 Node 能加载 playwright-core，并将 CHROME_BIN 指向本机 Chrome。未启用 LANCE_PREVIEW_BROWSER 时只运行服务端测试。

~~~bash
(cd lakehouse-rest-console && npm test && npm run build)
LANCE_PREVIEW_BROWSER=true mvn -pl :lakehouse-rest-server -am -Dfrontend.skip=true \
  -Dsurefire.failIfNoSpecifiedTests=false \
  '-Dtest=*Preview*Tests,*Sensitivity*Tests,MultiFormatGovernanceTests,*ArchitectureTests,Lance*Tests,BusinessMetricTests,AssetSearchTests' package
PORT=35527 bash scripts/e2e-lance-spark.sh
python3 scripts/verify-console.py
python3 scripts/verify-lance-endpoints.py
python3 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
~~~

## 结果

本轮定向服务端测试 201 项全部通过，含 6 项 Lance 预览与采样测试，零跳过。控制台测试 167 项、静态检查 266 项、Lance 端点检查 13 项及 OpenSpec 严格检查 38 个模块全部通过。控制台提示文案调整后重跑前端测试、构建与静态检查。

另将 Maven 生成的可执行 JAR 用 JDK 17 直接以 `java -jar` 启动，绑定回环地址，使用临时 H2、FILE 仓库与测试身份。用 PyLance 15.0.0 创建含 id 和二维向量的 3 行表，再删除 id 为 2 的行。通过原生 register 登记，按名称解析内部 ID，最新版本每页 1 行依次返回 1、3，向量仅显示 `[2 项]`。指定 `snapshotId=1` 并投影 id 返回 1、2、3。无身份访问控制台 lookup 返回 401。此次检查覆盖本机原生库加载，未验证 Linux 容器双架构运行。

## Lance 15.0.0 升级复验

JDK 17 下重新打包，确认可执行 JAR 只含一个 `lance-core-15.0.0.jar`。重跑以上 201 项服务端测试及 Chrome 版本切换，均通过。PyLance 15.0.0 删除向量及历史版本读回结果与升级前一致。

[Spark 实表用例](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LanceCatalogLiveTests.scala)在 3.5、4.1 各通过 9 项，均无跳过。首次升级时保留集群端 Spark bundle 0.8.0（内置 Lance 12.0.0），向真实 FILE 表写入两行，使用 describe 返回的版本号调用服务端预览，按 name、id 顺序读回 a、1 和 b、2。覆盖旧客户端写、新服务端读。未验证集群端替换 JNI 或 Linux 容器运行。

## Lance Spark Bundle 0.9.0 复验

JDK 17、本机 FILE 仓库。Spark 3.5.9（Scala 2.12）与 4.1.2（Scala 2.13）各通过 9/9 项。两个 bundle 均内置 Lance 14.0.3。Spark 写入后，服务端使用 lance-core 15.0.0 按版本预览，列顺序和两行值均一致。实表 VACUUM 返回 7 列，删除至少一个旧版本，failed_deletes 为 0。未覆盖云端凭据刷新。

优化器回归通过 60/60 项。用 cmp 核对分发目录中不带版本号的 Spark 3.5 bundle 与 Maven 0.9.0 原件一致。实表 OPTIMIZE 将 4 个分片合为 1 个，72 小时保留窗口内 VACUUM 删除 0 个旧版本，删除失败数为 0。单元测试 `TableOptimizerJobTests.lanceVacuumDistinguishesEmptyCleanupFilesAndFailures` 用模拟结果行验证空清理、仅删除文件、部分删除失败三种处理，未在真实存储注入故障。

复验命令（已有前端构建产物及本地 Maven 依赖）如下。

```bash
mvn -o -B -ntp -Prelease -pl :lakehouse-rest-server -am -Dfrontend.skip=true -DskipTests package
PORT=35538 bash scripts/e2e-lance-spark.sh
mvn -o -pl :lakehouse-rest-optimizer -am -DskipTests package
PORT=35974 bash scripts/e2e-optimizer-release.sh
```

## 实表断言

| 入口 | 已核对的行为 |
| --- | --- |
| [控制台](../../scripts/test-lance-preview.cjs) | Chrome 打开真实表详情的预览页，版本 2 含 6 行，输入版本 1 后仅显示前 3 行，第 6 行消失。 |
| 版本与分页 | 首批 3 行含 NULL，按 phone、id 顺序读取。后续追加 3 行，显式版本续读剩余 2 行。默认游标遇到新提交返回 409。只投影 id 时补读 phone 执行过滤，缺失版本返回 404。 |
| 访问约束 | MockMvc 读取接口对管理员返回 200，对无权限主体返回 403。服务层按 id 过滤并隐藏该列，手机号脱敏。显式访问隐藏列和按脱敏列过滤均失败。换表 ID 后拒用旧游标，历史结构与当前策略不兼容时返回 409。 |
| 读取边界 | 空集读零行。清单损坏、目录越界和 S3 URI 拒读。分片文件数与字节按整片计入预算，单文件预算只读第一片。过期截止时间触发超时标志，不能打断底层阻塞调用。 |
| 采样 | 指定 phone 采两行保留空值，未采 id，列缺失和清单损坏均拒绝。管理接口提交 201 行样本，其中 200 个非空测试手机号，扫描成功。检查持久化发现包含打码样本，最多 5 条，不含完整手机号。 |

预览只覆盖本地允许路径，复杂列按形状展示。没有验收对象存储、远端 Spark 采样或生产并发。没有变更云端凭据与集群部署的验收状态。
