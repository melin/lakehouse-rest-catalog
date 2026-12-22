# RC.2 集群滚动升级与共享仓库验收

2026-12-22，Kubernetes v1.33.4，原生 linux/amd64。被测版本 [v1.0.0-rc.2](../releases/v1.0.0-rc.2.md)，标签提交 `1b7b777`。服务位于 `lakehouse-rest` 命名空间，Deployment 和 NodePort Service 均名为 `lakehouse-rest-server`。

| 修订 | ACR 镜像索引摘要 | Pod | 节点 |
|---|---|---|---|
| 8 | `sha256:403b1856c8b8d639e8a7e35809ea987b9315d2d14dce59f8925773be703beafc` | `lakehouse-rest-server-677964b96f-2rtlt` | node1 |
| 9 | `sha256:a20d7ffa94e91f591576fe260d12b7e93ca138b63b647f4a68f6fd959bf1c815` | `lakehouse-rest-server-6f58bf6f7f-fxrwq` | node2 |

核对 ACR 索引与发布摘要一致。用 JSON Patch 校验旧值后同时替换服务和 prepare-warehouse 的镜像，保留配置、探针、Service、卷和调度参数。两容器实际 imageID 均与修订 9 摘要一致。原镜像不等同于 RC.1。

## FRS-0166

- 升级前，原路径 `/tmp/paimon-warehouse` 已为 NFSv4 挂载点，属主 10001:10001，权限 0750。顶层有一个条目，无隐藏条目，递归普通文件数为 0。沿用原卷，无需搬迁。未演练从其他卷复制非空业务数据。
- `lakehouse-rest-warehouse` 为独立 10 GiB Longhorn ReadWriteMany PVC，UID 为 `b27e863d-06b6-4d46-a373-07370849520b`，PV 为同一 UID 加 `pvc-` 前缀。升级前后 PVC 均为 Bound，Longhorn 报告 attached、healthy，配置三个副本。
- node1 旧应用写入随机命名的隐藏校验文件。node4 的独立验证 Deployment `rc2-rwx-1b7b777` 以 UID 10001 挂载同一卷，校验文件并写入回执，node1 反向核对。删除验证 Deployment，等待其 Pod 删除，确认 PVC 身份与两份文件不变。重建验证 Deployment 再次挂载，两份摘要均一致。
- node2 新应用再次读回两份文件，新增第三份由 node4 校验。再次卸载验证 Deployment，node2 验证三份摘要后仅清理本次测试文件。升级前后按相对路径、类型、权限、属主、属组和大小排序生成的目录清单 SHA-256 均为 `7fab5871ab230cfad3ae6a6aeb61111ba106c7fefaf79ec575a7e43ac02def0c`。

| 写入节点 | SHA-256 |
|---|---|
| node1 | `19be6e85f08664d0fa12a6a6f6184e1fc97be90e0fe03ede3d3384079f3e8a7d` |
| node4 | `61f92274c2aa0451221fcb7e491d5e6f88557b527204ba154e8aaeac7c3b3ff4` |
| node2 | `4c4fce67d95ac251ac7e5f535ef4ccba83070ba75ef8dd99af3398174031e2aa` |

卸载验收限定为使用真实 PVC 的独立测试工作负载。线上 Catalog 保持运行，未删除 PVC、命名空间或所有挂载，也未模拟存储副本故障。

## FRS-0167

单副本 RollingUpdate，maxSurge 为 1、maxUnavailable 为 0。下表为客户端观察到的 UTC 时间。Pod 与 EndpointSlice 由两个 watch 分别采集，毫秒差异不用于推断控制器内部顺序。

| 时间 | 事件 |
|---|---|
| 10:35:18 | 提交镜像替换，原端点仍就绪 |
| 10:35:19.834 | 新 Pod 调度到 node2 |
| 10:37:43.511 | 新端点未就绪，旧端点保持就绪 |
| 10:37:44.522 | 新 Pod Running，Ready 为 False |
| 10:37:55.371 | EndpointSlice 同时报告两个就绪端点 |
| 10:37:55.377 | 新 Pod Ready 为 True |
| 10:37:55.423 | 旧 Pod 进入删除流程 |
| 10:37:55.455 | 旧端点 terminating 且不就绪，仅新端点就绪 |
| 10:38:01.262 | EndpointSlice 仅保留新端点 |
| 10:38:02.266 | 旧 Pod 删除阶段最后一次观测为 Failed |

Deployment 滚动更新成功，最终 1/1 就绪，重启 0 次。旧 Pod 的事件为 Normal / Killing，记录停止容器。未采集到旧容器退出码，无法确认其退出原因或断言优雅停机成功。未观察到就绪端点空窗。

[NodePort 分段统计](k8s-rc2-nodeport.csv)覆盖 10:33:46.424 至 10:38:45.782 UTC。通过 node1 的 30818 端口，每轮并发新建三个 HTTP 连接，目标间隔 0.5 秒，最大实测间隔 1.526 秒。590 轮共 1770 次请求，控制台 /console/ 均为 200 且含 HTML，匿名 /v1/config 和 /api/management/v1/catalogs 均为 401。采样不能排除间隔内的瞬时故障。

分别在新旧应用 Pod 内访问本机 8080，核对以下结果。认证信息仅在验证进程内使用。

- 控制台登录、目录列表、paimon_catalog 详情、Paimon 配置握手与数据库列表均为 200。7 个目录的名称集合及数据库列表摘要一致。
- 统一搜索关键词为 a，表搜索 12 项、综合搜索 30 项。两次检查的总数和各自前五条结果摘要一致。未更改业务表。

复核命令包括 `kubectl -n lakehouse-rest rollout status deployment/lakehouse-rest-server`、`kubectl -n lakehouse-rest get pods,pvc,endpointslices`、`python3 scripts/verify-k8s-manifests.py` 和 `python3 scripts/verify-frs.py`。若后续需回退，先核实部署版本与数据库兼容性，保留独立卷，按修订 8 恢复两处镜像后重新核对端点与认证响应。
