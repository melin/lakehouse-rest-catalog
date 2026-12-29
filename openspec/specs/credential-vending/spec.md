# 存储凭据下发 Specification

## Purpose

区分存储凭据、主体令牌和服务端凭据缓存的作用范围。授权场景针对 Lance，缓存场景针对服务端。缓存作废只约束后续取票和缓存回填，已签发票据的有效期由存储系统决定。

## Requirements

### Requirement: 按凭据类型授权

系统 SHALL 对启用鉴权的 Lance 下发请求区分短期票据与存储的长期密钥。

#### Scenario: 调用者具备取票权限和所需表权限，缺少密钥访问权限

- **WHEN** 调用者具备取票权限和所需表权限，缺少密钥访问权限
- **THEN** 可领取可用的短期票据，转发长期密钥的请求被拒绝。

### Requirement: 缓存隔离与并发

系统 SHALL 为目录级和表级临时凭据使用独立缓存键，同键并发未命中共享签发。缓存键包含实例、域修订、主体、角色范围、委托、有效截止时间及读写方向，存储配置只以摘要参与。

#### Scenario: 多个调用者同时解析同一未命中的缓存键

- **WHEN** 多个调用者同时解析同一未命中的缓存键
- **THEN** 并发调用共用一次签发，失败结果不写入缓存。

#### Scenario: 托管域双副本持续取票与跨域隔离

- **WHEN** 一个域的两个 MEMBER 副本交替取票与作废，另一域并发访问同名 Paimon 表
- **THEN** 成功响应中的临时票只属于本域。跨域身份被拒绝，作废代数按域独立且与成功提交次数一致。作废后另一副本重新取票不得复用原票。优化查表不得绕过格式、权限、行列保护及凭据版本复核。

### Requirement: 按目录作废

系统 SHALL 使该目录的表级与目录级缓存跨实例失效并阻止旧签发回填到当前代。作废不改变目录配置版本，已交给客户端的凭据仍受云侧有效期和策略约束。

#### Scenario: 作废前开始的签发在作废后完成

- **WHEN** 作废前开始的签发在作废后完成
- **THEN** 其结果不写回缓存，其他目录已有缓存仍可使用。

#### Scenario: 跨实例作废与在途签发

- **WHEN** 实例 A 提交目录作废，实例 B 已缓存旧票或正在等待该目录的 STS 响应
- **THEN** B 后续取票不能复用旧票，签发后复核发现代数已变化时返回 403，重新请求可取新票。作废回执只统计本地清除条数。

#### Scenario: 小连接池下并发作废与签发

- **WHEN** 两副本并发作废与取票，或在 STS 签发期间变更目录的存储角色
- **THEN** 作废次数与提交次数一致。复核发现旧版本或旧代数时拒绝下发，变更后重新取票必须使用新角色。只读取票不得因复核互等第二条池连接。作废停止后正常请求均成功。

## 依据

- [双库真实进程恢复](../../../docs/frs/storage-commit-safety.md#双库真实进程恢复)

- [技术文档](../../../docs/credential-vending-design.md)
- 实现 · [DefaultStorageCredentialManager](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/DefaultStorageCredentialManager.java)、[StorageCredentialCache](../../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)
- 回归 · [LanceCredentialAccessTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/LanceCredentialAccessTests.java)、[StorageCredentialCacheTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialCacheTests.java)、[ServerSideCredentialTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/ServerSideCredentialTests.java)
