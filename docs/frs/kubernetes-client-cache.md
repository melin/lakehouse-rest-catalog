# FRS-0025 执行集群客户端缓存验收

2026-12-29，业务代码基线 `4f4802b`。目标为 `172.88.0.153:6443` 的 Kubernetes v1.33.4，验收前 4 个节点均为 Ready。本轮只在新建的 `lc-client-e2e-yakvuv` 命名空间创建两个 ConfigMap、两个 ServiceAccount、两个 Role 和两个 RoleBinding。

JDK 17 测试进程在本机启动隔离的 Spring Boot 应用和 H2，通过 MockMvc 调用管理 API 保存、修改和删除执行集群。Fabric8 8.0.0 通过 TLS 连接远端真实 API Server。应用仅使用两个 30 分钟测试令牌。未修改现有 Catalog、Deployment 或生产执行集群配置，也未部署本地 K8s。

## 结果

[显式启用的真实集群测试](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClientKubernetesLiveTests.java) 使用真实工厂，测试观察器只统计构建调用。下表为单次完整执行的断言。

| 验收项 | 实际结果 |
| --- | --- |
| 并发冷启动 | 12 个工作线程同时借用，均成功读取 marker-a，返回同一客户端实例。 |
| 仅改 Spark 参数 | 提交读取新参数 spark.driver.memory=2g，客户端实例保持不变，累计构建 1 次。 |
| 切换身份 | 保持原 Watch，更新同一 Catalog 的 kubeconfig。12 个并发请求复用新实例读取 marker-b，累计构建 2 次。新身份读取 marker-a 返回 403。 |
| 在途保护 | 新身份生效后，旧租约仍能更新 marker-a。原 Watch 收到匹配本轮随机标记的 MODIFIED 事件。关闭 Watch 后、归还租约前，原 HTTP 客户端仍打开。 |
| 释放与删除 | 首次轮换后再交替轮换 4 次，每次读取目标身份对应的 ConfigMap。5 次轮换和最终删除共验证 6 个底层 HTTP 客户端在归还后 5 秒内报告已关闭。删除后缓存为 0，再借用失败。 |

首次尝试使用 Fabric8 edit 触发 PATCH，受限身份只有 update 权限，API 返回 403。测试改用 update，未扩大 RBAC。已有 26 项执行集群定向回归通过。未复现需修改业务代码的缓存问题。HTTP 客户端关闭状态不等于对系统文件描述符和线程数做过长时间泄漏测试。本轮未覆盖 EKS、AKS，FRS-0130 的状态不变。

两轮完整执行均通过，第二轮额外断言真实构建次数。已按创建时的 UID 核对并删除专用命名空间，删除后再次查询确认不存在。

## 复验条件

仅使用专用测试命名空间。测试需要能修改 marker-a 的 revision 字段，不能指向业务资源。运行前设置以下环境变量。

- `LC_K8S_TEST_SERVER` 为已核对的 HTTPS API 地址，`LC_K8S_TEST_NAMESPACE` 为新建的、以 `lc-client-e2e-` 开头的命名空间。
- 创建 marker-a、marker-b 两个 ConfigMap，data.identity 分别为 a、b。两个身份的 Role 均用 resourceNames 限定单个同名对象。a 对 marker-a 有 get、list、watch、update，b 只能 get marker-b。
- `LC_K8S_TEST_DIR` 指向权限为 0700 的临时目录。ca.pem 为集群 CA，a、b 文件分别存对应身份的短期令牌，文件权限 0600。不要使用管理员 kubeconfig。使用一次性随机密钥初始化 H2 中的配置加密。

```bash
LC_K8S_CLIENT_TEST=true LC_K8S_TEST_KEY="$(openssl rand -base64 32)" \
  bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=ExecutionClientKubernetesLiveTests
```

复验结束后核对命名空间 UID，删除本次专用命名空间并确认已不存在，同时清理临时令牌和测试日志。

## 持续轮换与资源释放

2026-12-29 23:35 至 12-30 00:05（北京时间），基线 `30ed8e7`。在同一远端 Kubernetes v1.33.4 集群创建独立命名空间 `lc-client-soak-bkx3s9`。两个短期身份各自仅能 GET 指定名称的 ConfigMap。测试前后均未修改现存业务资源，结束后按 UID 核对并删除命名空间，再次查询确认不存在。

[压测用例](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClientSoakLiveTests.java) 在本机运行独立 JDK 17 测试 JVM，以内存中的加密配置行代替数据库。使用生产代码计算连接指纹、解密配置、借还客户端，通过真实 Fabric8 和 TLS 请求远端 API Server。此轮模拟其他实例读到新配置的路径，不包含管理 API 写库、真实多实例同步延迟和作业派发。管理 API 轮换及 Watch 验收见上文。

### 负载与断言

