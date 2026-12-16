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

系统 SHALL 检查实体版本，允许独立解析 kubeconfig。

#### Scenario: 提交过期实体版本

- **WHEN** 提交过期实体版本
- **THEN** 拒绝覆盖新配置。

#### Scenario: 只请求解析多上下文配置

- **WHEN** 只请求解析多上下文配置
- **THEN** 返回各上下文解析结果且不保存集群配置。

## 依据

- [技术文档](../../../docs/catalog-execution-cluster-design.md)
- 实现 · [ExecutionClusterService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/exec/ExecutionClusterService.java)、[ExecutionClusterController](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ExecutionClusterController.java)
- 回归 · [ExecutionClusterApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ExecutionClusterApiTests.java)
