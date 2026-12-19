# 存储票据与协议委派 Specification

## Purpose

存储票据与协议委派的适用范围包括存储提供方与降权、服务内部取票、引擎取票与刷新、受保护表真实对象存储验收、云存储兼容矩阵。

## Requirements

### Requirement: 存储提供方与降权

系统 SHALL 按存储后端能力限定票据作用域、动作与时长。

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

系统 SHALL 遵循三种协议各自的取票触发条件。

#### Scenario: 三种协议请求下发存储选项

- **WHEN** 三种协议请求下发存储选项
- **THEN** Paimon 按权限取票，Iceberg 依赖委派请求，Lance 按显式下发标志返回。

#### Scenario: 分别通过引擎验证临期刷新与独立取票接口

- **WHEN** 分别通过引擎验证临期刷新与独立取票接口
- **THEN** 只在对应协议允许并经授权时返回新票据。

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