- 预热读取 8 次，关闭预热客户端并等待 3 秒。正式窗口持续 1,800 秒，共 1,711 轮，最多每秒一轮，主机忙时不补发。8 个线程中 6 个并发访问同一热点目录，另 2 个循环读取 40 个冷目录。每轮核对热点客户端对象身份、构建增量、读取内容及缓存容量。
- 每 4 轮切换一次热点身份，保留旧租约，在新身份成功读取后用旧租约再读原标记。每 20 轮保留一条冷租约，16 轮后确认其已移出缓存且仍能读取，再归还。
- 正式窗口共 14,200 次成功读取（1,711 × 8 + 427 次旧身份读取 + 85 次淘汰后读取），零断言失败。正式构建 3,850 个客户端，含 428 个热点和 3,422 个冷客户端。冷目录超过可用的 31 个槽位，按冷启动和每轮实际构建数推算发生 3,391 次 LRU 淘汰。85 次跨淘汰借用均通过。

### 资源观察

[原始 JVM 采样](kubernetes-client-soak.csv) 共 67 条。读取与构建累计值含预热。负载期间约每 30 秒采样，关闭工厂后每 5 秒采样。drain 的 sec 从关闭时重新计时，峰值为采样峰值。每次采样剔除底层 HTTP 已关闭的客户端，仅保留未确认关闭的对象继续检查。

| 阶段 | 缓存条目 | HTTP 未关闭 | JVM 活线程 | Vert.x 线程 | 打开文件描述符 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 预热后 | 0 | 0 | 12 | 0 | 332 |
| 第 3 分钟后 53 个负载样本 | 32 | 32 | 152–161 | 101–102 | 1,233–1,260 |
| 第 1,800 秒 | 32 | 32 | 153 | 102 | 1,233 |
| 停载并关闭后 5 秒 | 0 | 0 | 11 | 0 | 332 |
| 关闭后 30 秒 | 0 | 0 | 10 | 0 | 332 |

全程采样峰值为 165 个 JVM 活线程、1,260 个文件描述符。另以 lsof 限定测试 JVM 和目标 172.88.0.153:6443，负载第 3 分钟后的 106 个 TCP 样本中有 35–44 个 ESTABLISHED 连接，停载后连续采样为 0。未记录客户端关闭异常。现有执行集群定向回归 26 项及本轮独立压测 1 项通过。

本窗口内未观察到持续泄漏，未修改生产代码。满缓存的常驻资源开销仍较高，本机文件描述符采样峰值超过 1,024。部署前应结合目标 JVM 的实际限制和其他工作负载核对余量。此结果不能推断不同操作系统、CPU 数或长期生产负载的资源上限。

### 复验方式

沿用上文的临时 CA、身份文件、API 地址和命名空间变量，使用新的专用命名空间。两个身份各仅需 get 自己的 marker，令牌寿命应覆盖编译、预热、正式窗口及释放观察。仅在 Unix JVM 上显式启用。测试输出 SOAK 行供归档，TCP 数需独立采样。

```bash
LC_K8S_CLIENT_SOAK=true LC_K8S_SOAK_SECONDS=1800 LC_K8S_TEST_KEY="$(openssl rand -base64 32)" \
  JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=4 -XX:TieredStopAtLevel=1 -Xmx1800m" \
  bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=ExecutionClientSoakLiveTests
```

## 容量与空闲回收

FRS-0025、FRS-0142。本轮沿用上文 ExecutionClientKubernetesLiveTests 的环境变量和隔离方式。
JDK 17 本地 Spring Boot 测试上下文使用 H2，Fabric8 直连 172.88.0.153:6443（Kubernetes v1.33.4）。
独立命名空间 `lc-client-e2e-s6nnes` 的两个短期身份分别只能操作各自的标记 ConfigMap。
测试覆盖自建集群，未在集群部署 Catalog 服务，未复验 EKS、AKS 或重复上轮 30 分钟压测。

测试覆盖 12 路并发复用、切换身份时原 Watch 收到更新、删除配置后拒绝借用。
随后用同一份解析结果和三个独立缓存键，验证启动参数 `max-entries=2`、`idle-timeout=3s`。

| 检查点 | 断言 |
| --- | --- |
| 第三个键借出 | capacity=2，cached=2，open=3，leases=2，容量淘汰一次 |
| 后台扫描 | 无借用的客户端 HTTP 已关闭，保留的客户端和被淘汰但尚未归还的客户端仍能读取 marker-b |
| 归还并停载 | 旧客户端关闭，其余条目自动过期。空闲淘汰两次，cached、leases、open 均为零 |

通过带独立令牌的 MockMvc 请求抓取 Prometheus 文本，核对上述计数、进程资源指标和标签边界。
ExecutionClientFactoryTests 用手动时钟验证最后一次归还、超时边界和再次借用，模拟构建与关闭失败。

最终结果为远端集群实测 1 项通过，执行集群、指标和架构定向回归 40 项通过，均无跳过。
已核对命名空间 UID，删除后再次查询确认为空。这里的归零仅指客户端和借用计数，
进程线程数和文件描述符检查覆盖指标可见性。

