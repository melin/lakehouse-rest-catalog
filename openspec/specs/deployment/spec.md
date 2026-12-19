# Kubernetes部署 Specification

## Purpose

Kubernetes部署的适用范围包括共享仓库持久化、滚动升级与服务探针。以仓库中的 Kubernetes 清单为基准，分别核对应用滚动更新和 Longhorn 仓库卷的生命周期。

## Requirements

### Requirement: 共享仓库持久化

系统 SHALL 将仓库数据保存在独立于应用生命周期的共享卷中。

#### Scenario: 加载部署和独立仓库 PVC 清单

- **WHEN** 加载部署和独立仓库 PVC 清单
- **THEN** 仓库卷引用独立 PVC，禁止 hostPath。

#### Scenario: 检查 Longhorn RWX 与原路径、迁移前状态、跨节点读写和卸载后的卷保留

- **WHEN** 检查 Longhorn RWX 与原路径、迁移前状态、跨节点读写和卸载后的卷保留
- **THEN** 卷可跨节点挂载，卸载应用后保留已有数据。

### Requirement: 滚动升级与服务探针

系统 SHALL 根据服务探针和就绪状态控制升级期间的流量。

#### Scenario: 加载 Deployment 与 Service 配置

- **WHEN** 加载 Deployment 与 Service 配置
- **THEN** 探针端口匹配容器，Service 选择目标 Pod。

#### Scenario: 实际滚动升级时记录新旧 Pod 时序及鉴权下 NodePort 和控制台响应

- **WHEN** 实际滚动升级时记录新旧 Pod 时序及鉴权下 NodePort 和控制台响应
- **THEN** 新副本就绪后切换流量，公开入口和受保护接口遵循认证配置。

## 依据

- [第六批维护与交付环境验收](../../../docs/frs/p1-maintenance-acceptance.md#frs-0166)
- [verify-k8s-manifests.py](../../../scripts/verify-k8s-manifests.py)
- [warehouse-pvc.yaml](../../../deploy/kubernetes/warehouse-pvc.yaml)
- [lakehouse-rest.yaml](../../../deploy/kubernetes/lakehouse-rest.yaml)
