# P1 第二批存量库与多实例一致性验收

[需求台账](../../FRS.md) · [验收记录](acceptance.md) · [开发计划](p1-review-plan.md#2-存量库与多实例一致性)

## 复验

被测版本为 [ee8f9f3](https://github.com/melin/lakehouse-rest-catalog/commit/ee8f9f3a976896e25caff6a4d6231b9e759cf49f) 加第一批与本批工作区改动。

JDK 17、Docker、OpenSSL、Python 3 和已缓存的 Maven 依赖。运行[验收脚本](../../scripts/test-coordination.sh)会启动仅绑定本机随机端口的临时 MySQL 和 PostgreSQL，退出时删除本次容器与匿名卷。脚本检查 Surefire 报告，跳过或零用例不能通过。

~~~bash
bash scripts/test-coordination.sh
mvn -o -pl :lakehouse-rest-server -am test -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=ExecutionClusterApiTests,SideEffectOutboxTests,OptimizationApiTests,FlywayBaselineTests,CatalogEventTests,EventListenerSettingsTests,SensitivityApiTests,SensitivityLifecycleTests,StaticCredentialStateTests,GovernanceArchitectureTests,LayerArchitectureTests,ProtocolIsolationTests,ConsoleEventTests,OptimizationAuthorizationTests
~~~

[CoordinationLiveTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CoordinationLiveTests.java) 三项通过。另有 14 个类、90 项定向回归通过，均无跳过。以下为一次本地测量，小样本耗时仅用于复验。

## FRS-0163

| 数据库 | 空库 V1 至 V14 合计 | V14 脚本 | 升级全过程 | 人为持锁时 V14 脚本 |
| --- | ---: | ---: | ---: | ---: |
| H2 2.5.252 | 474 ms | 1 ms | 53 ms | 未注入 |
| MySQL 8.0.46 | 11850 ms | 33 ms | 353 ms | 573 ms |
| PostgreSQL 16.16 | 2868 ms | 8 ms | 227 ms | 545 ms |

脚本耗时取 Flyway executionTime，全过程从配置升级到 migrate 返回。H2 使用 MySQL 兼容模式，只跑迁移与数据校验。三库的空库和升级库重复迁移均执行零条。V13 已有目录升级后 static_credentials_disabled 默认 false，修改为 true 后再次读取仍生效。

在独立的 frs_lock 库对目录表执行 SELECT FOR UPDATE，分别通过 performance_schema.metadata_locks 和 pg_locks 观察 DDL 请求，保持至少 500 ms，再回滚持锁事务。两库均完成升级。正常路径未单独采样锁等待。部署前应检查目录表长事务，避免 DDL 排队。

## FRS-0160

V13 写入版本 7 的目录及带 SHA-256 摘要的分区。升级后分别写入重复主键、同表重复摘要，均返回 SQLState 23 类错误。同事务的版本更新一起回滚，分区只保留原记录。双库再次启动服务，使用 ORM 读取原分区和目录。

## FRS-0136

每种真实数据库各启动两个独立 JVM，共用升级库。并发启动曾触发内置敏感类型唯一键冲突和 MySQL 死锁。初始化在此类冲突回滚后重新读取并补齐一次，其他错误及再次失败仍会终止启动。

两个副本同一窗口调用 scan 和 dispatch，第一张到期表只产生一批。持有者阻止另一副本处理第二张到期表。强制结束持有者后，存活副本接管并重复扫描和派发，最终两批、两个明细。测试提交器按调用追加作业 ID，与数据库逐个比对，两个批次各收到一次提交。手动触发调度入口，未运行真实 K8s 或 Spark 作业。

## FRS-0137

| 数据库 | 租期 | 首次续期延长 | 过期至接管 | 栅栏值 |
| --- | ---: | ---: | ---: | --- |
| MySQL 8.0.46 | 30000 ms | 10048 ms | 250 ms | 2 → 3 |
| PostgreSQL 16.16 | 30000 ms | 10069 ms | 42 ms | 2 → 3 |

初始化通道只允许插入。持有期间重复插入触发唯一键冲突，栅栏值不变，另一副本仍无法取得租约。按数据库时间观察自动心跳。持有者进程退出后、租约到期前无法抢占。接管后原持有者续约和释放均更新零行，新持有者释放后到期值归零。接管延迟包含轮询时间，不代表生产调度周期。

## FRS-0138

一次在业务已提交、尚未投递时重启服务，另一次在接收方落盘、确认事务未提交时强制结束 JVM。重启后仅将后者的 SENDING 行时间回拨 310 秒，触发五分钟超时回收。重复入队并执行三次投递轮询。每库两条事件共投递三次，外部结果、审计和 CONFIRMED 各两条。

修复前曾出现同一事件两条审计。现在数据库审计和确认在同一事务，领取时核对 attempt 和重试时间，旧 attempt 无法确认、重排或终止新领取。下游使用按 eventId 原子创建的文件模拟持久化去重。外部交付仍是至少一次，接入真实下游时需要同等去重能力。

## FRS-0139

[SideEffectOutboxTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/SideEffectOutboxTests.java) 覆盖异常监听器、匹配和未订阅监听器。同步监听在事务完成前调用，匹配者收到两次，未订阅者零次。回滚后只保留成功事务的一条审计和一条待投递记录。

## FRS-0131

[ExecutionClusterApiTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java) 通过 PUT 验证并发 1、50 和扫描超时 300、86400 秒均可保存。并发 0、51 或超时 299、86401 秒返回 400，复查数据库版本和配置均未变化。
