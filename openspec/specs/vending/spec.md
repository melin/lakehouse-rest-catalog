# 存储票据与协议委派 Specification

## Purpose

存储票据与协议委派的适用范围包括存储提供方与降权、服务内部取票、引擎取票与刷新、受保护表真实对象存储验收、云存储兼容矩阵。

## Requirements

### Requirement: 存储提供方与降权

系统 SHALL 按存储后端能力限定票据作用域、动作与时长。S3 和 OSS 的列举条件按桶分别绑定目录前缀，受限请求不得绕开目录策略。

#### Scenario: 为不同后端构造只读或读写请求

- **WHEN** 为不同后端构造只读或读写请求
- **THEN** 按提供方生成范围和读写动作，限制票据时长，Azure Blob 的容器范围单独处理。

#### Scenario: 逐后端对照真实生效路径、动作及到期时间

- **WHEN** 逐后端对照真实生效路径、动作及到期时间
- **THEN** 实际权限与该后端声明的范围和期限一致。

### Requirement: 服务内部取票

系统 SHALL 隔离服务内部目录票据与用户表票据。

#### Scenario: 服务内部按目录请求访问票据

- **WHEN** 服务内部按目录请求访问票据
- **THEN** 按允许位置确定范围，无可用范围时不签发目录票据，目录与表缓存隔离。

### Requirement: 引擎取票与刷新

系统 SHALL 遵循三种协议各自的取票触发条件。每次请求都必须按当前主体和表策略重新授权。签发失败时不得回退到静态密钥或返回过期票，STS 会话必须包含完整密钥、会话令牌和未来的到期时间。

#### Scenario: 三种协议请求下发存储选项

- **WHEN** 三种协议请求下发存储选项
- **THEN** Paimon 按权限取票，Iceberg 依赖委派请求，Lance 普通描述不携带凭据。Lance describe 兼容查询参数和 JSON 请求体中的 `vend_credentials`，仅显式为真时可下发。标志冲突或请求体表标识与路径不一致时返回 400。

#### Scenario: 分别通过引擎验证临期刷新与独立取票接口

- **WHEN** 分别通过引擎验证临期刷新与独立取票接口
- **THEN** Spark 3.5 和 4.1 中，Paimon 通过表级 `token` 临期重取，Iceberg 短票委派提供独立 `credentials` 端点，长期凭据不宣告刷新。两者复用原表的 FileIO 在首票到期前换票并在到期后继续读取。Lance 由调用方再次显式 describe 取票并使用新票读取，不承诺长作业自动续期。撤销 `USE_CREDENTIAL` 后再次取票返回 403。

#### Scenario: OBS 委托和 COS CAM 的引擎任务跨期访问

- **WHEN** Spark 或 Flink 的 Paimon、Iceberg 任务配置了会话插件并复用表级 FileIO
- **THEN** 目录和表级票保留真实到期毫秒值。任务在临期访问时自动取票，按会话隔离 Hadoop 文件系统。取票被拒不得继续使用旧票或环境密钥，恢复后可重试。首票到期后新开的流可继续读取和写入授权路径。
- **AND** Paimon 客户端初始化期间若首票过期，关闭该客户端后仅允许按原表、原区域重新授权一次。拒签或重取失败时不得继续访问。
- **AND** Iceberg 在原流内续签、重新打开文件及反序列化后换票时均应保持原表前缀和原 OBS 端点或 COS 区域。区域不符时须在创建客户端前拒绝，原区域恢复后可重试。
- **AND** 分开记录引擎回环测试和真实委托结果。真实验收须由专用 OBS 委托和 COS CAM 角色签发，在各自授权路径验证跨期读写与撤权后拒签。

#### Scenario: OBS 和 COS 单流跨期续传

- **WHEN** SQL 算子已打开表级输入流和分片输出流，并在首个请求所用的会话过期后继续读写
- **THEN** 客户端在后续请求签名前按原表授权取票，保留读偏移和上传 ID，分片按顺序合并且内容完整。取票失败或目标区域改变时不得回退到旧票或环境身份。过期客户端在最后一个在途流关闭后释放。

#### Scenario: Spark 和 Flink 原生 SQL 写入并扫描 OBS 与 COS 表

