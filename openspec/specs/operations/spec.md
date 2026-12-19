# 构建与运行 Specification

## Purpose

构建与运行的适用范围包括JDK 17 与分发包、数据库初始化与升级、生产配置与运行保护、双架构镜像发布、接口文档与兼容检查。

## Requirements

### Requirement: JDK 17 与分发包

系统 SHALL 使用 JDK 17 构建可独立启动的分发包。

#### Scenario: 使用 JDK 17 激活 release profile 构建分发包

- **WHEN** 使用 JDK 17 激活 release profile 构建分发包
- **THEN** 包内提供启动脚本、配置与服务运行依赖，服务可加载控制台。

### Requirement: 数据库初始化与升级

系统 SHALL 为支持的数据库提供初始化和增量迁移路径。

#### Scenario: 加载双库基线并执行预置 V1 到 V2 的升级测试

- **WHEN** 加载双库基线并执行预置 V1 到 V2 的升级测试
- **THEN** 基线资源可从类路径加载并创建预期表，增量脚本可应用。

#### Scenario: 在 H2、真实 MySQL 和 PostgreSQL 分别初装、升级到最新版本并重复启动

- **WHEN** 在 H2、真实 MySQL 和 PostgreSQL 分别初装、升级到最新版本并重复启动
- **THEN** 已应用迁移不重复执行，存量数据可继续查询。

### Requirement: 生产配置与运行保护

系统 SHALL 在生产启动和请求处理阶段执行运行保护。

#### Scenario: 生产配置缺失或登录请求持续失败

- **WHEN** 生产配置缺失或登录请求持续失败
- **THEN** 生产环境校验必需变量，限制登录失败频率，文档开放不解除业务鉴权。

#### Scenario: 核对运行日志级别、文档关闭与其他请求限流范围

- **WHEN** 核对运行日志级别、文档关闭与其他请求限流范围
- **THEN** 运行行为与当前配置开关一致。关闭 springdoc.api-docs.enabled 时，默认一并关闭 Knife4j 与 Swagger UI，文档入口返回 404，控制台仍可加载。

### Requirement: 双架构镜像发布

系统 SHALL 支持使用本地构建脚本手动发布双架构镜像。

#### Scenario: 手动指定 ACR 镜像地址并以 `PUSH=1` 执行构建脚本

- **WHEN** 手动指定 ACR 镜像地址并以 `PUSH=1` 执行构建脚本
- **THEN** 按指定标签发布双架构镜像，回读清单包含 linux/amd64 和 linux/arm64。

### Requirement: 接口文档与兼容检查

系统 SHALL 保持接口文档、已实现路由与未支持清单一致。

#### Scenario: 加载公开文档并检查 Iceberg 和 Lance 协议路由

- **WHEN** 加载公开文档并检查 Iceberg 和 Lance 协议路由
- **THEN** 按组展示端点，未知组返回未找到，业务接口仍鉴权。

#### Scenario: 逐协议对照错误码、未实现操作及 Paimon 和管理端点覆盖

- **WHEN** 逐协议对照错误码、未实现操作及 Paimon 和管理端点覆盖
- **THEN** 按 HTTP 方法与路径核对仓库规格。Paimon Catalog 覆盖 60 项，官方 Management 覆盖 3 项权限操作，未实现的 4 项标签及 3 项策略操作单列。Iceberg 核对能力声明，Lance 核对未支持清单和 406 响应。

## 依据

- [第六批维护与交付环境验收](../../../docs/frs/p1-maintenance-acceptance.md#frs-0162)
- [release.xml](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/assembly/release.xml)
- [server.sh](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/assembly/bin/server.sh)
- [FlywayBaselineTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/FlywayBaselineTests.java)
- [mysql/V1__baseline.sql](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/mysql/V1__baseline.sql)
- [postgresql/V1__baseline.sql](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/postgresql/V1__baseline.sql)
- [ProductionConfigValidatorTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/config/ProductionConfigValidatorTests.java)
- [ConsoleAuthEndpointTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleAuthEndpointTests.java)
- [ApiDocEndpointTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ApiDocEndpointTests.java)
- [ProductionConfigValidator.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/config/ProductionConfigValidator.java)
- [build-image.sh](../../../scripts/build-image.sh)
- [verify-iceberg-endpoints.py](../../../scripts/verify-iceberg-endpoints.py)
- [verify-lance-endpoints.py](../../../scripts/verify-lance-endpoints.py)
- [application.yml](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application.yml)
