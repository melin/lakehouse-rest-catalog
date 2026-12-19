# 目录详情 Specification

## Purpose

目录详情的适用范围包括目录配置及并发编辑、只读仓库文件浏览。适用于具有相应目录权限的操作者。文件浏览还受仓库根路径、筛选条件和条数限制。

## Requirements

### Requirement: 目录配置及并发编辑

系统 SHALL 阻止过期编辑覆盖最新目录配置。

#### Scenario: 更新已有目录配置时提交旧版本

- **WHEN** 更新已有目录配置时提交旧版本
- **THEN** 检测并发版本冲突。

#### Scenario: 在两个浏览器会话检查概览、存储和默认属性编辑冲突

- **WHEN** 在两个浏览器会话检查概览、存储和默认属性编辑冲突
- **THEN** 后提交的过期版本不能覆盖先前修改。

### Requirement: 只读仓库文件浏览

系统 SHALL 将只读文件浏览限制在获准访问的仓库范围。

#### Scenario: 从仓库根下钻、按名称筛选或指定非法路径

- **WHEN** 从仓库根下钻、按名称筛选或指定非法路径
- **THEN** 过滤先于条数限制，越界访问被拒绝。

#### Scenario: 核实有无续页入口并以未授权主体验证拒绝

- **WHEN** 核实有无续页入口并以未授权主体验证拒绝
- **THEN** 仓库列表、续页和单文件下载只允许经过认证的服务管理员。每次请求重新判定，普通用户和未验证的调试身份无权访问。控制台按服务端能力显示入口，下载仍受数据策略约束。

## 依据

- [第五批扫描、预览与控制台验收](../../../docs/frs/p1-scan-console-acceptance.md#frs-0095)
- [ManagementApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java)
- [CatalogDetailView.vue](../../../lakehouse-rest-console/src/views/CatalogDetailView.vue)
- [CatalogFileEndpointTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogFileEndpointTests.java)
- [CatalogFileBrowserTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogFileBrowserTests.java)
- [CatalogFileService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogFileService.java)
