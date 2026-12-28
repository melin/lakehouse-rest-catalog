# 本地快速开始

[接入指南](README.md) · [文档首页](../README.md)

在本机启动一套可丢弃的 H2 服务，先验证目录 API 与控制台静态资源，再接入引擎。

## 1. 构建

需要 JDK 17、Maven 3.9 系列和能下载构建依赖的环境。先确认 mvn 输出中的 Java version 为 17。首次构建包含控制台，保留前端构建步骤。

~~~bash
java -version
mvn -version
mvn -pl :lakehouse-rest-server -am package -DskipTests
~~~

## 2. 只监听本机

~~~bash
WORK=$(mktemp -d)
mkdir -p "$WORK/data"
java -jar lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar \
  --spring.profiles.active=h2 --server.address=127.0.0.1 --server.port=8080 \
  --lakehouse.rest.default-warehouse="file://$WORK/data/" \
  --lakehouse.rest.auto-create-catalog=true
~~~

H2 配置关闭数据面认证与授权，适合本机隔离验证。在这个专用本机环境，连接器示例里的 <TOKEN> 可用非敏感测试字符串占位。受保护环境必须先按[认证指南](authentication.md)换票。控制台登录独立判断。不要将此配置暴露到共享网络。

## 3. 在另一个终端验证

~~~bash
export BASE=http://127.0.0.1:8080
curl -fsS "$BASE/v1/config?warehouse=paimon"
curl -fsS "$BASE/api/management/v1/catalogs"
curl -fsS -o /dev/null -w '%{http_code}\n' "$BASE/console/"
~~~

配置接口应返回 JSON，控制台入口应返回 200。握手可能自动创建默认格式目录。Iceberg、Lance 先用[管理 API](rest-api.md)显式登记，避免占用错误的前缀。

## 4. 验收与退出

用 Ctrl+C 停止前台进程。H2 内存元数据随进程消失，临时目录内文件可能仍保留。验证数据持久化应使用[持久库与共享仓库](kubernetes.md)。若控制台资源缺失，确认打包时未设置 frontend.skip=true。发布包运行方式见[分发包验收](../frs/p1-maintenance-acceptance.md)。

## 核对依据

规范 · [engineering](../../openspec/specs/engineering/spec.md)、[operations](../../openspec/specs/operations/spec.md)

实现与测试 · [LakehouseRestServerApplication.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/LakehouseRestServerApplication.java)、[RestServerProperties.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/RestServerProperties.java)

[文档索引](README.md) · 下一篇 [Spark 会话与多目录接入](spark.md)
