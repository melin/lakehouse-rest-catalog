# 部署与运维

[文档首页](../README.md) · [配置参考](../configuration/README.md) · [监控](../integration/monitoring.md) · [故障排查](../integration/troubleshooting.md)

## 运行环境

| Spring profile | 数据源 | 建表方式 |
| --- | --- | --- |
| 默认 | MySQL | Flyway 迁移后校验结构 |
| `postgresql` | PostgreSQL | Flyway 迁移后校验结构 |
| `h2` | 内存 H2，仅用于[本地验证](../integration/quick-start.md) | Hibernate 自动更新，关闭 Flyway |
| `prod` | 通过环境变量指定 MySQL 或 PostgreSQL | Flyway 迁移后校验结构 |

## 生产配置

先创建独立的空数据库，授予应用账号执行迁移所需的权限。按 [application-prod.yml](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application-prod.yml) 配置环境变量。使用 Secret 或密钥管理系统注入敏感值，所有副本共享同一组密钥。

| 环境变量 | 必填 | 说明 / 生成方式 |
| --- | --- | --- |
| `LAKEHOUSE_DB_URL` | 是 | JDBC 连接串，如 `jdbc:mysql://db:3306/lakehouse_catalog?...`。`{vendor}` 由它解析出 Flyway 方言目录 |
| `LAKEHOUSE_DB_USERNAME` / `LAKEHOUSE_DB_PASSWORD` | 是 | 元数据库账号口令 |
| `LAKEHOUSE_DB_DRIVER` | 否 | 默认 `com.mysql.cj.jdbc.Driver`；PostgreSQL 填 `org.postgresql.Driver` |
| `LAKEHOUSE_DB_POOL_SIZE` | 否 | Hikari 连接池大小，默认 20 |
| `LAKEHOUSE_REST_DEFAULT_WAREHOUSE` | 否 | 新建 catalog 的默认仓库位置，默认 `file:///tmp/paimon-warehouse`；生产建议指向对象存储 |
| `LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY` | 是 | HMAC 签名密钥，Base64 且解码后 ≥32 字节：`openssl rand -base64 48`。轮换见[轮换签名密钥](#轮换签名密钥) |
| `LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY_ID` | 是 | 令牌头部的 `kid`，如 `key-2026-01` |
| `LAKEHOUSE_CONSOLE_ADMIN_PASSWORD` | 是 | 控制台 `admin` 账号的强口令（不要用 `admin`） |
| `LAKEHOUSE_CONSOLE_ADMIN_PRINCIPAL` | 是 | `admin` 映射到的真实服务管理员主体，同时是 `bootstrap-principal` 与唯一的 `service-admins`；不要用默认的 `root` |
| `LAKEHOUSE_STORAGE_CREDENTIAL_SECRET_KEY` | 是 | 存储凭据加密密钥，Base64：`openssl rand -base64 48`。**生成后必须持久化保存**，换了它已入库的凭据将解不开 |

在仓库根目录启动构建好的 JAR。

```bash
java -jar lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar \
  --spring.profiles.active=prod
```

### 数据库迁移

首次启动时 Flyway 从 `db/migration/{vendor}/V*.sql` 建表，随后 Hibernate 校验结构。空库无需导入 SQL 快照。存量库升级前先备份，核对迁移历史和[版本兼容要求](../frs/realm.md)。已应用的迁移保持不变，结构变更通过新增版本提交。

## 分发包

使用 JDK 17 在仓库根目录执行：

```bash
mvn -Prelease -pl :lakehouse-rest-server -am -DskipTests clean package
```

分发包位于 `lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-catalog-<version>.tar.gz`。
解压后，`lib/` 包含可执行 Spring Boot JAR，`bin/server.sh` 前台启动服务，`conf/` 存放外部配置。
启动脚本默认使用 `prod` profile。生产部署前按本节的生产配置说明设置数据库与认证环境变量，
可由 systemd 或其他进程管理器托管。支持在 `conf/application.yml` 中追加配置，
通过 `JAVA_HOME` 选择 Java，通过 `JAVA_TOOL_OPTIONS` 设置 JVM 参数。

本地可用 H2 临时实例验收：

```bash
./bin/server.sh --spring.profiles.active=h2 --server.address=127.0.0.1 --server.port=8080
```

## 容器与 Kubernetes

在仓库根目录完成 [Build](../../README.md#build) 后，可用 Docker Buildx 将双架构镜像推送到已登录的目标仓库。执行前设置带仓库名和标签的 `IMAGE`。

```bash
docker buildx build --platform linux/amd64,linux/arm64 -t "${IMAGE:?}" --push .
docker buildx imagetools inspect "$IMAGE"
```

按 [Helm 安装说明](../../deploy/helm/lakehouse-catalog/README.md) 准备 Secret 和共享卷。部署后按 [Kubernetes 接入指南](../integration/kubernetes.md) 核对探针、存储和服务访问。多域需另读 [Realm 初始化与注册](../realm-provisioning.md)。

## 轮换签名密钥

滚动更新期间，新旧副本必须能验证彼此签发的令牌。为两把密钥使用不同的 `kid`，以下用 A 和 B 代指密钥材料。

1. 继续使用 A 签发，设置 `signing-key-id: k1` 和 `verify-only-keys: {k2: <B>}`。滚动更新，确认每个副本都接受 k1 和 k2。
2. 改用 B 签发，设置 `signing-key-id: k2` 和 `verify-only-keys: {k1: <A>}`。等所有副本完成切换，再等待至少一个令牌 TTL。
3. 确认日志中 `access tokens verified with a non-active signing key` 连续一个统计窗口无新增，再清空 `verify-only-keys` 并滚动更新。旧签名的预览游标失效时重新加载第一页。

存储凭据加密密钥必须单独保管，轮换令牌签名密钥时保持它不变。

## 验证令牌续期

在开启认证的隔离测试环境将 `lakehouse.rest.auth.access-token.ttl` 设为 `90s`。按[引擎续期配置](../engine-token-refresh-design.md)启用令牌交换，在同一个 Spark 会话中每 20 秒读取一次受保护表，持续至少 5 分钟。

确认原始令牌过期后查询仍成功，且服务端有 `exchanged an access token` 记录。没有换票记录时检查认证方式和 scope。换票后仍返回 401 时检查客户端是否使用新令牌。
