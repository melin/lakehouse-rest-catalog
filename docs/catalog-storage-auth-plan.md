# Catalog 存储认证开发方案

P0、P1、P2.1、P2.2 已完成本地和模拟云验证，真实云验收待执行。适用于管理 API、控制台、服务端文件访问、引擎临时凭据下发。以下为交付要求，不能作为已上线能力清单。

## 用户流程与字段（Q1–Q8、Q19–Q25）

存储类型按钮 → 厂商与位置 → 认证方式下拉框 → 签名身份来源 → 必填字段 → 可选高级配置 → 测试连接。使用中文名称、厂商术语、示例和凭据用途。只展示平台已实现的方案，部署未开启的选项置灰并解释。可用方式唯一时自动选中，多种时主动选择。本地文件隐藏认证区。

| 存储 | 认证必填 | 连接设置 |
| --- | --- | --- |
| AWS S3 | 访问密钥 ID 和密钥，或 IAM 角色 ARN 加签名来源 | 区域，默认官方端点，虚拟主机式 |
| S3 兼容 | MinIO、Ceph RGW、VAST、其他，默认访问密钥，角色需验证后开放 | 自定义端点，默认 us-east-1，路径式 |
| OSS | AccessKey ID 和 Secret，或 RAM 角色 ARN 加签名密钥或平台身份（ACK RRSA / ECS RAM） | 区域推导端点，可选内网 |
| OBS | AK 和 SK，或 IAM 委托方账号 ID 与委托名称 | 委托只使用官方区域端点和单一授权目录 |
| COS | SecretId 和 SecretKey，或 CAM 角色 ARN | CAM 使用带 APPID 的桶、单一目录和官方区域端点 |
| Azure ADLS | 租户 ID、客户端 ID、客户端密钥，或系统分配托管身份 | 容器、账户和目录 |
| GCS | 服务账号 JSON 或 GKE 工作负载身份 | 桶和目录 |
| 本地 | 无 | 文件路径 |

位置支持多行、粘贴完整 URI、协议与目录校验。区域可搜索、手输，端点可覆盖。高级配置仅保留生效参数，隐藏 stsUnavailable 与无效元数据。角色 ARN、外部 ID 和签名信息直接展示，STS 端点折叠。仅 S3 角色高级配置显示 noInlinePolicy，提示失去表级收窄，强隔离环境禁止开启。

## 身份与权限（Q9–Q18、Q24、Q29）

REST Server 用签名密钥或管理员授权的平台身份扮演指定目标角色，按租户、角色、位置及会话策略约束临时凭据。预览、测试和引擎使用相同决策。签发失败、关闭或缺少身份时拒绝，禁止向引擎转发签名密钥。AWS 首批接入 EKS Pod Identity、IRSA、EC2 实例角色，明确选择身份提供者，禁止隐式回退。免密默认关闭，不直接把平台身份交给引擎。租户策略只能收紧部署策略。自定义端点须经授权，HTTP 需显式允许，平台身份不得向任意端点签名。

## 数据、接口与运维（Q10–Q12、Q26–Q31）

复用 storage_config_json。storageVendor 表示厂商，authMethod 表示 ACCESS_KEY、ASSUME_ROLE、SERVICE_PRINCIPAL、SERVICE_ACCOUNT、MANAGED_IDENTITY、WORKLOAD_IDENTITY、OBS_AGENCY 或 NONE，credentialSource 仅用于角色签名，取 ACCESS_KEY 或 WORKLOAD_IDENTITY。GET /api/console/v1/storage-capabilities 按部署与租户返回可用性、原因、来源和字段约束。服务端独立校验，禁止隐藏字段影响凭据决策。

切换厂商重置专属参数，切换方式清空凭据并确认。编辑不回显秘密，保留原 ID 可单换密钥，改 ID 必须重填。沿用 CredentialCipher 和旧主密钥轮换，缺主密钥时拒绝写入新秘密。管理响应不暴露密钥，ID 采用现有全掩码。审计仅记录操作者、时间、变更类型、非敏感差异与测试分类。

旧记录不批量重写。上线前检查角色降级、隐式身份、冲突开关及未知字段，先整改再启用新规则。仅编辑描述不改变原始存储配置。回滚前暂停新模式写入，确认旧版本理解凭据来源，禁止把免密角色回滚成环境身份。测试默认只读，写入需主动勾选，允许跳过并标记未验证。

## 交付顺序与验收（Q32–Q33）

