# Kubernetes 部署

使用 [v1.0.0 正式版](../../docs/releases/v1.0.0.md) 时，将下方应用清单副本中 `prepare-warehouse` 与 `lakehouse-rest-server` 的本地构建镜像同时替换为 `registry.cn-hangzhou.aliyuncs.com/melin_1204/lakehouse-rest-catalog@sha256:cc403d1d51753bf1d2079b0bb4d833beaacba60b80c95cbacaae7b54da8d5069`。已有部署可只更新这两个容器的镜像，保留原有配置和 PVC。

应用和仓库卷独立管理。首次部署先检查存储类，再创建 PVC 和应用。

```bash
kubectl get storageclass longhorn
kubectl create namespace lakehouse-rest  # 仅首次且命名空间不存在时执行
kubectl apply -f deploy/kubernetes/warehouse-pvc.yaml
kubectl -n lakehouse-rest get pvc lakehouse-rest-warehouse
kubectl apply -f deploy/kubernetes/lakehouse-rest.yaml
kubectl -n lakehouse-rest rollout status deployment/lakehouse-rest-server
```

## 1. 资源和数据生命周期

- `warehouse-pvc.yaml` 创建 10 GiB 的 Longhorn 共享卷声明。其他集群需预先选择支持 ReadWriteMany 的存储类。
- `lakehouse-rest.yaml` 包含 ConfigMap、Deployment 和 NodePort Service。部署前检查外部数据库连接和镜像版本，限制对含凭据的 ConfigMap 的访问。
- 更新或卸载应用只操作应用清单。**不要删除整个目录下的资源或命名空间**。存储类回收策略为 Delete 时，删除 PVC 可导致仓库数据被删除。数据库和仓库卷需分别备份。

## 2. 部署步骤

### 2.1 前置条件

| 条件 | 说明 |
| --- | --- |
| Kubernetes | 1.24 及以上（清单只用 `apps/v1` 与 `v1` 的稳定 API） |
| 外部 MySQL | 8.0，库为 `lakehouse_catalog` **且该库需已存在**（`create database` 是 DBA 的活，应用不建库）。表结构不用管：启动时 Flyway 从 jar 里的 `classpath:db/migration/mysql` 自动应用 V1 基线，之后 `ddl-auto: validate` 再校验一遍，不一致则启动失败 |
| 仓库卷 | 支持 RWX 的 CSI 驱动，节点已具备相应挂载能力，卷根允许设置属主和权限 |
| 镜像 | 需先构建并让节点拿得到，见 2.2 |

### 2.2 构建镜像

镜像里只有 jar，不编译：

```bash
mvn -o -pl :lakehouse-rest-server -am clean package -DskipTests
docker build -t registry.cn-hangzhou.aliyuncs.com/melin_1204/lakehouse-rest-catalog:1.0.0 .
```

单节点集群（kind / minikube）可以直接送进节点，跳过 registry：

```bash
kind load docker-image registry.cn-hangzhou.aliyuncs.com/melin_1204/lakehouse-rest-catalog:1.0.0
minikube image load registry.cn-hangzhou.aliyuncs.com/melin_1204/lakehouse-rest-catalog:1.0.0
```

多节点集群推 registry；节点架构不一致时要用多架构镜像
（`PLATFORMS=linux/amd64,linux/arm64 PUSH=1 ../../scripts/build-image.sh`，详见仓库根 README §8.1）。

**改镜像 tag 要同步改清单**：`lakehouse-rest.yaml` 里两处引用（`prepare-warehouse`
与主容器）。`scripts/verify-k8s-manifests.py` §9 会核对清单引用的镜像是不是
Dockerfile 里构建的那个。

### 2.3 改配置

文件里 ConfigMap 段的 `application-k8s.yml` 是完整配置（相对镜像内 `application.yml`
只写覆盖项）。部署前至少要确认三处：

```yaml
spring.datasource.url:      jdbc:mysql://<外部 MySQL>:3306/lakehouse_catalog?...
spring.datasource.password: <口令>
lakehouse.rest.default-warehouse: file:///tmp/paimon-warehouse   # 见 2.4 的路径说明
```

### 2.4 从节点目录切换到持久卷

保持容器路径 `/tmp/paimon-warehouse`，已登记的 `file://` 地址不变。`/tmp` 其余部分仍用 emptyDir。

升级前检查原 Pod 的仓库目录，包括隐藏文件。若有数据，先暂停写入、备份并迁移到独立 PVC，核对文件和权限后再切换。直接更换卷不会自动复制文件。原目录为空时可直接切换。解除旧的节点绑定并核实新 Pod 的挂载，切换后如有新写入，回退前还需同步增量。

### 2.5 应用与验证

```bash
kubectl apply -f deploy/kubernetes/lakehouse-rest.yaml
kubectl -n lakehouse-rest rollout status deploy/lakehouse-rest-server
```

访问：

```bash
# 集群外（NodePort，端口写死 30818）
curl -s http://<节点IP>:30818/v1/config

# 本机临时转发，不必关心节点 IP
kubectl -n lakehouse-rest port-forward deploy/lakehouse-rest-server 8080:8080 &
curl -s http://127.0.0.1:8080/v1/config

# 管理面：列出 catalog
curl -s http://127.0.0.1:8080/api/management/v1/catalogs
```

