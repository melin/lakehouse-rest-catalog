# P2 第一批验收记录

以 [cedcb92](https://github.com/melin/lakehouse-rest-catalog/commit/cedcb92) 的计划为基线。按 [FRS](../../FRS.md) 登记 5 条需求、10 个场景。原有 7 条外部环境验收不变。本轮未推送镜像、修改集群或向外部 webhook 发送数据。

## 本地复验

在仓库根目录使用 JDK 17 和本地 Maven 缓存。前端先构建，再运行服务端定向测试。

```bash
(cd lakehouse-rest-console && npm run build && npm test)
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn -o -Dfrontend.skip=true -pl :lakehouse-rest-server -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest='*Preview*Tests,PartitionPlannerTests,Quality*Tests,*MetricsTests,StorageCredentialCacheTests,SideEffectOutboxTests,SensitivitySamplingTests,*ArchitectureTests' test
(cd deploy/monitoring && promtool test rules alerts-test.yml)
openspec validate --specs --strict --no-interactive
python3 scripts/verify-frs.py
git diff --check
```

服务端定向回归 105 项通过，含 9 项架构检查，无跳过。控制台生产构建和 163 项测试通过。Prometheus 3.5.0 在本地无网络容器内执行规则测试通过，六个看板查询也通过 promtool 语法检查。未连接线上 Prometheus、Grafana 或告警接收服务，也未做浏览器端人工验收。

## 预览边界

- 控制台输入快照 ID 时保持十进制字符串，避免 JavaScript 对长整型取整。切换快照会重置筛选、投影及游标。未显式锁定时，分页期间出现新提交维持原有 409 行为。跨版本升级请从第一页开始。
- Paimon 使用原生快照扫描，Iceberg 使用快照的 schema ID。当前策略无法安全映射历史 schema 时拒绝。对照真实 Parquet 文件检查列序、空值、补读列、历史翻页和同名替换后的游标拒绝。列投影按读取器和输出断言验收，未测量对象存储实际传输字节。
- INT、BIGINT 比较可下推，Paimon 主键表只下推主键条件。Iceberg 只在 Parquet 有可靠上下界时裁剪。其他条件沿用行级判断。day 变换名称和分区选择由现有读取器及规划器测试覆盖。
- 时间预算按行检查，无法打断底层阻塞 I/O。超时页返回警告与消费位置，采样没有续读能力，仍按 504 失败处理。Lance 不在预览范围内。

## 指标与质量告警

配置、看板与告警规则见[运维说明](../../deploy/monitoring/README.md)。启用和关闭分别用两个 Spring 上下文验收。标签测试以不同对象 ID 发送一万次模拟请求。质量测试使用 H2、本地 HTTP 接收端和真实结果回写服务，显式驱动领取与重投。既有投递器测试覆盖退避、重试耗尽和旧领取失效。测试不代表外部平台的可用性。
