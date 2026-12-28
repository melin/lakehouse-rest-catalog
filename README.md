# Lakehouse Catalog

Lakehouse Catalog 是一个独立部署的 REST 元数据服务。团队可以用同一套控制台管理 Apache Paimon、Apache Iceberg 和 Lance 表，通过 Spark 或 Flink 读写数据，并集中管理访问权限、存储凭据和数据治理策略。

[快速部署](#快速部署) · [接入指南](docs/integration/README.md) · [架构](docs/architecture/README.md) · [版本记录](CHANGELOG.md)

## 项目特性

- **多格式目录**　通过各格式的 REST 接口管理命名空间、表结构与版本。
- **计算引擎接入**　支持 Spark 3.5、4.1 和 Flink SQL，按表格式选择连接器。
- **身份与授权**　通过 OAuth 2.0 获取令牌，结合角色（RBAC）和属性（ABAC）控制访问范围。
- **敏感数据保护**　扫描敏感字段，通过 Spark 扩展执行行过滤和列脱敏。
- **存储凭据下发**　按表及访问权限签发临时凭据，支持 STS，减少作业持有长期密钥的需要。
- **血缘与质量**　追踪表级和列级血缘，查看数据画像、质量规则和每次运行的结果。
- **Realm 隔离**　默认以单域运行。多域部署可独立管理各域的生命周期、身份和元数据存储。
- **Web 控制台**　管理目录与授权，调度表优化任务，查看执行状态和运行指标。

### 表格式支持

| 接入方式 | Paimon | Iceberg | Lance |
| --- | --- | --- | --- |
| Spark SQL | 支持 | 支持 | 支持 |
| Flink SQL | 支持 | 支持 | 暂未接入 |
| 版本管理 | Snapshot | Snapshot | Version |

各格式在建表、Schema 演进和维护操作上有差异。详见[三格式功能支持矩阵](docs/frs/format-support-matrix.md)。

## Build

在仓库根目录使用 **JDK 17** 和 **Maven 3.9.x**。首次构建需要下载 Java 和前端依赖。

```bash
mvn -version
mvn -pl :lakehouse-rest-server -am clean package -DskipTests
```

可执行 JAR 已包含 Web 控制台，输出目录为 `lakehouse-rest-spring-parent/lakehouse-rest-server/target/`。
需要带启动脚本和外部配置的 `tar.gz` 时，改用[分发包构建命令](docs/operations/README.md#分发包)。

## 快速部署

本地体验可任选 JAR 或 Docker，均使用内存 H2。**H2 配置关闭数据面认证和授权，仅限本机测试**。进程退出后元数据丢失，仓库文件可能保留。

### 本地运行

完成 Build 后执行，使用临时目录存放测试数据。

```bash
WORK=$(mktemp -d)
mkdir -p "$WORK/data"
java -jar lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar \
  --spring.profiles.active=h2 --server.address=127.0.0.1 --server.port=8080 \
  --lakehouse.rest.default-warehouse="file://$WORK/data/" \
  --lakehouse.rest.auto-create-catalog=true
```

### Docker

仓库根目录的 Dockerfile 直接使用 Build 生成的 JAR，无需先启动本地 Java 进程。

```bash
docker build -t lakehouse-catalog:local .
docker run --rm -p 127.0.0.1:8080:8080 lakehouse-catalog:local \
  --spring.profiles.active=h2 \
  --lakehouse.rest.auto-create-catalog=true
```

### 验证服务

在另一个终端请求 Paimon 目录配置。首次请求会按上述配置自动创建测试目录。

```bash
curl -fsS 'http://127.0.0.1:8080/v1/config?warehouse=paimon'
```

收到 JSON 响应后，打开 [Web 控制台](http://127.0.0.1:8080/console/)。登录方式见[控制台认证](docs/console-auth.md)。按 `Ctrl+C` 停止前台服务。

### Kubernetes / Helm

生产部署使用 `prod` 和独立的 MySQL 或 PostgreSQL 数据库。按[生产配置](docs/operations/README.md#生产配置)和 [Helm 安装指南](deploy/helm/lakehouse-catalog/README.md)在目标命名空间准备 Secret `lc-prod` 和 PVC `lc-data`。滚动升级或多副本部署使用 RWX 卷。

以下命令安装默认的单域服务。将 `NS` 设为目标命名空间，`IMAGE` 设为集群可拉取的完整镜像名和版本标签。

```bash
helm upgrade --install lc deploy/helm/lakehouse-catalog \
  -n "${NS:?请设置目标命名空间}" \
  --set-string image="${IMAGE:?请设置镜像地址和标签}" \
  --set-string existingSecret=lc-prod,warehouseClaim=lc-data \
  --wait --timeout 15m
```

多域部署需要独立的 CONTROL 和 MEMBER 实例，详见 [Realm 初始化指南](docs/realm-provisioning.md)。

## 更多文档

| 任务 | 文档 |
| --- | --- |
| 接入计算引擎 | [Spark](docs/integration/spark.md) · [Flink](docs/integration/flink.md) · [REST API](docs/integration/rest-api.md) |
| 配置权限和存储 | [配置参考](docs/configuration/README.md) · [授权](docs/authorization.md) · [对象存储](docs/integration/object-storage.md) |
| 部署与排障 | [运维指南](docs/operations/README.md) · [轮换签名密钥](docs/operations/README.md#轮换签名密钥) · [监控](docs/integration/monitoring.md) · [故障排查](docs/integration/troubleshooting.md) |
| 参与开发 | [开发与测试](docs/development/README.md) · [控制台静态校验（30 组 266 项）](docs/console.md) · [完整文档索引](docs/README.md) |

## License

本项目采用 [Apache License 2.0](LICENSE) 许可。
