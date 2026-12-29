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