1. P0 表单、能力接口、显式模型、存量兼容、禁止降级、端点控制与连接测试。
2. P0 AWS 平台身份、租户授权、安全审计、升级检查。各提供者独立验证后启用。
3. P1 接入 ACK RRSA、ECS RAM、Azure VM 系统分配托管身份、GKE 工作负载身份。P2.1 接入华为云 OBS 委托。P2.2 接入腾讯云 COS CAM 角色。

逐厂商验证新建、编辑、切换、隐藏参数不提交、错误提示与直调 API 拒绝。验证存量回显、无密钥泄漏、签发不可用时拒绝、租户隔离和缓存失效。对照服务端预览、Spark、Flink 的权限及到期续期。记录前端测试与构建、JDK 17 回归、OpenSpec 校验及真实云联调证据。未验证能力保持关闭。

## 本地验收记录

- 控制台已验证八类入口的认证字段切换、切换厂商清理密钥、角色高级参数显隐。使用模拟能力数据验证界面，厂商实际连通性需另行验收。
- 后端覆盖显式认证校验、存量兼容、默认域和受管域授权、撤权及探测审计。旧客户端导入例外及升级检查见[管理契约](management-api-contract.md#catalog-存储认证)。
- P1 的四种身份在本机模拟元数据服务及换票端点上通过。管理接口验证了 OSS、Azure、GCS 无密钥配置的保存、回读和越界更新拒绝。Chrome 验证切换和回显，免密方式不提交旧密钥。详见[部署配置](management-api-contract.md#p1-平台身份)及[复验步骤](integration/object-storage.md#p1-本地复验)。
- 三种 AWS 平台身份使用合成凭据分别验证。Spark 的 Paimon、Iceberg 及 Flink 的 Paimon 验证自动续期，Lance 验证显式重取。详见[复验步骤和验证边界](frs/p0-credential-refresh.md)。
- 真实云联调前保持平台身份默认关闭。上线前按身份提供者分别验证信任策略、允许和禁止前缀、票据到期及撤权行为。

- OBS 委托和 COS CAM 已通过 Spark 3.5、4.1 及 Flink 1.20、2.3 的 Paimon 和 Iceberg 本地 SQL 函数及[原生 SQL 验证](frs/p0-credential-refresh.md#原生-sql-写入和扫描)，覆盖新流续期、同一输入流跨期分段读取和同一上传 ID 跨期分片提交，以及 INSERT 提交快照后的表扫描与数据核对。Flink 另有[流式 Checkpoint 与进程重启恢复验证](frs/p0-credential-refresh.md#flink-流式-checkpoint-与进程重启恢复)，覆盖本地状态恢复、旧票过期后重新授权和未提交输入重放。见[插件部署](integration/object-storage.md#obs-与-cos-长作业自动续期)和[模拟结果](frs/p0-credential-refresh.md#obs-与-cos-任务验收)。

## P2 连接器评估与实施顺序

[原存储兼容矩阵](frs/p0-storage-matrix.md)覆盖 OBS 和 COSN 静态密钥。P2.1 新增 OBS 委托，启动条件与验收结果见[部署说明](management-api-contract.md#p21-华为云-obs-委托)和[本地复验](integration/object-storage.md#obs-委托本地复验)。

| 顺序 | 本地证据 | 启用条件 |
| --- | --- | --- |
| P2.1 华为云 OBS 委托 | hadoop-huaweicloud 3.4.3 会读取 fs.obs.session.token 并将其与临时 AK、SK 一起传给 ObsClient。通过 obs-agency 构建配置安装服务端连接器。 | 已验证 Paimon 与 Iceberg 的取票接口、OBSA 目录票与表票读取、目录票过期重取及上传删除。Lance 禁用委托。 |
| P2.2 腾讯云 CAM | paimon-cosn 2.1.0 内置的 Hadoop COSN 认证包未提供会话令牌实现。腾讯云 com.qcloud.cos:hadoop-cos:3.3.0-8.3.2 的 org.apache.hadoop.fs.auth.SessionTokenCredentialProvider 会读取 fs.cosn.userinfo.sessionToken，refresh 方法为空。 | 通过 cos-cam 构建配置安装厂商连接器，按[部署说明](management-api-contract.md#p22-腾讯云-cos-cam-角色)授权。已用 Paimon、Iceberg 接口返回配置分别通过 HadoopFileIO 读取对象，见[本地复验](integration/object-storage.md#cos-cam-本地复验)。 |

两条路径均先用合成身份和回环端点验证。缺少源身份、越界、撤权、拒签、缺失会话令牌或插件不兼容时，应拒绝请求。验证首张凭据过期后实际读取使用新票，未通过的组合不声明自动续期。已有静态认证保持兼容，Lance 继续明确拒绝未适配的取票请求。真实云 IAM 信任策略、会话权限和读写效果另行验收。
