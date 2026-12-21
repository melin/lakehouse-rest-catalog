# 三格式历史数据清理与回报重试

基于 `e390789` 后的第三批工作区，覆盖 [FRS-0034](acceptance.md#frs-0034)、[FRS-0132](acceptance.md#frs-0132) 和 [FRS-0135](acceptance.md#frs-0135)。测试通过本机 H2 REST 服务创建独立 FILE 目录，Spark 使用 local[2]，每个组合启动独立 JVM。

| Spark | Paimon 2.1.0 | Iceberg 1.11.0 | Lance Spark Bundle 0.9.0 |
| --- | --- | --- | --- |
| 3.5.9 | 通过 | 通过 | 通过 |
| 4.1.2 | 通过 | 通过 | 通过 |

后续[可靠性复验](reliability-checks.md)新增标签、分支、跨清理读取、进程退出和部分删除恢复检查。下面保留第三批原始记录。

## 判断依据

- 向 orders 分四次写入 1 至 4，记录四个数据文件的完整路径与合并前的快照或 manifest。合并活跃文件从 4 降至 1。72 小时保留窗口内原版本和旧文件仍在。Paimon 和 Iceberg 分别移除一个七天前的孤儿文件。
- 仅在测试中压缩时间。Paimon 使用一秒相对窗口，至少保留两个快照。Iceberg 和 Lance 通过注入生成语句的参考时刻，将截止点设在合并后、追加前。Lance 保持禁止删除未验证文件和保护带标签版本的选项。未更改系统时钟或生产保留策略。
- 追加 5 和 6，两个 Spark 会话通过屏障同时发起过期清理和追加 7。核对合并前版本退出列表、四条旧文件路径消失、合并文件及追加文件仍在。再执行清理，四个有效数据文件路径不变，两次排序回读均为 1 至 7。对照表始终只有 99，文件清单不变。并发启动不代表穷举所有提交顺序。
- 回环接收器保存首次回报，连续三次返回 503。三份请求内容相同，执行器返回非零，不发送相反结论。再次运行时读取已结算状态，跳过该表，不再回报，文件清单不变。该用例覆盖已接收但未获确认的场景，未覆盖维护提交后首次回报前进程退出。
- 服务端接口独立验证相同结果返回 204，指标与回报时间不变，冲突返回 400，旧代次返回 409，手动重试只复制失败项。真实集群控制台、取消和回调联验仍按 FRS-0134 待验收。

## 复现

使用 JDK 17，设置 JAVA_HOME，确保两版 Spark 连接器已进入 Maven 本地缓存。在仓库根目录执行以下命令。

```sh
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -DskipTests package
bash scripts/e2e-maintenance-cleanup.sh
```

[验收脚本](../../scripts/e2e-maintenance-cleanup.sh)支持 SPARK_VERSIONS 和 FORMATS 过滤。完整运行应在每个组合看到 PIN_OK、READER_OK、PARTIAL_DELETE_OK、RECOVERY_OK，最后共得到六条 LIFECYCLE_OK，模拟 503 的错误日志符合预期。临时目录保留供排查。

[实表用例](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/MaintenanceLiveTests.java) · [执行器测试](../../lakehouse-rest-optimizer/src/test/java/io/github/melin/lakehouse/rest/optimizer/TableOptimizerJobTests.java) · [服务端接口回归](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OptimizationApiTests.java)
