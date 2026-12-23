# Realm 全量回归与隔离部署验收

范围为 FRS-0184 至 FRS-0193。以 `52cc4d7` 为基线，服务端使用 JDK 17、已有控制台静态资源和全新构建目录。验收使用本地临时库、测试账号、测试仓库和一次性证书。未修改线上服务或 K8s，也不覆盖 DataPeak、外部执行集群和真实云端 STS。

## 部署发现及修复

独立启动 CONTROL 时，业务接口已被拦截，但初始化器仍会创建默认目录、授予目录权限并写入 11 个内置敏感类型。两个初始化器共用的 SeedTransaction 现在在 CONTROL 模式下直接返回。SINGLE 和 MEMBER 继续按原配置初始化。升级不会删除已有记录。已有注册库若存在业务数据，需要先核实来源并备份，不能据此自动清理。

## 复验方法

1. 在 JDK 17 下运行 `bash scripts/test-server.sh`。需要真实凭据测试时先按[本地 MinIO 准备步骤](realm-storage.md#复验方法)建桶并注入测试环境变量，再运行 `mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true package`。该命令用于本地验收，需已有控制台静态资源。
2. 使用本机 Docker 分别运行 `bash scripts/test-coordination.sh realm` 和 `bash scripts/test-coordination.sh directory`。前者检查 V22 安装升级，后者使用 V23 库运行 CONTROL、A 域两个副本、B 域一个副本。每域有独立账号及存储根。
3. 运行 `bash scripts/test-realm-gateway.sh`，再用下方命令将同一网关模板连接到真实服务。需要 Docker Desktop、postgres:16、nginx:1.28-alpine、Python 3、curl、OpenSSL 和 unzip。设置 JAVA_HOME，并保证容器能通过 host.docker.internal 访问宿主回环端口。

```sh
python3 scripts/test-realm-deployment.py \
  lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar
```

脚本从 JAR 提取 Flyway 迁移和专属库脚本，用临时 PostgreSQL 完成初始化和版本切换。CONTROL 与 MEMBER 分别通过 java -jar 启动。注册库只读账号只可读取目录和路由表。测试通过真实 Nginx 双段 TLS 访问 MEMBER，保留主机名及证书校验。测试结束关闭进程并清理本次容器、数据库、测试密钥和文件。

## 结果

| 场景 | 结果 |
| --- | --- |
| 安装、升级与重试 | MySQL 8.0.46、PostgreSQL 16.16 的 RealmMigrationLiveTests 共 4 项通过。V22 迁移均观察到至少 500 ms 的锁等待，含等待耗时分别为 2650 和 1282 ms。此项在修复前运行，迁移逻辑未变。 |
| 双库多域 | RealmDirectoryLiveTests 修复后两库各 1 项通过。新建 CONTROL 的目录、授权和敏感类型表均为 0 行。两个域正常初始化，验证了同名表、三格式入口、任务隔离、接管与配额。 |
| 存储凭据 | 临时 MinIO 的 RealmStorageTests 与 RoleScopeTests 合计 13 项通过，验证同一角色在不同实例下的读写边界、近似前缀和临时凭据。 |
| 网关 | Nginx 1.28 模板检查通过。独立进程使用 PostgreSQL 16，直接访问 MEMBER 及客户端自行指定其他域均返回 403。穿过网关登录后可查询 TEAM_A 本域身份及审计。 |
| 暂停、恢复、重启 | 暂停后原票返回 403，恢复后原票返回 401。新登录读取的修订号由 2 变为 4。重启 MEMBER 后旧票仍被拒绝，新登录可用。再次查询确认三张业务表在 CONTROL 为空，在 MEMBER 非空。 |
| 单域故障恢复 | 使用临时内存卷单独运行 CoordinationLiveTests，H2 和两种真实数据库共 3 项通过。双 JVM 租约到期后 MySQL 约 51 ms、PostgreSQL 约 19 ms 接管。两库各 3 次投递、2 个预期副作用、2 次确认。 |

## 全量统计

修复前服务端 1079 项，1070 通过、9 跳过。修复后启用临时 MinIO，服务端 1079 项中 1071 通过、8 跳过，依赖模块另有 5 项通过。两轮均无失败或错误。角色与凭据 13 项已包含在第二轮通过数中。

默认跳过的 8 个测试条目包含 3 组已独立执行的套件。RealmMigrationLiveTests、RealmDirectoryLiveTests、CoordinationLiveTests 展开数据库参数后分别为 4、2、3 项，全部通过。其余 RemoteSensitivityLiveTests 和 GovernanceMigrationLiveTests 不属于本次 Realm 验收，未单独运行。此次不验证生产网络、网关高可用或线上滚动发布。
