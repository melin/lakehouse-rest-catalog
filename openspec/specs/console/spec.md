# 控制台导航与管理 Specification

## Purpose

控制台导航与管理的适用范围包括控制台托管与连接自检、目录创建与编辑、三格式目录浏览、授权管理与候选对象、列表自动刷新。

## Requirements

### Requirement: 控制台托管与连接自检

系统 SHALL 托管控制台资源并区分前端路由和静态文件。

#### Scenario: 访问控制台根、前端路由或不存在的静态资源

- **WHEN** 访问控制台根、前端路由或不存在的静态资源
- **THEN** 入口可访问，客户端路由回退至入口，缺失资源返回 404。

#### Scenario: 切换服务地址后检查连接诊断及错误提示

- **WHEN** 切换服务地址后检查连接诊断及错误提示
- **THEN** 诊断反映当前服务地址的可达性。

### Requirement: 目录创建与编辑

系统 SHALL 将目录格式选择限制在新建阶段。

#### Scenario: 加载目录表单并编辑已有目录

- **WHEN** 加载目录表单并编辑已有目录
- **THEN** 选项来自服务端元数据，创建时提交格式，编辑载荷省略 catalogFormat。

### Requirement: 三格式目录浏览

系统 SHALL 根据目录格式选择浏览协议与详情入口。

#### Scenario: 控制台解析 Lance 多段命名空间

- **WHEN** 控制台解析 Lance 多段命名空间
- **THEN** 按层级生成浏览标识。

#### Scenario: 逐格式打开目录、库表和详情，检查入口及请求路径

- **WHEN** 逐格式打开目录、库表和详情，检查入口及请求路径
- **THEN** 各入口解析到所属协议的表详情。

### Requirement: 授权管理与候选对象

系统 SHALL 将授权候选对象限定在所选资源范围。Paimon、Iceberg、Lance 使用各自的库、表和列候选。列选择仅用于单表 SELECT 白名单。

#### Scenario: 为主体装配角色并访问多级命名空间

- **WHEN** 为主体装配角色并访问多级命名空间
- **THEN** 按角色和命名空间匹配授权。

#### Scenario: 三格式逐级选择库表列并核对候选对象

- **WHEN** 三格式逐级选择库表列并核对候选对象
- **THEN** 可选资源与当前目录和层级一致。

### Requirement: 列表自动刷新

系统 SHALL 使自动刷新遵循当前列表的偏好和生命周期。

#### Scenario: 切换列表页并修改自动刷新偏好

- **WHEN** 切换列表页并修改自动刷新偏好
- **THEN** 按列表独立保存偏好，按页面状态决定是否跳过轮询。

#### Scenario: 分页、筛选后模拟响应乱序和页面卸载，检查旧响应与定时器

- **WHEN** 分页、筛选后模拟响应乱序和页面卸载，检查旧响应与定时器
- **THEN** 旧结果不能覆盖新页，离开页面后停止刷新。

## 依据

- [第五批扫描、预览与控制台验收](../../../docs/frs/p1-scan-console-acceptance.md#frs-0090)
- [ConsoleApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java)
- [IndexController.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/IndexController.java)
- [ManagementApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java)
- [verify-console.py](../../../scripts/verify-console.py)
- [CatalogFormView.vue](../../../lakehouse-rest-console/src/views/CatalogFormView.vue)
- [lance.test.mjs](../../../lakehouse-rest-console/tools/lance-tests/lance.test.mjs)
- [BrowseView.vue](../../../lakehouse-rest-console/src/views/BrowseView.vue)
- [IcebergBrowseView.vue](../../../lakehouse-rest-console/src/views/IcebergBrowseView.vue)
- [LanceBrowseView.vue](../../../lakehouse-rest-console/src/views/LanceBrowseView.vue)
- [PermissionManagementTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PermissionManagementTests.java)
- [PermissionsView.vue](../../../lakehouse-rest-console/src/views/PermissionsView.vue)
- [autoRefresh.test.mjs](../../../lakehouse-rest-console/tools/auto-refresh-tests/autoRefresh.test.mjs)
- [autoRefresh.js](../../../lakehouse-rest-console/src/utils/autoRefresh.js)
