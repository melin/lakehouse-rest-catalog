# 开发与测试

[文档首页](../README.md) · [模块与架构](../architecture/README.md) · [提交规范](../git-commit-convention.md) · [开发约定](../../AGENTS.md)

## 构建与测试

使用 JDK 17 和 Maven 3.9.x，在根目录按需选择命令。首次构建保留前端步骤，单独构建控制台需要 Node.js 20 或更高版本。

```bash
# 构建并安装各模块到本地 Maven 仓库
mvn clean install -DskipTests

# 运行服务端及其依赖模块的测试
mvn -pl :lakehouse-rest-server -am test

# 仅构建控制台
./scripts/build-console.sh
```

## 契约与文档校验

使用 Python 3 并安装 PyYAML。修改管理 API 后先运行 `python3 scripts/gen-management-contract.py` 更新[管理契约](../paimon-management-contract.md)，再检查差异。其他校验按改动范围选择。

```bash
python3 scripts/verify-management-contract.py
python3 scripts/verify-spark-sql-doc.py
python3 scripts/verify-lineage-doc.py
python3 scripts/verify-iceberg-endpoints.py
python3 scripts/verify-lance-endpoints.py
python3 scripts/verify-console.py
python3 scripts/verify-frs.py
```

修改实体时按[数据模型](../data-model.md)同步数据库快照和迁移。新版本使用增量迁移，保留已发布的 Flyway 基线。新增配置时更新[配置参考](../configuration/README.md)。

## 端到端验证

脚本会创建测试数据或启动临时服务。先查看脚本开头的版本、端口和认证要求，使用独立测试库与仓库目录。

| 场景 | 脚本 | 接入与限制 |
| --- | --- | --- |
| Spark SQL | [e2e-spark-sql.sh](../../scripts/e2e-spark-sql.sh) | [Spark](../integration/spark.md) |
| Lance 实表读写 | [e2e-lance-spark.sh](../../scripts/e2e-lance-spark.sh) | [Lance](../integration/lance.md) |
| Flink SQL | [e2e-flink-sql.sh](../../scripts/e2e-flink-sql.sh) | [Flink](../integration/flink.md) |
| 控制台单点登录 | [e2e-keycloak-sso.sh](../../scripts/e2e-keycloak-sso.sh) | [登录与认证](../console-auth.md) |

各格式的实现边界见[功能支持矩阵](../frs/format-support-matrix.md)，按需求编号查询[验收记录](../frs/acceptance.md)。
