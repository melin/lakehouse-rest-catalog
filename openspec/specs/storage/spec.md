# 存储配置与访问范围 Specification

## Purpose

存储配置与访问范围的适用范围包括允许位置与存储策略、凭据来源识别、静态凭据管理、存储认证表单与读写预检、读写票据隔离。

## Requirements

### Requirement: 允许位置与存储策略

系统 SHALL 同时检查存储类型兼容性和允许位置。

#### Scenario: 为目录选用存储类型并请求与允许位置同名前缀的路径

- **WHEN** 为目录选用存储类型并请求与允许位置同名前缀的路径
- **THEN** 校验 FileIO 兼容性，按完整路径段匹配，拒绝相邻同名前缀。

#### Scenario: 拒绝重叠目录和越界改址

- **WHEN** 跨协议创建、注册或改址涉及重复、父子或越界位置
- **THEN** 验证规范化后的目录、Realm 分配及写入路径，冲突分配最多成功一次。

#### Scenario: 校验存储端点

- **WHEN** 配置、探测或使用 S3 公网、内网端点或签发端点
- **THEN** 仅接受含主机及可选合法端口的 HTTP 或 HTTPS 源地址，禁止用户信息、非根路径、查询串和片段，错误信息不回显原值。

#### Scenario: 双库与双 Spark 三格式回归

- **WHEN** MySQL 和 PostgreSQL 分别作为目录数据库，Spark 3.5 和 4.1 使用真实三格式表
- **THEN** 每组完成数据写入、有效文件保护、异常退出后的恢复和结果核对。

#### Scenario: 跨目录分配的锁范围与冲突

- **WHEN** 为独立存储根和共享存储根并发分配目录，其他事务持有无关 Catalog 的行锁
- **THEN** 独立分配无需等待无关目录解锁，共享或嵌套路径竞争最多一个成功，兄弟路径可分别成功。锁后校验目录版本并检查存量引用。

#### Scenario: 按域限制自定义存储与签发端点

- **WHEN** 保存、修改、探测或使用包含自定义 S3 端点的目录，包括旧配置及凭据缓存命中
- **THEN** 要求精确匹配部署清单，受管域还需匹配当前实例及域的授权。HTTP 需显式开启，STS 还需单独授权。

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

### Requirement: 显式选择存储认证

系统 SHALL 对新格式配置按厂商、认证方式和签名身份联合校验，并禁止将角色签名密钥作为访问密钥下发。

#### Scenario: 角色签发不可用

- **WHEN** 已声明目标角色且没有可用签发器
- **THEN** 目录和表的凭据请求均失败，签名密钥不进入响应。

#### Scenario: 选择平台签名身份

- **WHEN** 选择 AWS 工作负载身份
- **THEN** 校验部署开关、租户授权、角色与目录绑定，拒绝自定义签名端点和超出授权范围的位置。

#### Scenario: 更换身份来源

- **WHEN** 用户切换存储厂商、认证方式或签名身份来源
- **THEN** 不继承原凭据，只展示所选方式适用的字段。未修改存储配置的编辑应保留原配置。

#### Scenario: 通过旧客户端新建无凭据的云目录

- **WHEN** 新建云目录或切换到另一个云存储类型时省略认证方式且未提供凭据
- **THEN** 默认拒绝，只有显式允许历史身份导入时才能通过该项检查，其他访问限制仍然生效。

#### Scenario: 默认域与受管域共享部署

- **WHEN** 部署已配置角色与前缀，尚未配置分域授权
- **THEN** 默认域可用部署授权，受管域不得继承。设置分域授权后只允许各域显式列出的角色。

#### Scenario: 保存前测试连接

- **WHEN** 管理员发起连接测试并得到分类结果
- **THEN** 发布 catalog.storage.probed 事件，属性只含存储类型、是否请求写入和结果分类。

#### Scenario: 使用 ACK RRSA 或 ECS 实例 RAM 身份

- **WHEN** OSS 选择角色扮演与平台签名来源
- **THEN** 必须使用部署选择的唯一来源，拒绝自定义 STS，只下发目标角色的限权会话。

#### Scenario: 使用 Azure 托管身份或 GKE 工作负载身份

- **WHEN** 管理员授权相应身份和目录前缀且启用了签发器
- **THEN** 不要求目录密钥。Azure 仅签发单个 ADLS 目录的 SAS，GCS 限制对象与列表前缀。拒签、越界或撤权时禁止回退或下发源身份。

#### Scenario: 华为云 OBS 委托签发与隔离

- **WHEN** 服务端装配了 OBS 连接器，启用平台身份和 obs-agency 且当前域获授权
- **THEN** Paimon、Iceberg 可选择 OBS_AGENCY，使用委托方账号 ID、委托名称、官方端点及一个授权目录。Lance 拒绝此方式。目录和表分别取得收窄的临时 AK、SK 和安全令牌，源令牌不下发。缺失令牌、签发失败、越界或撤权时不得回退。不同会话不得共用同一 Hadoop 文件系统客户端。

#### Scenario: 腾讯云 COS CAM 角色与临时会话

- **WHEN** 部署安装支持会话令牌的腾讯云 COSN，启用平台身份及 cos-cam，提供临时源身份并授权本域角色和目录
- **THEN** Paimon 和 Iceberg 支持 CAM_ROLE，仅接受授权角色、一个含 APPID 的桶下目录和对应区域的官方 HTTPS 端点。Lance 拒绝该方式。按表或目录限制读写范围，使用独立 HadoopFileIO 保留临时凭据键名和安全令牌。缺少身份、越界、撤权或签发失败时禁止回退。原静态密钥路径保持兼容。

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
