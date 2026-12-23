# Lakehouse Catalog Helm 安装

一个 Release 部署一种角色。SINGLE 是默认模式。多域使用一个 CONTROL 和每域一个 MEMBER。各角色均通过 `existingSecret` 引用预建的 Secret，Chart 不生成账号、数据库、证书、PVC 或网关。使用独立命名空间，限制 Secret 读取、Pod 创建、标签写入和端口转发权限。托管角色依赖支持 NetworkPolicy 的 CNI，其他放行规则可能扩大访问范围。

## SINGLE

按 [prod 配置](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application-prod.yml) 准备独立数据库、密钥和预建 PVC。滚动更新或多副本使用 RWX 卷。首次升级先读[迁移要求](../../../docs/frs/realm.md)。此模式不执行多域切换。

```sh
helm upgrade --install lc deploy/helm/lakehouse-catalog -n "$NS" \
  --set-string image="$IMAGE",existingSecret=lc-prod,warehouseClaim=lc-data --wait --timeout 15m
```

## 新建 CONTROL 和 MEMBER

只使用 V23 且包含任务隔离功能的服务端 JAR 与同版本镜像。先按[初始化和注册步骤](../../../docs/realm-provisioning.md)切换独立空库。不要把存量 DEFAULT 库或既有 SINGLE Release 直接改成托管模式。以下示例在仓库根目录执行。

每个 Release 有自己的 prod Secret，提供以下环境变量。密码和令牌不要写进 values、命令行或仓库。

- 数据源使用 `LAKEHOUSE_DB_URL`、`LAKEHOUSE_DB_USERNAME`、`LAKEHOUSE_DB_PASSWORD`。PostgreSQL 另设 `LAKEHOUSE_DB_DRIVER=org.postgresql.Driver`。
- prod 必需项还有 `LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY`、`LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY_ID`、`LAKEHOUSE_CONSOLE_ADMIN_PASSWORD`、`LAKEHOUSE_CONSOLE_ADMIN_PRINCIPAL`、`LAKEHOUSE_STORAGE_CREDENTIAL_SECRET_KEY`。CONTROL 也要填写，使用独立随机值。不要复用任一业务域密钥。
- CONTROL 另需 `REALM_OPERATOR_TOKEN`。MEMBER 另需 `REALM_GATEWAY_SECRET`、`REALM_REGISTRY_URL`、`REALM_REGISTRY_USERNAME`、`REALM_REGISTRY_PASSWORD`。前两种令牌均使用至少 32 字符高熵随机值。每个 MEMBER 只使用本域网关凭据，不得持有运维令牌。注册库连接指向强一致主库。
- 不向 Pod 注入 DBA、旧账号、外部 OIDC 或静态令牌。托管模式禁用运行时 Flyway，升级由 DBA 在停流期间完成。

```sh
helm upgrade --install ops deploy/helm/lakehouse-catalog -n "$NS" \
  --set-string image="$IMAGE",existingSecret=ops-prod,realm.mode=CONTROL --wait --timeout 15m
```

CONTROL 只监听集群内 8080，并通过 NetworkPolicy 拒绝普通 Pod 入站。通过受控的 kubectl port-forward 访问。先注册域，再创建如下 MEMBER。OWNER 是运维回执中的 `instanceId-realmId`，与业务库的 storeId 不同。

```sh
helm upgrade --install team-a deploy/helm/lakehouse-catalog -n "$NS" \
  --set-string image="$IMAGE",existingSecret=team-a-prod,warehouseClaim=team-a-data \
  --set-string realm.mode=MEMBER,realm.key=TEAM_A,realm.owner="$OWNER" \
  --set-string realm.gatewayHost=a.catalog.example.com,realm.tlsSecret=team-a-tls --wait --timeout 15m
```

- 每个域独占一个 PVC。文件仓库为 `file:///tmp/paimon-warehouse/<KEY>`，运行身份必须可写。对象存储部署省略 warehouseClaim，设置 `realm.warehouse=s3://warehouse/team-a` 和 `realm.allocationsSecret`，Secret 的 `roots.yaml` 按[根目录分配清单](../../../docs/frs/realm-storage.md)提供所有域的归属映射。各域使用互不重叠的路径和独立的云权限。
- MEMBER 监听 HTTPS 8443，预建 TLS Secret 含 tls.crt 和 tls.key。证书 SAN 必须覆盖网关连接的 Service 名，例如 `team-a-catalog`。使用 [Nginx 模板](../../nginx/realm-gateway.conf.template)，同命名空间每域独立网关 Pod，标签为 `lakehouse.io/realm-gateway: TEAM_A`。网关验证上游证书，拒绝客户端传入内部头。
- TCP 探针只检查监听端口。首次拉取镜像或挂载卷可能超时。先检查 Pod 事件和 Deployment 就绪状态，再用同一 Release、原绑定和原 Secret 重试，不要重建数据库。网关与登录验证通过后再对外开放流量。核对绑定后执行首次激活，以域内管理员身份经网关读取 `/api/management/v1/server-info`，核对实例、域号和修订，再验证业务读写。更新 Secret 后按运维流程重启对应 Deployment。