```bash
bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=QualityAlertMetricsTests,LayerArchitectureTests,GovernanceArchitectureTests,CatalogMetricsTests,ExecutionClientFactoryTests,ExecutionClusterApiTests,ExecutionClientRotationTests,ExecutionCatalogAuthTests,ExecutionClusterProbeServiceTests
```

## 三组并发压测对照

2026-12-30，FRS-0025、FRS-0142，服务端基线 `23ffad4`。[202 条采样](kubernetes-client-cache-comparison.csv)来自三组各 1,800 秒的并行测试，均通过，未跳过。保留上轮样本单独存放，两次的访问顺序不同。

同一台机器运行三个独立 JDK 17 JVM，分别使用独立工作目录，每个 JVM 设置 4 个可见处理器、堆上限 1,300 MiB。只替换配置行来源，使用真实的凭据解密、客户端工厂和 Fabric8 HTTPS 请求。目标为 172.88.0.153:6443，Kubernetes v1.33.4。命名空间 `lc-client-soak-cfkr6v` 中两个短期身份各自只允许 get 指定的标记 ConfigMap。已按 UID 核对并删除命名空间，复查为空。未在集群部署服务或修改现有工作负载。

每组每秒最多一轮，繁忙时不补发。每轮 6 个并发请求复用一个热点目录，另 2 个读冷目录。40 个冷目录分成两组，每组连续扫描两遍再切换，同一冷目录在组内约隔 10 轮复用。每 4 轮切换热点身份，持旧租约验证原身份仍可读。每 40 轮额外持有冷目录租约至第 36 轮后读取再归还。600 秒组要求该键已被 LRU 移出，4 秒组验证跨多次空闲扫描仍可读。

| 容量 / 空闲秒数 | 轮数 | 成功读取 | 命中 / 未命中 | 命中率 | 容量 / 空闲淘汰 | 轮换后旧身份读取 / 持有冷租约读取 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 / 600 | 1,628 | 13,470 | 11,428 / 2,043 | 84.83% | 1,605 / 0 | 406 / 40 |
| 8 / 600 | 1,594 | 13,189 | 9,603 / 3,587 | 72.81% | 3,181 / 0 | 398 / 39 |
| 32 / 4 | 1,600 | 13,239 | 9,713 / 3,526 | 73.37% | 0 / 3,115 | 399 / 40 |

计数取 end 减 warm，排除 8 次预热读取。命中率为 hits / (hits + misses)，包含等待同代构建和额外借用。前两组各有一次持有至终场的借用未执行额外读取，结束后已归还。命中和淘汰来自工厂绑定的 Micrometer 注册表。每组构建次数与 misses 一致，构建和关闭异常均为零。

| 容量 / 空闲秒数 | JVM 活线程中位 / 峰值 | Vert.x 线程中位 / 峰值 | 文件描述符中位 / 峰值 |
| --- | ---: | ---: | ---: |
| 32 / 600 | 175.5 / 192 | 123 / 138 | 1,233 / 1,288 |
| 8 / 600 | 62 / 74 | 33 / 43 | 589 / 622 |
| 32 / 4 | 85.5 / 113 | 50.5 / 72 | 700 / 897 |

约每 30 秒采样。中位数使用从第 60 秒起的 load 和 end，峰值使用全部 load 和 end，只代表采样点。open 是测试侧检查 HTTP 关闭状态后的计数，live 是稍后读取的工厂计数，cached 仅统计仍可借出的条目。后台先移出再逐个关闭，采样无全局锁。4 秒组第 1,722 秒出现 cached=9、open=17、live=14，下一采样三者均为 16。保留该样本，不以单次差异判定泄漏。

- 4 秒组停载 11 秒时工厂仍在运行，剩余 12 项均自动回收，空闲淘汰累计 3,127。600 秒组直接执行关闭，未等待自然超时。
- 三组关闭后第 5 秒至第 30 秒的六次采样中，cached、open、live、leases 和 Vert.x 线程均为零。第 30 秒 JVM 活线程为 10，文件描述符为 332，预热分别为 13 和 332。
- 本负载下，容量降至 8 将描述符中位数降低约 52%，命中率下降 12.02 个百分点。4 秒短于冷目录复用间隔，命中率也明显下降。若资源紧张可优先按活跃目录数调整容量，保留足够的复用时间。三组共享主机和 API Server，不能据此推算独占吞吐或长期生产上限。未发现需要修改生产代码的故障。

复现沿用上文压测环境变量，使用两份只读令牌。每个独立工作目录运行一次，另两组将容量和空闲秒数分别改为 8 / 600 和 32 / 4。

```bash
LC_K8S_CLIENT_SOAK=true LC_K8S_COMPARE=true LC_K8S_SOAK_SECONDS=1800 \
  LC_K8S_CAPACITY=32 LC_K8S_IDLE_SECONDS=600 LC_K8S_TEST_KEY="$(openssl rand -base64 32)" \
  JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=4 -XX:TieredStopAtLevel=1 -Xmx1300m" \
  bash scripts/test-server.sh -Dsurefire.failIfNoSpecifiedTests=false -Dtest=ExecutionClientSoakLiveTests
```
