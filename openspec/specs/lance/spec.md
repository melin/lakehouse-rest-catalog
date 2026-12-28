# Lance目录协议 Specification

## Purpose

Lance目录协议的适用范围包括命名空间与标识符、表声明与客户端建表、版本与清单、表标签与版本引用、协议能力声明。

## Requirements

### Requirement: 命名空间与标识符

系统 SHALL 在 Lance 路由中校验目录、命名空间和表标识的层级。

#### Scenario: 通过数组或拼接标识访问命名空间

- **WHEN** 通过数组或拼接标识访问命名空间
- **THEN** 按层级解析标识，限制跨目录改名，错误使用 Lance 响应结构。

### Requirement: 表声明与客户端建表

系统 SHALL 区分预分配位置和已具备可读清单的数据集。声明、覆盖和登记数据集时检查位置归属与其他对象的目录冲突。

#### Scenario: 分别在声明后和写出清单后请求详细描述

- **WHEN** 分别在声明后和写出清单后请求详细描述
- **THEN** 声明返回位置，未落盘时拒绝详细描述，落盘后读取最新清单。

#### Scenario: 用原生客户端完成建表和数据重读

- **WHEN** 用原生客户端完成建表和数据重读
- **THEN** 详细描述与已写出的数据集一致。

#### Scenario: 继承 Lance 命名空间位置

- **WHEN** 在指定 location 的命名空间中声明数据集并尝试覆盖命名空间属性
- **THEN** 未指定位置的数据集继承该根及 .lance 后缀，拒绝覆盖导致的根变更。

### Requirement: 版本与清单

系统 SHALL 按 Lance 版本定位清单并报告读取异常。

#### Scenario: 列举并定位指定版本或读取不可解析的清单

- **WHEN** 列举并定位指定版本或读取不可解析的清单
- **THEN** 可按顺序列举版本，缺失或损坏时明确报错，删除记录保留文件。

#### Scenario: 清单归属与建版重试

- **WHEN** 用相同幂等键重试单版本登记，或提交表目录外的清单
- **THEN** 相同请求返回已确认结果，表外清单在读取前被拒绝，无键的重复版本仍按原协议冲突。

### Requirement: 表标签与版本引用

系统 SHALL 读取客户端维护的标签及版本引用，拒绝服务端写标签。

#### Scenario: 分页查询客户端写入的标签并请求标签写操作

- **WHEN** 分页查询客户端写入的标签并请求标签写操作
- **THEN** REST 提供标签列表与版本查询，创建、移动和删除请求均返回 HTTP 406、Lance code 0。

#### Scenario: 通过客户端创建、更新和删除标签后重查版本，服务端写接口当前不支持

- **WHEN** 通过客户端创建、更新和删除标签后重查版本，服务端写接口当前不支持
- **THEN** 原生客户端在数据集上创建和移动标签后，REST 列表和版本查询均反映对应版本。删除后标签从列表消失，按名查询返回 404。

### Requirement: 协议能力声明

系统 SHALL 为未实现的 Lance 操作返回明确的协议错误。

#### Scenario: 请求预留的数据操作或批量版本创建

- **WHEN** 请求预留的数据操作或批量版本创建
- **THEN** 返回 HTTP 406，数据读写由客户端执行。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0055)
- [LanceIdParsingTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceIdParsingTests.java)
- [LanceRestCatalogApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceRestCatalogApiTests.java)
- [LanceNamespaceService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceNamespaceService.java)
- [LanceVersionApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceVersionApiTests.java)
- [LanceTableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- [LanceManifestReaderTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceManifestReaderTests.java)
- [LanceVersionService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceVersionService.java)
- [LanceTagApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/lance/LanceTagApiTests.java)
- [LanceTagService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTagService.java)
- [LanceUnsupportedController.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/web/LanceUnsupportedController.java)