`/v1/config` 会返回 warehouse 与 prefix。鉴权默认关闭（`lakehouse.rest.auth.enabled: false`），
要开的话在 ConfigMap 里打开并配上 `tokens`，客户端带 `Authorization: Bearer <token>`。

---

## 3. 几个取舍

### 3.1 副本数固定为 1

服务默认运行一个副本。共享卷允许滚动更新期间新旧 Pod 在不同节点同时挂载。扩容前仍需验证并发写入语义。外部引擎访问 file:// 目录时也需相同的共享挂载。

### 3.2 探针用 exec + curl，而不是 httpGet

`httpGet` 只把 200–399 视为成功。清单若开启鉴权，`/v1/config` 无令牌返回 401，
用 `httpGet` 的话 readinessProbe 永远失败、Pod 永不进 Endpoints，表现是
「容器在跑、日志正常，但 Service 没有后端」。所以探针显式把 401/403 也算作
「进程已经在处理请求」，与 Dockerfile 的 `HEALTHCHECK` 一致。

### 3.3 仓库目录权限

`prepare-warehouse` 挂载同一 PVC 到 `/data`，仅设置卷根权限为 0750、属主为 10001:10001。应用容器通过原仓库路径访问。

### 3.4 建表语句随 jar 走，不由部署方执行

库结构由 **Flyway 在应用启动时**应用到外部 MySQL，脚本在 jar 里的
`classpath:db/migration/mysql/V1__baseline.sql`。部署方什么都不用做——外部库只需要存在，
甚至连表都不需要预先建。

这一节此前写的是「DDL 由 Dockerfile 打进镜像、K8s 的 initContainer 拿它初始化空库」。
两件事都不成立：镜像里的那份 `sql/schema-mysql.sql` 从来没有被任何 initContainer 用过
（清单里的 `initContainers` 只有 `prepare-warehouse`），而且容器里也没有 mysql 客户端——
它一直在为一件不存在的事准备着。现在那份 DDL 已从镜像移除，只剩 jar 里这一份。

这样带来两个变化：

- **首次部署少一步。** 以前要 `mysql < sql/schema-mysql.sql`，现在直接把外部库建好
  （`create database lakehouse_catalog`）、连接串填对，Pod 起来就建好了。
- **滚动升级也不需要「先执行 DDL、再滚镜像」的顺序。** 新代码要的增量结构写在
  `V2__xxx.sql` 里随 jar 发布，由新 Pod 启动时自行应用。空库得到的是 V1 + V2，
  存量库得到的是 baseline 标记 + V2，两种路径终点同一套结构。

**升级期改写迁移脚本要格外小心。** `validate-on-migrate: true` 会比对「已应用版本的
checksum」与「当前文件内容」，**V1 的内容一旦变过，所有已经应用过 V1 的库都会启动失败**：

```
Validate failed: Migration checksum mismatch for migration version 1
```

因此改结构的路径是**新增一个版本**，而不是改 V1：

```bash
# 1. 改实体后重生成快照（这份是「给人看的当前结构」，不再参与启动流程）
./scripts/gen-mysql-ddl.sh

# 2. 手写增量，放进同一个目录
$EDITOR lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/mysql/V2__add_xxx.sql

# 3. 重新打包并发版
mvn -o -pl :lakehouse-rest-server -am clean package -DskipTests
```

全是增量的原因见 `scripts/gen-flyway-baseline.py` 的 docstring——那个脚本只负责把
「接入 Flyway 时的当前结构」派生一次成 V1，此后就拒绝再动 V1（出现 V2 它会直接退出码 2）；
同一时刻 `--check` 也降级为信息性跳过（exit 0），因为它要验的「V1 与快照逐字一致」
在演进期本就不再成立。

### 3.5 优雅停机的三处配合

| 位置 | 值 | 作用 |
| --- | --- | --- |
| `application-k8s.yml` | `spring.lifecycle.timeout-per-shutdown-phase: 30s` | 在途请求排空的等待上限 |
| Deployment | `terminationGracePeriodSeconds: 45` | 必须大于上一项，留 15s 给 preStop 与 JVM 收尾 |
| Deployment | `preStop: sleep 5` | 等 Service 的 Endpoints 先摘掉本 Pod——摘除是异步的，不等的话这段窗口里的新请求会打到已停止监听的端口 |

只设其中的一两项，都会让优雅停机在某条路径上失效。

---

## 4. 校验

清单的内部一致性有脚本检查，不需要集群：

```bash
python3 scripts/verify-k8s-manifests.py
```

脚本检查应用和 PVC 的引用、容器挂载路径、探针、镜像与端口。第 10 组检查禁止使用 hostPath 和固定主机名，要求仓库使用独立的 RWX PVC。

