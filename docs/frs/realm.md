# Realm P0-A 单域验收与升级

基线 `3815a11` 加本轮工作区改动，JDK 17，1.1.0-SNAPSHOT。范围为 [FRS-0185、FRS-0191 单域场景](../../openspec/specs/realm/spec.md)。[联合矩阵](../multi-tenancy-design.md) 中 M01 的独立接入及 M20 的双库单域部分已验证。M02 的 DataPeak 登记、M15 的共享路由和 M20 的多域版本门禁仍待验。禁止将两个企业登记到同一实例。

## 迁移和恢复

- 先备份数据库、密钥和配置并试恢复，检查长事务和可用空间。仅在执行 CHECK 的 MySQL 8.0.16+ 或 PostgreSQL 上使用本迁移。本次实测版本见下表。不要重建 V1 或在已有 Flyway 历史上重放全量 SQL。
- 两个方言各有 `db.migration.<vendor>.V22__DefaultRealm`，复用 [DefaultRealmMigration](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/migration/DefaultRealmMigration.java)。保留 V1～V21 和现有全局唯一键。迁移创建单行 lakehouse_realm，42 张在用表增加带常量默认值及 CHECK 的非空 realm_id，旧行和按列写入的旧客户端都归入域 1。6 张退役业务表不改。DDL 可能等待锁或重建表，生产升级先在等规模副本测量并安排窗口。
- 首次升级先停写、排空旧事务，在一个副本完成 Flyway。确认历史版本 22 成功且只有一条 ACTIVE、DEFAULT、修订 1 的域记录。核对目录 ID、角色关联、实际读写和各副本的实例 UUID 后再恢复流量。H2 内存配置仅提供进程内标识。
- MySQL 中断后先停止重试，检查 Flyway 历史和已提交的 DDL。确认已添加的列均为 BIGINT、NOT NULL、DEFAULT 1 且 CHECK 有效，实例 ID 及旧数据正确，其他版本没有校验差异。修复失败原因后，使用相同版本和迁移位置的 Flyway repair 清理失败记录，再 migrate。不要盲目修复历史校验和。PostgreSQL 本次事务回滚后直接重试。结构不一致或数据不可核实时从备份恢复。
- 仅验证在 V22 库上旧式写入和升级后的客户端行为，未验证旧服务程序降级。失败需回退时先停写，隔离新副本，恢复升级前配套备份并核对增量。恢复演练使用原库的隔离副本，复制库会继承实例 UUID，不可当作另一个独立企业的新实例。

## 实测结果

使用 Docker 临时内存卷、回环端口及独立空库。表中为两次独立观测值，单位毫秒。空库包含 V1～V22，升级与修复列仅计 migrate 调用，持锁列来自另一轮 Flyway V22 执行时间，包含人为阻塞。样本只验证功能，不推算生产耗时。

| 数据库 | 空库 | V21 → V22 | 故障修复后重试 | 持锁迁移 |
|---|---:|---:|---:|---:|
| MySQL 8.0.46 首轮 | 5215 | 1489 | 282 | 2884 |
| PostgreSQL 16.16 首轮 | 1306 | 317 | 178 | 987 |
| MySQL 8.0.46 脚本复跑 | 12543 | 3731 | 1984 | 4436 |
| PostgreSQL 16.16 脚本复跑 | 3303 | 1227 | 2270 | 1048 |

1. 写入 legacy 目录（版本 7）及主体角色关联，迁移后核对 ID、版本与角色。检查 43 张表的非空域列，旧写入省略域成功，改为域 2 失败。重复迁移执行数为 0。
2. 临时改名 lakehouse_table 使迁移在中途失败。恢复表名后重试。MySQL 保留已生成的 UUID，PostgreSQL 回滚重做。分别用 mysqldump、pg_dump 备份恢复到独立库，比对实例标识、目录及授权关联相同。两份 sql/schema-*.sql 另在空库执行，均得到 DEFAULT 和修订 1。
3. 用旧事务锁住目录行。通过 MySQL performance_schema.metadata_locks 和 PostgreSQL pg_locks 确认出现实际等待，再持锁至少 500 ms。释放后两库均完成。
4. 最终 JAR 分别以 prod 配置连接双库。服务管理员读取 server-info，创建临时主体，使用 client_credentials 取票。重启后实例信息一致，原票可经 /v1/oauth/tokens 交换并访问受保护的控制台元数据。未向客户端增加域参数。
5. Spark 3.5 对接升级后的 MySQL，Spark 4.1 对接 PostgreSQL 恢复库，分别 36 项通过。Flink 1.20.5、2.3.0 对接升级后的 PostgreSQL，各 8 项通过。覆盖 Paimon 和 Iceberg 实表读写、授权拒绝，以及 Flink 保存点恢复。沿用现有 SQL 脚本的用例集，按版本选择 Maven 模块，测试启动时覆盖数据源、驱动、Flyway 和 validate 设置。引擎回归使用首次构建的 V22 JAR，之后补充只读实体映射和 DDL 快照，最终 JAR 另跑双库重启与换票。Lance 通过服务端回归及非法域入口验证，本轮未执行 Lance 引擎实表联验。
6. 服务端全量 1062 项，1055 通过、7 项环境条件跳过，无失败。含 DefaultRealmTests、TokenExchangeTests、FlywayBaselineTests 和三格式协议回归。上游扫描内核另有 5 项通过。独立复跑的 Realm 双库用例共 4 项，全部通过且无跳过。管理契约 7 条路径、7 个变异样本、控制台 266 项、Iceberg 16 项及 Lance 13 项静态检查通过。Helm 仅 lint 和渲染，未部署 K8s。

## 复验入口

准备 JDK 17、已缓存依赖、控制台静态资源、本地 Docker 与 Helm。脚本只创建并清理自己的临时数据库。全量命令如未构建前端，去掉 frontend.skip。

```sh
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true package
bash scripts/test-coordination.sh realm
helm lint deploy/helm/lakehouse-catalog --strict --set-string image=test:v22,existingSecret=lc-prod,warehouseClaim=lc-data
```

[RealmMigrationLiveTests](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/RealmMigrationLiveTests.java) 覆盖真实双库安装、升级、重试与锁等待。备份恢复、客户端和 Helm 检查独立执行。
