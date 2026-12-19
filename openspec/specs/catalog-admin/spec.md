# 目录与主体管理 Specification

## Purpose

目录与主体管理的适用范围包括目录生命周期、目录属性与默认值、主体管理与密钥轮换、角色装配与授权查询。

## Requirements

### Requirement: 目录生命周期

系统 SHALL 保持目录格式不可变，并按删除语义处理下属对象。

#### Scenario: 创建目录后尝试切换格式或删除目录

- **WHEN** 创建目录后尝试切换格式或删除目录
- **THEN** 保留原格式并按依赖关系清理目录对象和授权。

#### Scenario: 逐项提交非法名称、重复前缀和仓库地址，核对拒绝原因

- **WHEN** 逐项提交非法名称、重复前缀和仓库地址，核对拒绝原因
- **THEN** 不合法的目录定义不能落库。

### Requirement: 目录属性与默认值

系统 SHALL 将目录表默认值作为建表时的缺省属性。

#### Scenario: 目录配置 table-default.* 后创建 Paimon 和 Iceberg 表

- **WHEN** 目录配置 table-default.* 后创建 Paimon 和 Iceberg 表
- **THEN** 新表采用目录默认值，显式设置优先。

#### Scenario: 修改默认值后重读存量表并对照新表

- **WHEN** 修改默认值后重读存量表并对照新表
- **THEN** 仅后续新表继承修改后的默认值。

### Requirement: 主体管理与密钥轮换

系统 SHALL 将主体查询与客户端密钥签发分开。管理员可按当前版本停用和恢复其他主体，停用期间拒绝登录、换票和已有令牌认证。

#### Scenario: 管理员创建主体并签发客户端凭据

- **WHEN** 管理员创建主体并签发客户端凭据
- **THEN** 详情隐藏凭据，轮换保留 clientId 并更换密钥。

#### Scenario: 轮换后验证旧密钥失效，单独核对主体停用能力

- **WHEN** 轮换后验证旧密钥失效，单独核对主体停用能力
- **THEN** 原密钥不可继续使用，查询不显示客户端秘密。

### Requirement: 角色装配与授权查询

系统 SHALL 使角色装配和资源授权的变更可查询、可撤销。

#### Scenario: 装配角色并按主体或资源筛选授权

- **WHEN** 装配角色并按主体或资源筛选授权
- **THEN** 可列出匹配授权，撤销后查询反映变更。

## 依据

- [ManagementApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ManagementApiTests.java)
- [ManagementCatalogService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ManagementCatalogService.java)
- [PaimonRestCatalogApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)
- [IcebergRestCatalogApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)
- [PrincipalService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PrincipalService.java)
- [PermissionManagementTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PermissionManagementTests.java)
- [PrincipalRoleService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/PrincipalRoleService.java)
