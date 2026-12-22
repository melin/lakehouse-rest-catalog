# 混合宽表内存与 MySQL 搜索调优

[FRS-0173](acceptance.md#frs-0173) · [逐实例分段数据](asset-search-width.csv) · [原始负载](asset-search-soak.md) · [上轮对照](../releases/v1.0.0-rc.1-stability.md#常开服务器搜索对照)

## 结论

在本轮双实例、2 核 MySQL 的环境下，窄表优先保留每实例 6 个搜索许可，将数据库限制在两个与测试 JVM 不重叠的逻辑 CPU 上。混合宽表且内存受限时先试每实例 2 个许可，同时检查吞吐。未调整产品默认值。CPU 亲和性只限定可调度范围，不保证独占。不要将测试机的 CPU 编号直接用于其他主机。

## 资源与方法

同一常开 Linux x86_64 服务器，JDK 17，两个 JVM 共享 CPU 6–9，各自最大堆 1200 MiB、12 个 Hikari 连接、24 个客户端。每轮独立 Docker 数据库，CPU 配额 2 核、内存上限 1750 MiB。固定组另设数据库 CPU 范围 2–3。MySQL 8.0.46，PostgreSQL 16.16。仍按五段检查授权变更、分页、列变更与清单读取。短测每段 30 秒，长测每段 180 秒。

数据仍为 10,100 张表。按主键排序后，将 Paimon 第 513 至 1024 张改为相同的 512 列内联 Schema，每份 21,826 字符。首批 512 张为窄表，扩容后的 2048 条投影中包含全部宽表。全类型搜索仍只命中 amount。此场景刻意包含可复用的相同定义，不能外推到每表定义都不同或全部为超宽表的环境。

堆使用量由探针每次执行前采样，探针完成后等待 250 ms。进程峰值取约每 2 秒读取的 Linux VmHWM 最大值，包含堆外内存。CSV 中同一进程各阶段重复列出全程峰值。所有分位数峰值均取两实例各五段中的最大值，保留首段。探针通过同一连接池执行 SELECT 1，计时包含取连接与 SQL 往返。

## MySQL 长测

| 负载 | 每实例许可 | 固定 CPU | 双实例 QPS | 搜索 P99 峰值 ms | 探针 P95 峰值 ms | 探针最大 ms | 堆采样峰值 MiB | A/B 进程峰值 MiB |
| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | --- |
| 上轮窄表 | 6 | 否 | 47.08 | 1311.3 | 51.3 | 78.6 | 未采集 | 未采集 VmHWM |
| steady2 窄表 | 2 | 否 | 57.86 | 1398.2 | 7.9 | 49.5 | 417.4 | 856 / 682 |
| steadyPinned 窄表 | 6 | 是 | 72.05 | 1056.7 | 10.5 | 62.1 | 409.8 | 902 / 801 |
| wide2 混合 | 2 | 否 | 45.06 | 1852.6 | 11.0 | 82.3 | 699.4 | 1247 / 1090 |

steadyPinned 首段 P99 最高 1056.7 ms，后四段最高 917.8 ms。与上轮相比，尾部样本平均 JDBC 执行由 353.88 降至 213.05 ms，许可等待由 878.14 降至 698.76 ms。两轮包含代码和调度差异。只改变 CPU 范围的短测 narrow6 与 pinned6 中，数据库 cgroup 在测试 JVM 运行期间触发限流的周期从 1427/1895 降至 28/1895，吞吐从 47.94 升至 65.85 次/秒，但首段影响下 P99 峰值从 1447.2 增至 1469.4 ms，探针最大值从 75.2 增至 90.2 ms。单次短测无法保证峰值改善。

## 宽表与资源取舍

同为 6 许可、未固定 CPU 的混合短测，从 01c7972 的 mixed6 到复用相同内联列定义的 mixedOpt，吞吐从 43.16 提升至 53.68 次/秒，P99 峰值从 2998.9 降至 2572.1 ms。但单进程 VmHWM 峰值从 1618 变为 1620 MiB，探针最大值从 104.4 增至 149.8 ms。复用仅限同一次目录遍历的原始列定义，每表重新检查策略，外部清单不复用。

保持复用并降到 2 许可的 mixed2 短测中，单进程峰值降至 1417 MiB，探针最大值降至 27.2 ms，吞吐降至 40.53 次/秒。长测 wide2 的两实例仍有秒级延迟。批次扩容只依据上一页大小，不能保证下一页的内存上限。

PostgreSQL 的 pgwide 混合短测使用 2 个许可，完成 6977 次请求，堆采样峰值 812.9 MiB，进程峰值 1386 / 1115 MiB，分段 P99 峰值 2478.5 ms。此组用于兼容性回归，未做 PostgreSQL 调参对照。

常开服务器 10 轮共 212,480 次计时搜索，全部断言通过，未发现 Full GC、内存溢出或连接超时。另在本机运行 MySQL、PostgreSQL 混合宽表用例，搜索专项 13 项通过，服务端默认回归 1073 项中通过 1066 项，环境条件跳过 7 项，扫描内核 5 项通过。

## 复验

服务器直接运行编译后的 JUnit 测试，保留原仓库脚本的隔离库和断言。具备 Maven 与 Docker 的主机可按下列命令复跑负载，另按主机拓扑设置 JVM 亲和性与堆上限。数据库 CPU 和内存参数只影响本次脚本临时容器。

```bash
export SEARCH_DB_CPUS=2 SEARCH_DB_MEMORY=1750m SEARCH_SOAK_SECONDS=900
SEARCH_DB_CPUSET=2-3 LAKEHOUSE_REST_SEARCH_MAXCONCURRENT=6 bash scripts/test-asset-search-load.sh mysql
LAKEHOUSE_REST_SEARCH_MAXCONCURRENT=2 bash scripts/test-asset-search-load.sh mysql
SEARCH_MIXED_WIDTH=true LAKEHOUSE_REST_SEARCH_MAXCONCURRENT=2 bash scripts/test-asset-search-load.sh mysql
SEARCH_MIXED_WIDTH=true SEARCH_SOAK_SECONDS=150 LAKEHOUSE_REST_SEARCH_MAXCONCURRENT=2 bash scripts/test-asset-search-load.sh postgresql
```
