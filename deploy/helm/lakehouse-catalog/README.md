# 独立单域安装

每个实例使用独立的数据库、签名及加密密钥、存储路径和预建 PVC。滚动或多副本部署使用支持跨节点挂载的 RWX 卷。先确认运行用户有写权限。该 Chart 不创建数据库、持久卷或明文 Secret，不提供共享租户入口。

1. 在目标命名空间准备现有 Secret。按 [prod 配置](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application-prod.yml) 提供 LAKEHOUSE_DB_URL、LAKEHOUSE_DB_USERNAME、LAKEHOUSE_DB_PASSWORD、LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY、LAKEHOUSE_ACCESS_TOKEN_SIGNING_KEY_ID、LAKEHOUSE_CONSOLE_ADMIN_PASSWORD、LAKEHOUSE_CONSOLE_ADMIN_PRINCIPAL 和 LAKEHOUSE_STORAGE_CREDENTIAL_SECRET_KEY。使用 PostgreSQL 时设置 LAKEHOUSE_DB_DRIVER=org.postgresql.Driver。不要复用其他实例的密钥。
2. 先完成[迁移前检查](../../../docs/frs/realm.md)，使用包含 V22 的镜像。将 IMAGE 设置为实际的镜像引用。首次安装或升级前运行模版检查。

```sh
helm template lc deploy/helm/lakehouse-catalog --set-string image="$IMAGE",existingSecret=lc-prod,warehouseClaim=lc-data
helm upgrade --install lc deploy/helm/lakehouse-catalog --namespace lakehouse-catalog --set-string image="$IMAGE",existingSecret=lc-prod,warehouseClaim=lc-data --wait --timeout 15m
```

3. 服务默认仅在集群内开放 8080 端口。TCP 探针只检查监听状态。通过受保护的 HTTPS 入口使用已认证的服务管理员访问 GET /api/management/v1/server-info，核对实例标识、SINGLE 和 DEFAULT，再执行实际读写验证。门禁失败时停止放量。