§11 盯 schema 里容易写错的一处：所有 `exec` 必须写成 `exec.command: [...]`。
把命令直接挂在 `exec:` 下面（YAML 列表）能过 YAML 解析、也能过
`--dry-run=client --validate=false`，但 apiserver 会拒绝：
`cannot unmarshal array into Go struct field LifecycleHandler...preStop.exec of type v1.ExecAction`。

§12 盯 root initContainer 的能力是否配齐：脚本里出现 `chmod` 就必须有 `CAP_FOWNER`、
出现 `chown` 就必须有 `CAP_CHOWN`。缺了的表现是 Init 阶段
`chmod: changing permissions of '/data': Operation not permitted`——
dry-run 和 schema 校验都不会拦，只有 Pod 真的跑起来才报。

这些错误 `kubectl apply` 时都不会报，只在运行时表现成 Pod Pending 或启动时报「解析不了占位符」。

---

## 5. 部署验收

检查 PVC 处于 Bound，Deployment 就绪，容器的仓库路径是独立挂载点且可读写。检查 Service 仅指向就绪的 Pod，并验证控制台和 API 鉴权响应。

```bash
kubectl -n lakehouse-rest get pvc,pod -o wide
kubectl -n lakehouse-rest exec deploy/lakehouse-rest-server -c lakehouse-rest-server -- df -T /tmp/paimon-warehouse
kubectl -n lakehouse-rest get endpointslice -l kubernetes.io/service-name=lakehouse-rest-server
```

## 6. 常见问题

**Pod 一直 ContainerCreating，事件里说找不到 configmap**
apply 的是 `deploy/kubernetes/lakehouse-rest.yaml` 这一个文件（三个文档按序创建）。
如果只 apply 了其中一段（例如把 Deployment 单独摘出来），就会缺 ConfigMap。

**apply 报 `namespaces "lakehouse-rest" not found`**
命名空间还没建（本版清单**不再声明 Namespace**）：`kubectl create namespace lakehouse-rest`。
早期版本把 Namespace 写在多文件里，`kubectl apply -f <目录>` 按文件名排序会让
ConfigMap 排在它前面，也会报同一个错——那种情况下 Namespace 其实建成了，只是靠后。

**命名空间一直 `Terminating`，里面已经空了**
`kubectl get ns lakehouse-rest` 显示 `Terminating` 且 `kubectl -n lakehouse-rest get all`
为空，通常是 finalizer 卡住（残留的 APIService、webhook 或 CRD 未清理干净）：

```bash
kubectl get ns lakehouse-rest -o json | jq '.spec.finalizers'
kubectl get namespace lakehouse-rest -o json \
  | jq '.spec.finalizers = []' \
  | kubectl replace --raw /api/v1/namespaces/lakehouse-rest/finalize -f -
```

强制清 finalizer 前先确认里面真的没有还在用的资源（PV、外部 LoadBalancer 等）。

**apply 报 `cannot unmarshal array into Go struct field ... preStop.exec of type v1.ExecAction`**
`exec` 下少了 `command:` 键。正确形状是
`exec: {command: [sleep, "5"]}`，不是 `exec: [sleep, "5"]`。
`--dry-run=client --validate=false` 看不出这个错，用 `--dry-run=server` 才能提前发现。

**仓库卷挂载或权限准备失败**

检查 `kubectl -n lakehouse-rest describe pvc lakehouse-rest-warehouse`、Pod 事件以及 `prepare-warehouse` 日志。确认存储类可提供 RWX、目标节点具备 NFS 客户端能力，且共享卷允许设置目录权限。

**表在、数据没了**
容器内 warehouse 路径与 `catalog.warehouse` 对不上（见 2.4），或者
`/tmp` 与 `/tmp/paimon-warehouse` 的挂载顺序被写反了（数据写进了 emptyDir）。

**启动失败，报 schema validation 错误**
外部 MySQL 的表结构与 jar 里的实体定义不一致，而此时 Flyway 的迁移没能把差距补上。
分两种情形：

- **报 `Migration checksum mismatch for migration version N`**：有人改了一个已经应用过的
  迁移文件。文件不能改，只能新增版本（见 3.4）。
- **报某列/某表缺失，但迁移日志里没有任何新版本被应用**：`V2__xxx.sql` 没写、没放进
  jar，或者这个库被 `baseline-on-migrate` 标成了比实际更高的版本。先看启动日志里
  `Flyway ... Migrating schema ... to version` 那几行确认应用到了哪一版。
- **存量库第一次升级时**：它会走 `baseline-on-migrate` 被标记为「已在 V1」而**不**重跑
  建表语句。因此「先有旧表、再上 Flyway」的库必须自己确认旧表结构与 V1 一致——
  这是唯一一处 Flyway 帮不上忙的地方。

**ImagePullBackOff，但 `docker images` 里明明有这个镜像**
镜像是本地构建的，节点拉的却不是同一个。单节点集群用 2.2 的 `load` 命令；
多节点集群推仓库。混合架构集群要推多架构镜像。

**从集群外连不上 30818**
先确认 `kubectl -n lakehouse-rest get svc` 里 `nodePort: 30818` 已生效，
再确认节点安全组/防火墙放行该端口；也可以用 2.5 的 `port-forward` 绕开网络问题。
