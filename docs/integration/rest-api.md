# REST API 与测试目录登记

[接入指南](README.md) · [文档首页](../README.md)

使用管理接口创建目录，再分别调用格式接口。以下写入示例只用于同机启动的临时 FILE 环境。

## 1. 确认环境和身份

沿用[本地启动](quick-start.md)的 H2 环境，在另一个 Bash 终端执行。已有受保护环境应先完成[换票](authentication.md)，只执行符合权限的读取操作。

~~~bash
BASE=http://127.0.0.1:8080
catalog_api() {
  if [ -n "${TOKEN:-}" ]; then
    printf 'Authorization: Bearer %s\n' "$TOKEN" | curl -fsS -H @- "$@"
  else
    curl -fsS "$@"
  fi
}
catalog_api "$BASE/api/management/v1/catalogs"
~~~

## 2. 创建三个独立目录

仅在管理端与本机引擎共用文件系统时运行。使用全新前缀。若已存在同名目录，先通过 GET 核对格式和仓库，避免向旧仓库写入。

~~~bash
ROOT=$(mktemp -d /tmp/lakehouse-guide.XXXXXXXX)
create_demo_catalog() {
  local name=$1 format=$2
  mkdir -p "$ROOT/$name"
  cat > "$ROOT/$name.json" <<JSON
{"catalog":{"type":"INTERNAL","name":"$name","catalogFormat":"$format",
 "properties":{},"storageConfigInfo":{"storageType":"FILE",
 "allowedLocations":["file://$ROOT/$name/"]}}}
JSON
  catalog_api "$BASE/api/management/v1/catalogs" \
    -H 'Content-Type: application/json' --data-binary "@$ROOT/$name.json"
}
create_demo_catalog paimon_catalog PAIMON
create_demo_catalog iceberg_catalog ICEBERG
create_demo_catalog lance_catalog LANCE
~~~

每份请求体保存在对应仓库目录之外，便于核对允许位置。不要把对象存储密钥写进这些文件。

## 3. 读取验证

~~~bash
catalog_api "$BASE/api/management/v1/catalogs/iceberg_catalog"
catalog_api "$BASE/v1/config?warehouse=paimon_catalog"
catalog_api "$BASE/v1/config?warehouse=iceberg_catalog"
catalog_api "$BASE/lance/v1/namespace/lance_catalog/list"
~~~

创建应返回 201。核对管理响应的 catalogFormat，再检查握手和 Lance 子命名空间列表。客户端若需重新提交，先确认前一次请求是否已落库。409 不能直接当作成功。

已有环境要使用文件提交经审核的 JSON 时，运行 `catalog_api "$BASE/api/management/v1/catalogs" -H 'Content-Type: application/json' --data-binary @catalog.json`。参见[管理 API 说明](../management-api-overview.md)、[协议清单](../catalog-api-endpoints.md)。

## 核对依据

规范 · [catalog-admin](../../openspec/specs/catalog-admin/spec.md)、[catalog](../../openspec/specs/catalog/spec.md)

实现与测试 · [ManagementCatalogController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ManagementCatalogController.java)、[LiveSparkSession.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/LiveSparkSession.scala)、[LanceNamespaceController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceNamespaceController.java)

[文档索引](README.md) · 下一篇 [Kubernetes 部署与验收](kubernetes.md)
