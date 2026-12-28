# Iceberg目录协议 Specification

## Purpose

Iceberg目录协议的适用范围包括协议发现和命名空间、表注册与卸载、元数据与提交要求、多表事务、视图与函数投影、分区与统计展示。

## Requirements

### Requirement: 协议发现和命名空间

系统 SHALL 声明实际支持的 Iceberg 端点并保持命名空间层级。

#### Scenario: 发现协议端点并使用两种分隔符管理多层命名空间

- **WHEN** 发现协议端点并使用两种分隔符管理多层命名空间
- **THEN** 声明与已实现端点一致，层级可往返，非空命名空间拒绝删除。

#### Scenario: 命名空间位置继承与稳定性

- **WHEN** 创建含自定义 location 的命名空间并在其中创建表和视图
- **THEN** 未指定位置的对象继承该根，拒绝改变有效根的属性删除与更新，其他属性仍可修改。

### Requirement: 表注册与卸载

系统 SHALL 将已有表的目录登记与物理文件生命周期分离。

#### Scenario: 注册已有元数据并卸载，另尝试越界位置

- **WHEN** 注册已有元数据并卸载，另尝试越界位置
- **THEN** 只变更目录条目并保留文件，拒绝越界位置。

#### Scenario: 托管表延迟清理与位置复用

- **WHEN** 请求清理托管表，事务回滚、任务未完成或重复派发
- **THEN** 回滚保留表和文件，提交后清理任务独立于事件开关，完成前保留位置，完成后不得删除新表。

### Requirement: 元数据与提交要求

系统 SHALL 先检查提交要求再更新当前元数据。

#### Scenario: 带提交条件更新表并加载元数据

- **WHEN** 带提交条件更新表并加载元数据
- **THEN** 执行条件检查，拒绝不满足的更新，快照记录反映提交摘要。

#### Scenario: 按引用加载带有历史统计的元数据

- **WHEN** 请求 snapshots=refs 且历史和当前快照都有普通统计与分区统计
- **THEN** 仅返回引用快照及对应两类统计，不修改文件位置、日志和完整元数据。

#### Scenario: 确认提交结果与重试

- **WHEN** 提交响应丢失或客户端在回执保留期内重发相同 Idempotency-Key
- **THEN** 以同事务回执确认结果，不重复写入，变更请求内容或重建目标后拒绝复用，结果无法确认时明确报告未知。

#### Scenario: 断连后同键竞争的回执归属

- **WHEN** 数据库在提交前断开或确认丢失，另一事务在原请求回读前持久化同键回执
- **THEN** 仅本次事务的回执可以确认内存结果。其他回执必须校验请求摘要与目标身份，同键不同内容返回 409。无法确认时返回 503，重发相同请求不得重复提交。

#### Scenario: 校验快照和统计文件引用

- **WHEN** 登记表或提交单表、多表事务时直接引用的清单列表、统计文件、分区统计文件或历史元数据不在所属表根下
- **THEN** 拒绝操作且不推进元数据指针。服务端预览在打开清单和数据文件前再次限制文件位置。

### Requirement: 多表事务

系统 SHALL 对一次多表事务提供原子可见性。提交回执与全部表更新同事务持久化，重试时重新核对逐表授权与表身份。

#### Scenario: 事务同时修改多表且其中一张表条件不满足

- **WHEN** 事务同时修改多表且其中一张表条件不满足
- **THEN** 所有表均保留原状态，条件全部满足时一起可见。

### Requirement: 视图与函数投影

系统 SHALL 区分可管理的视图和只读的函数投影。视图注册须校验元数据文件与文档根目录，提交改址后仅写入已授权的新位置。

#### Scenario: 管理视图并读取已有函数

- **WHEN** 管理视图并读取已有函数
- **THEN** 可管理视图定义，按 Iceberg 结构投影函数。

#### Scenario: 核对函数只读边界和未支持操作的响应

- **WHEN** 核对函数只读边界和未支持操作的响应
- **THEN** 仅提供函数列举和加载。在已有函数的单对象路径上 POST 和 DELETE 返回 405，原函数 UUID 保持不变。

### Requirement: 分区与统计展示

系统 SHALL 按所选快照中的文件生成分区统计。

#### Scenario: 按分区汇总当前快照中的数据文件

- **WHEN** 按分区汇总当前快照中的数据文件
- **THEN** 按分区返回文件数、字节数和记录数，处理空文件集合。

#### Scenario: 切换真实快照并对照控制台与元数据统计

- **WHEN** 切换真实快照并对照控制台与元数据统计
- **THEN** 统计与选定快照的实际文件一致。

## 依据

- [第三批真实表读写与血缘验收](../../../docs/frs/p1-warehouse-acceptance.md#frs-0053)
- [IcebergRestCatalogApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergRestCatalogApiTests.java)
- [IcebergNamespaceService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergNamespaceService.java)
- [IcebergTableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergTableService.java)
- [IcebergViewService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergViewService.java)
- [IcebergFunctionService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergFunctionService.java)
- [IcebergPartitionsTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPartitionsTests.java)
- [IcebergPartitions.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/preview/IcebergPartitions.java)
