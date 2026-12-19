# 存储配置与访问范围 Specification

## Purpose

存储配置与访问范围的适用范围包括允许位置与存储策略、凭据来源识别、静态凭据管理、存储认证表单与读写预检、读写票据隔离。

## Requirements

### Requirement: 允许位置与存储策略

系统 SHALL 同时检查存储类型兼容性和允许位置。

#### Scenario: 为目录选用存储类型并请求与允许位置同名前缀的路径

- **WHEN** 为目录选用存储类型并请求与允许位置同名前缀的路径
- **THEN** 校验 FileIO 兼容性，按完整路径段匹配，拒绝相邻同名前缀。

### Requirement: 凭据来源识别

系统 SHALL 在不展示原始凭据的前提下区分凭据来源。

#### Scenario: 配置目录密钥、角色或缺少存储配置

- **WHEN** 配置目录密钥、角色或缺少存储配置
- **THEN** 区分转发、签发、环境回退与无效配置，诊断不回传原始密钥。

#### Scenario: 关联存储配置后核对来源优先级及控制台展示

- **WHEN** 关联存储配置后核对来源优先级及控制台展示
- **THEN** 按目录 storageConfigInfo 与部署配置识别来源，storageName 只作标签。表单、列表和详情不得回显原始凭据。部署关闭下发显示 DISABLED，目录静态凭据停用优先显示 SUSPENDED，存量 S3 角色按实际签名策略判断。

### Requirement: 静态凭据管理

系统 SHALL 保护持久化秘密并拒绝把脱敏占位符作为凭据。系统 SHALL 提供目录级可逆停用。旧目录默认启用，停用期间不得通过普通配置更新覆盖存储配置。版本冲突返回 409，相同版本请求当前状态不重复写审计或递增版本。停用仅约束本服务后续使用，已经下发的凭据由存储侧控制。

#### Scenario: 读取未加密、不可解密或已脱敏的配置

- **WHEN** 读取未加密、不可解密或已脱敏的配置
- **THEN** 拒绝直接使用异常配置，展示时遮盖标识并移除秘密。

#### Scenario: 经管理 API 创建、更新并禁用静态凭据，检查持久化密文与保留行为

- **WHEN** 经管理 API 创建、更新并禁用静态凭据，检查持久化密文与保留行为
- **THEN** 有效秘密加密保存，省略或回传掩码保留，空值清除。仅已认证服务管理员可按当前目录版本停用和恢复。停用保留密文，阻止静态转发、角色签发和服务端使用，禁止回退到环境身份。切换后隔离旧缓存和在途票据，恢复重新取票。审计记录主体、目录、请求 ID、前后状态和版本，不含凭据。

### Requirement: 存储认证表单与读写预检

系统 SHALL 按存储类型限制预检并分别报告读写结果。

#### Scenario: 选择存储类型并请求连接预检

- **WHEN** 选择存储类型并请求连接预检
- **THEN** 按类型限制选项，拒绝本地路径预检且结果不含原始凭据。

#### Scenario: 在可读不可写的位置核对写入失败的独立提示

- **WHEN** 在可读不可写的位置核对写入失败的独立提示
- **THEN** 分别展示读取和写入结果。

### Requirement: 读写票据隔离

系统 SHALL 将表票据的读写权限纳入缓存隔离条件。

#### Scenario: 主体由只读变为可更新后请求表票据

- **WHEN** 主体由只读变为可更新后请求表票据
- **THEN** 区分只读与读写取票范围，缓存键按权限隔离。

#### Scenario: 以同一主体连续取票，核对只读票无写动作及提权后实际缓存命中

- **WHEN** 以同一主体连续取票，核对只读票无写动作及提权后实际缓存命中
- **THEN** 只读票不具写入能力，提权后不复用原只读票。

## 依据

- [AllowedLocationTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/AllowedLocationTests.java)
- [StoragePolicyApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StoragePolicyApiTests.java)
- [Paths.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/support/Paths.java)
- [CatalogCredentialSourceTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/CatalogCredentialSourceTests.java)
- [StorageCredentialResolutionTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialResolutionTests.java)
- [ConsoleApiTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ConsoleApiTests.java)
- [CatalogCredentialSource.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/CatalogCredentialSource.java)
- [CredentialCipher.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/support/CredentialCipher.java)
- [storage-type.test.mjs](../../../lakehouse-rest-console/tools/storage-tests/storage-type.test.mjs)
- [ConsoleStorageProbeService.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/ConsoleStorageProbeService.java)
- [WriteTicketTests.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/WriteTicketTests.java)
- [StorageCredentialCache.java](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)
