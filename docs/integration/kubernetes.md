# Kubernetes 部署与验收

[接入指南](README.md) · [文档首页](../README.md)

部署前先确认镜像版本、元数据库、配置来源与共享仓库。仓库示例使用 Longhorn RWX PVC，应用和仓库卷分别管理。

## 准备与预检

使用[部署指南](../../deploy/kubernetes/README.md)、[应用清单](../../deploy/kubernetes/lakehouse-rest.yaml)和[卷清单](../../deploy/kubernetes/warehouse-pvc.yaml)。准备独立命名空间、可访问的数据库及预建库，核对镜像拉取权限、存储类和节点挂载能力。将环境差异写入审核后的部署副本，生产秘密通过受控配置注入。

~~~bash
python3 scripts/verify-k8s-manifests.py
kubectl config current-context
kubectl get namespace lakehouse-rest
kubectl get storageclass longhorn
kubectl -n lakehouse-rest get pvc lakehouse-rest-warehouse
~~~

新环境可能还没有命名空间或 PVC。先按部署指南准备命名空间，再创建审核后的卷，等待 Bound 后部署应用。已有 PVC 不要因升级而删除重建。

## 实施发布

以下步骤会写入集群。仅在目标环境已确认、变量指向该环境审核后的清单时执行。

~~~bash
kubectl apply -f "${WAREHOUSE_MANIFEST:?}"
kubectl -n lakehouse-rest get pvc lakehouse-rest-warehouse
~~~

确认卷状态后继续。

~~~bash
kubectl apply -f "${APP_MANIFEST:?}"
kubectl -n lakehouse-rest rollout status deployment/lakehouse-rest-server
kubectl -n lakehouse-rest get pods,svc -o wide
~~~

## 交付检查

示例挂载路径为 /tmp/paimon-warehouse，Service 端口 8080，示例 NodePort 30818。探针检查 /v1/config，200、401、403 均表示进程可回应。另用授权主体执行实际目录读取，检查控制台静态资源与引擎对仓库的可见性。

升级前记录镜像摘要、数据库备份和对照表版本。升级后比对行数与文件可见性。回滚应用前复核新迁移与旧版本的兼容性。跨节点、滚动升级及 ACR 实际推送仍见[第六批验收](../frs/p1-maintenance-acceptance.md)。

## 核对依据

规范 · [deployment](../../openspec/specs/deployment/spec.md)、[operations](../../openspec/specs/operations/spec.md)

实现与测试 · [FlywayBaselineTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java)、[RestServerProperties.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/config/RestServerProperties.java)

[文档索引](README.md) · 下一篇 [Prometheus 与质量告警](monitoring.md)
