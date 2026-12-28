# Paimon目录协议 Specification

## Purpose

Paimon目录协议的适用范围包括配置发现与数据库管理、表类型与位置、表结构与快照提交、分区与统计、分支与快照标签、消费者进度、视图与函数、实验性语义视图。

## Requirements

### Requirement: 配置发现与数据库管理

系统 SHALL 根据 warehouse 返回连接前缀并限定数据库操作范围。

#### Scenario: 客户端发现目录后修改库属性并删除库

- **WHEN** 客户端发现目录后修改库属性并删除库
- **THEN** 返回前缀，区分更新、删除和缺失的键，级联清理库内对象。

#### Scenario: 跨页列库并核对边界及目录隔离

- **WHEN** 跨页列库并核对边界及目录隔离
- **THEN** 分页结果无遗漏且仅含当前目录的数据库。

### Requirement: 表类型与位置

系统 SHALL 在 Paimon 目录内按表类型解释数据位置。

#### Scenario: 在 Paimon 目录创建非原生表并指定路径

- **WHEN** 在 Paimon 目录创建非原生表并指定路径
- **THEN** 保留表类型与客户端指定的位置。

#### Scenario: 逐类对照托管路径、外部路径和越界拒绝结果

- **WHEN** 逐类对照托管路径、外部路径和越界拒绝结果
- **THEN** 按表类型选择托管或指定位置并执行允许位置检查。

#### Scenario: 继承 Paimon 数据库自定义根

- **WHEN** 数据库设置 location 后新建托管表并尝试移除该属性
- **THEN** 新表位于自定义根下，拒绝通过修改属性迁移数据库。

### Requirement: 表结构与快照提交

系统 SHALL 使结构和快照的已提交版本可重新加载。禁止通过 Schema 选项变更物理路径。快照提交支持 Idempotency-Key，启用托管表删除时与目录变更同事务登记清理任务，外部表不清理。

#### Scenario: 变更结构、回滚并提交快照

- **WHEN** 变更结构、回滚并提交快照
- **THEN** 追加新的 schema 文件并写入快照及最新指针。

#### Scenario: 并发提交冲突后重新加载结构和快照

- **WHEN** 并发提交冲突后重新加载结构和快照
- **THEN** 两个提交携带相同的非空基础快照 UUID 并竞争更新同一表时，只有一个成功，另一个返回 `success=false`。重新加载保留胜出快照及已提交结构。

#### Scenario: 拒绝非文件名形式的快照引用

- **WHEN** 快照的清单、索引或统计引用包含路径、编码歧义或控制字符
- **THEN** 提交失败，原快照保持不变，同一快照号仍可提交合法文件名。

### Requirement: 分区与统计

系统 SHALL 在分区变更后更新文件及记录统计。

#### Scenario: 连续提交分区与文件变更

- **WHEN** 连续提交分区与文件变更
- **THEN** 分区和快照统计按变更累积。

#### Scenario: 带分区过滤条件查询并对照实际命中集合

- **WHEN** 带分区过滤条件查询并对照实际命中集合
- **THEN** 服务端对 Paimon 2.1 直接引用分区键的谓词按键序、名称和类型求值。等值、范围、空值及 AND/OR 组合与名称模式取交集，再分页返回命中分区及对应统计。省略或留空谓词时仅应用名称模式。非法 JSON、错误字段、类型不符或不支持的表达式返回 400。

### Requirement: 分支与快照标签

系统 SHALL 分别管理分支、快照标签和治理标签。

#### Scenario: 对已有快照创建标签及分支

- **WHEN** 对已有快照创建标签及分支
- **THEN** 按表返回对应的快照引用和分支名。

#### Scenario: 删除分支和快照标签，核对治理标签独立保留

- **WHEN** 删除分支和快照标签，核对治理标签独立保留
- **THEN** 删除引用不改变治理标签。

### Requirement: 消费者进度

系统 SHALL 按表和消费者标识维护消费进度。

#### Scenario: 登记、列举并删除消费者

- **WHEN** 登记、列举并删除消费者
- **THEN** 可列出已登记消费者并在删除后移出列表。

#### Scenario: 交替推进两个消费者的位置并验证相互隔离

- **WHEN** 交替推进两个消费者的位置并验证相互隔离
- **THEN** 各消费者仅返回自己的进度。

### Requirement: 视图与函数

系统 SHALL 支持视图方言查询更新、视图改名和删除，支持函数定义增改删和函数删除。当前 Paimon REST 契约不提供函数改名。

#### Scenario: 在库内定义视图和函数

- **WHEN** 在库内定义视图和函数
- **THEN** 可经相应资源接口查询已登记对象。

#### Scenario: 更新视图方言并改名，替换函数定义，删除两类对象后重复请求

- **WHEN** 更新视图方言并改名，替换函数定义，删除两类对象后重复请求
- **THEN** 视图新名可读、旧名返回 404。函数保留原名并反映新定义。重复创建函数返回 409，删除后重复删除视图或函数返回 404。

### Requirement: 实验性语义视图

系统 SHALL 将实验性语义视图作为有大小限制的带格式定义保存。

#### Scenario: 重复写入语义视图或提交过大内容

- **WHEN** 重复写入语义视图或提交过大内容
- **THEN** 按名称更新 format 和 content，拒绝超限正文，接口只保存定义。

#### Scenario: 分别提交空格式、空内容和空白字符串

- **WHEN** 分别提交空格式、空内容和空白字符串
- **THEN** 无效定义不覆盖已保存的内容。

## 依据

- [PaimonRestCatalogApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/PaimonRestCatalogApiTests.java)
- [DatabaseService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/DatabaseService.java)
- [TableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/TableService.java)
- [TableMetadataMaterializationTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TableMetadataMaterializationTests.java)
- [PartitionService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/PartitionService.java)
- [BranchService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/BranchService.java)
- [ConsumerService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/ConsumerService.java)
- [ViewService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/ViewService.java)
- [FunctionService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/FunctionService.java)
- [SemanticViewService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/SemanticViewService.java)
