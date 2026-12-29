# 执行集群 Specification

## Purpose

管理每个 Catalog 的执行集群和敏感连接配置。覆盖配置读取、并发更新和 kubeconfig 解析。配置通过校验后，集群连通性和实际作业提交仍需单独验证。

## Requirements

### Requirement: 配置读写

系统 SHALL 按目录隔离集群配置并隐藏凭据。

#### Scenario: 首次读取尚未配置集群的目录

- **WHEN** 首次读取尚未配置集群的目录
- **THEN** 返回执行集群资源不存在的 404。

#### Scenario: 更新自建集群时省略 kubeconfig

- **WHEN** 更新自建集群时省略 kubeconfig
- **THEN** 沿用已保存的配置，读取响应不回显原文。

### Requirement: 并发与解析

系统 SHALL 检查实体版本，允许独立解析 kubeconfig。每个实例 SHALL 按 Catalog 和连接指纹复用 KubernetesClient，连接轮换时保证在途请求可继续使用原客户端。

#### Scenario: 提交过期实体版本

- **WHEN** 提交过期实体版本
- **THEN** 拒绝覆盖新配置。

#### Scenario: 只请求解析多上下文配置

- **WHEN** 只请求解析多上下文配置
- **THEN** 返回各上下文解析结果且不保存集群配置。

#### Scenario: 并发借用与作业参数变更

- **WHEN** 同一目录并发请求同一连接，或仅修改 Spark 参数、镜像、批次策略和执行器 Catalog 令牌
- **THEN** 同代客户端只构建一次，其他目录可独立构建。提交读取当前作业参数，命中时无需解密连接凭据，查询和取消无需解密作业令牌。

#### Scenario: 连接轮换及在途请求保护

- **WHEN** 保存新的连接配置、停用或删除集群，或客户端被淘汰
- **THEN** 提交后移除旧缓存，回滚保留原客户端。其他实例下一次读取新配置时按指纹切换。新配置构建失败不得回退到旧身份。已借出的客户端在最后一个使用者释放后关闭。过期探活不得覆盖新配置的验证状态。

#### Scenario: 客户端容量与空闲回收

- **WHEN** 启动时设置缓存容量和空闲超时，随后借用多个目录的客户端
- **THEN** 只允许正容量和至少 1ms 的超时，默认每实例 32 项、10 分钟。超限按 LRU 移出，最后一次归还后才开始计算空闲时间。过期条目不得再次借出，无流量时也须定期释放，在途请求不受影响。

### Requirement: 集群类型与探活

系统 SHALL 根据执行集群类型校验连接配置。

#### Scenario: 录入自建 Kubernetes、EKS、AKS 或未知类型

- **WHEN** 录入自建 Kubernetes、EKS、AKS 或未知类型
- **THEN** 按类型验证配置并解析上下文，拒绝未知类型。

#### Scenario: 分别连接三类集群，核实认证、探活失败及界面反馈

- **WHEN** 分别连接三类集群，核实认证、探活失败及界面反馈
- **THEN** 分别返回对应集群的探活结果与失败阶段。启用数据面认证时，探活应单独校验执行器 Catalog 令牌，缺失或失效时在凭据阶段失败，不回显令牌。Job 准入预演只验证提交请求，不能据此认定 Pod 已创建、镜像可拉取或数据面令牌有效。缺少 imagePullSecrets 时不得仅凭域名断言仓库私有。

### Requirement: 扫描策略与参数控制

系统 SHALL 限制扫描策略参数和可传入的 Spark 配置。

#### Scenario: 更新扫描策略和 Spark 参数后查询目录列表

- **WHEN** 更新扫描策略和 Spark 参数后查询目录列表
- **THEN** 校验策略参数，过滤非白名单键，区分省略与显式清空，返回执行摘要。控制台按表优化和敏感识别分标签编辑 Spark 参数，切换保留各自草稿。区分键、值、注释和白名单外的键，默认示例不写入表单。

#### Scenario: 逐项复核并发和超时上下限

- **WHEN** 逐项复核并发和超时上下限
- **THEN** 拒绝超出允许范围的调度参数。

## 依据

- [自建 Kubernetes 优化任务实测](../../../docs/frs/k8s-optimizer-acceptance.md)

- [第六批维护与交付环境验收](../../../docs/frs/p1-maintenance-acceptance.md#frs-0130)
- [技术文档](../../../docs/catalog-execution-cluster-design.md)
- 实现 · [ExecutionClusterService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClusterService.java)、[ExecutionClusterController](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ExecutionClusterController.java)
- 回归 · [ExecutionClusterApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java)
