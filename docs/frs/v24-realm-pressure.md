# V24 多 Realm 升级与并发取票验收

关联 FRS-0186、FRS-0009。基线为 `c59c220`，JDK 17，独立回环容器 MySQL 8.0.46、PostgreSQL 16.16。每次新建数据库，结束后回收。真实数据库与本地模拟 S3、STS 配合使用，未连接公有云，未执行线上升级。

## 升级与隔离

| 模式 | V23 数据和升级方式 | 两库核对结果 |
| --- | --- | --- |
| CONTROL | Flyway 到 V23 后完成模式切换，写入暂停域、修订 9 和网关路由，再执行 V24 | 模式、实例 UUID、域标识、Store UUID、状态、修订和路由均保留。再次迁移执行 0 条。移除升级夹具后继续原有空注册库及分页验收 |
| MEMBER | 每库创建两个独立成员库，安装约束并完成旧账号隔离，两库分别写入 ID 与名称均为 legacy 的目录 | 初始凭据代数均为 0。A 域作废后 A 为 1、B 为 0，配置版本均为 7。A 令牌访问 B 作废接口返回 401。继续验证同名资源、域路由、暂停恢复和旧令牌隔离 |
| SINGLE | 用 `03f4b31` 的 V23 服务写入三格式目录和 orders 表，停旧服务，启动两个 V24 JVM | 三表保留，凭据代数初值为 0。撤权、停用、恢复、跨实例作废、在途签发和配置切换均按预期 |

CONTROL 与 MEMBER 使用真实 Flyway 迁移、旧库 SQL 夹具和同 JVM 独立应用上下文。并发压力使用 SINGLE 双 JVM。未覆盖托管模式跨版本混跑、生产数据量迁移及长时间稳态压测。部署应先停 V23，分别迁移各物理库，再启用新版。

## 连接池故障及修复

每个 JVM 的 Hikari 上限为 4，申请超时为 1800 ms。基线首轮 Paimon 的 32 个并发请求里，MySQL 有 26 个 HTTP 500，PostgreSQL 有 27 个。MySQL 两个实例日志均出现连接池取连接超时。原取票事务持有一条连接，复核已提交版本时又以 REQUIRES_NEW 申请第二条连接，容易互等。

三协议取票入口和 Iceberg 带票加载使用只读 READ_COMMITTED。复核通过标量查询读取当前已提交的配置版本、停用标志和作废代数，绕开 JPA 实体缓存。只有显式只读 READ_COMMITTED 的活动事务复用当前连接。写事务、默认或其他隔离级别继续独立复核。CredentialRevokeApiTests 还验证了写事务内 flush 的未提交代数不会被当作已生效。

## 修复后实测

每种格式先阻塞 B 的 STS 响应，A 修改存储角色。放行后旧请求返回 403，后续成功响应均核对签发时使用的新角色。再执行四轮同步起跑，每轮 8 次作废和 24 次取票，平均分配给两个 JVM。每轮结束后核对代数、配置版本和两端新票，禁止返回该轮开始前的旧票。最后独立发起 32 次稳定期取票。

| 数据库 | 协议 | 作废成功 | 竞争取票 200 / 403 | 稳定期成功 | 混合 P99 / 最大值（ms） |
| --- | --- | ---: | ---: | ---: | ---: |
| MySQL | Paimon | 32 | 24 / 72 | 32 | 654 / 658 |
| MySQL | Iceberg | 32 | 27 / 69 | 32 | 572 / 575 |
| MySQL | Lance | 32 | 43 / 53 | 32 | 475 / 483 |
| PostgreSQL | Paimon | 32 | 40 / 56 | 32 | 1393 / 1418 |
| PostgreSQL | Iceberg | 32 | 24 / 72 | 32 | 627 / 630 |
| PostgreSQL | Lance | 32 | 31 / 65 | 32 | 249 / 257 |

每实例数据库 TCP 连接峰值 4，未出现池超时日志或 HTTP 500。竞争期间 403 单列为拒绝，未计入成功。确定性在途测试另行核对旧请求拒绝。P99 按每组 128 个混合请求的第 127 个顺序统计量计算，包含首次并发开销。两库同时在同一主机运行，PostgreSQL 的 Paimon 仍观察到秒级尾延迟，不能作为生产 SLA。

## 复验

按[双库真实进程恢复](storage-commit-safety.md#双库真实进程恢复)准备 V23_JAR、新版服务端 JAR、离线 Maven 依赖、Docker 镜像和 Python 环境。在仓库根目录运行以下命令。

```bash
set -e
python3 scripts/test-process-recovery.py --realms
for vendor in mysql postgresql; do
  python3 scripts/test-process-recovery.py --vendor "$vendor" --from-v23 "$V23_JAR" --pressure
done
```

`--realms` 执行 RealmDirectoryLiveTests 的两种数据库参数。压力模式在取票验证后退出，物理删除与租约故障测试仍使用原有不带 `--pressure` 的命令。

## 配套回归

服务端定向 Maven 测试 94 项，Lance 取票、REST 和端点授权 18 项，RealmDirectoryLiveTests 双库 2 项，共 114 项通过，无跳过。两次压力模式运行均正常退出，三协议分别输出 CONFIG_OK 和 PRESSURE，所有进程的 POOL_TIMEOUT_LOG_LINES 均为 0。
