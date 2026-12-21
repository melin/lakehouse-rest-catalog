# FRS-0119 · Flink 真实表血缘验收

基线为 608cf96 加本次工作区改动。JDK 17，独立 Spring Boot 服务、H2、鉴权与授权开启、本地 FILE 仓库。两版 Flink 分别启动本地 MiniCluster，通过 REST 目录建表和写入。未使用云存储或多节点集群。

## 复验

```bash
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dtest='*Lineage*Tests' -Dsurefire.failIfNoSpecifiedTests=false package
PORT=19441 bash scripts/e2e-flink-sql.sh
python3.11 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
```

离线构建需要预先缓存相应依赖。服务端 30 项，脚本每版各 8 项（包含 6 项原有读写和 2 项血缘）。均无失败、无跳过。脚本逐一核对本轮 Surefire 报告。验收入口为 [FlinkLineageTests](../../lakehouse-rest-flink/shared/src/test/java/io/github/melin/lakehouse/rest/flink/FlinkLineageTests.java) 和 [统一脚本](../../scripts/e2e-flink-sql.sh)。

| Flink | 真实表与连接器 | 批投影、快照和降级 | 取消、恢复和重放 | 拒绝访问与隐藏列 |
| --- | --- | --- | --- | --- |
| 1.20.5 | Paimon 2.1.0 / 1.20 | 通过 | 通过 | 通过 |
| 1.20.5 | Iceberg 1.11.0 / 1.20 | 通过 | 通过 | 通过 |
| 2.3.0 | Paimon 2.1.0 / 2.2 | 通过 | 通过 | 通过 |
| 2.3.0 | Iceberg 1.12.0 / 2.3 | 通过 | 通过 | 通过 |

## 断言和观测

1. 写入 src(a,b) = (1,10)，先按 b AS renamed, a 写入 dest(x,y)，读回 x 为 10。换成 a,b 后再次读取首次运行，列仍为 b → x、a → y。按 FLINK 查询上游，只有 src → dest 一条边，计数为 2。第三次使用 b + 1，计数为 3，快照省略 columns，管理端可见 UNSUPPORTED_PROJECTION。
2. 流式目标独立建表。首次在检查点前取消，数据和成功历史均为空。正常作业开启 1 秒检查点，观察到落表后停止并创建保存点。追加 (2,20)，从保存点恢复，按原保存点键重放上次报告，再次成功停止。目标 x 排序后严格为 [10,20]，上游计数为 2。仅验证同版本恢复与显式保存点边界。
3. 成功发送报告后再次发送原报文，模拟响应丢失后的重试，deduplicated 为 1。保持原运行 ID 和 SQL 摘要但替换列来源，返回 409。受限主体重放返回 403，查询详情返回 404。写入后设置来源列 b 隐藏，首次快照仅剩 a → y。
4. 两版使用相同 SQL 与权限断言。Paimon 在 Flink 2.3.0 上使用 2.2 连接器，结论仅覆盖表中组合。入口、提交键选择与不支持的语句见[使用说明](../flink-rest-catalog.md#flink-lineage)。