- **WHEN** 以原生 SQL 向 Paimon 或 Iceberg 表追加数据并扫描已提交快照，上传首片和读取首段后各自的临时凭据到期
- **THEN** 同一上传 ID 的后续分片和合并请求使用有效新票，快照提交成功。同一输入流在新票下读取后续范围。扫描结果的行数、唯一 ID 数、取值范围和每行内容与写入数据一致。
- **AND** Flink 规划阶段关闭目录后，任务副本仅能按原表前缀重新授权，复用异步线程不得沿用旧作业的类加载器执行云请求。

#### Scenario: Flink 流式写入 OBS 或 COS 后从已完成的 Checkpoint 重启

- **WHEN** Paimon 或 Iceberg 表的首批数据已提交，Flink 作业在下一批输入尚未完成 Checkpoint 时退出，旧存储凭据全部过期后在新进程中从前一 Checkpoint 恢复
- **THEN** 作业恢复源和算子状态，在原表授权范围内获取新凭据，重放未提交输入并完成后续 Checkpoint
- **AND** 首批数据不会再次提交。两个已提交快照对应的最终表内容无丢失、重复或内容错误。 恢复测试须明确批次与检查点的对应关系，不能依赖固定时间内恰好处理完整批次。

### Requirement: 受保护表真实对象存储验收

系统 SHALL 在启用数据保护后限制新的存储凭据下发。

#### Scenario: Iceberg 目录存在受保护表或 Lance 受保护表请求凭据

- **WHEN** Iceberg 目录存在受保护表或 Lance 受保护表请求凭据
- **THEN** Iceberg 不向同目录其他表转发静态密钥，Lance 拒绝附带取票的受限操作。

#### Scenario: 使用专用 S3 测试桶及角色，在策略启用前后分别核对新票、直接访问和旧票到期

- **WHEN** 使用专用 S3 测试桶及角色，在策略启用前后分别核对新票、直接访问和旧票到期
- **THEN** 策略生效后拒发新票，已发票据按存储侧有效期处理。

### Requirement: 云存储兼容矩阵

系统 SHALL 按存储类型返回兼容的配置和凭据字段。系统 SHALL 区分目录配置、凭据下发、引擎加载和真实读写，未验证的远端能力必须单独标注。

#### Scenario: 解析 COS、OBS 的目录配置

- **WHEN** 解析 COS、OBS 的目录配置
- **THEN** 使用各自的键名和转发规则，COS 不返回会话令牌或提供方类。

#### Scenario: 按后端加载 HDFS、COS、OBS 的引擎配置并检查不支持的组合

- **WHEN** 按后端加载 HDFS、COS、OBS 的引擎配置并检查不支持的组合
- **THEN** Spark 3.5 和 4.1 分别验证 Paimon、Iceberg 文件系统适配器及 Lance Catalog 加载。HDFS 使用 Hadoop 身份，Paimon 与 Iceberg 显式请求 HDFS 委派令牌、无密钥的 COSN 或 OBS 凭据、存储类型与对应协议不匹配时返回 501。匹配的 COSN、OBS 静态转发要求长期密钥权限，不承诺自动续期。Iceberg 可选委派省略不可用凭据。Lance 对这三种后端显式取票返回 406（code 0），普通描述不携带密钥。

## 依据

- [AzureSasVendingTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AzureSasVendingTests.java)
- [GcsDownscopeVendingTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/GcsDownscopeVendingTests.java)
- [OssStsVendingTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/OssStsVendingTests.java)
- [ServerSideCredentialTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ServerSideCredentialTests.java)
- [DefaultStorageCredentialManager.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)
- [WriteTicketTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/WriteTicketTests.java)
- [LanceCredentialAccessTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java)
- [CredentialService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/CredentialService.java)
- [IcebergCredentialService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)
- [LanceTableService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-lance/src/main/java/io/github/melin/lakehouse/rest/lance/service/LanceTableService.java)
- [IcebergDelegationAccessTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/IcebergDelegationAccessTests.java)
- [MultiFormatGovernanceTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)
- [StorageCredentialResolutionTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialResolutionTests.java)
- [CatalogCredentialSourceTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogCredentialSourceTests.java)
