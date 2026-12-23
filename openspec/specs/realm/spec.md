# Realm Specification

## Purpose

独立安装使用一个默认安全域。V22 保持原有单域授权、对象 ID 和客户端协议。V23 支持可选的角色范围令牌和客户端授权上限。共享实例尚未开放。[接口说明](../../../docs/management-api-overview.md)和[双库验收](../../../docs/frs/realm.md)列出实现与测试。

## Requirements

### Requirement: Realm 路由与默认域

服务端 SHALL 在 MVC 认证前通过 RealmFilter 将不可变 RealmContext 绑定到当前请求，结束后释放。Paimon、Iceberg、Lance、OAuth、管理和控制台共用单域规则。

#### Scenario: FRS-0185-01 独立直连

- **WHEN** 旧客户端省略 Polaris-Realm 或显式指定一次 DEFAULT
- **THEN** 服务使用当前实例的默认域，原有取票、换票、读写和角色授权语义不变，无需平台网络或空间参数。

#### Scenario: FRS-0185-03 非法路由与实例发现

- **WHEN** 请求使用错误、空、合并或重复的域头，或访问 GET /api/management/v1/server-info
- **THEN** 非法域头在认证前返回 400。合法路由只有已认证的服务管理员可查询实例及域信息，结果为 SINGLE，角色范围、客户端上限和委托撤销能力默认均为 false，认证、授权和角色范围开关同时启用后均为 true。请求结束后线程不保留域。

### Requirement: 默认域存量迁移

服务端 SHALL 在 MySQL 与 PostgreSQL 使用 Flyway V22 初始化唯一的活动 DEFAULT 域，持久化实例 UUID，保留 V21 元数据和授权。H2 内存调试模式使用单进程临时标识。

#### Scenario: FRS-0191-01 安装与升级

- **WHEN** 空库安装、V21 升级或按恢复流程处理迁移中断
- **THEN** 42 张在用业务表均有非空域 ID，原目录 ID、版本、角色关联保留，旧写入自动归入域 1，显式写入其他域失败。重跑不更换已持久化的实例标识。

#### Scenario: FRS-0191-03 旧事务持锁

- **WHEN** 旧事务持有目录表锁时执行 V22
- **THEN** 迁移等待锁释放，释放后完成，重启不重复执行已成功的版本。

### Requirement: 角色范围令牌

系统 SHALL 在当前域按明确请求激活角色，受限身份不得利用直授或管理员捷径扩权。

#### Scenario: FRS-0188-01 申请角色子集

- **WHEN** 申请多个角色含重复、未知或未授予项
- **THEN** 合法集合去重回显，含非法项整次返回 invalid_scope，强制行列策略保持生效。

#### Scenario: FRS-0188-02 续期收窄

- **WHEN** 换票省略范围、显式收窄或尝试恢复已移除角色
- **THEN** 省略继承原上界，只允许收窄，不因角色同名重建扩大权限。

### Requirement: 客户端授权上限与委托

系统 SHALL 受管客户端按主体、授权方式、角色、委托、原票和期限共同限制授权，目录本地判定。

#### Scenario: FRS-0189-01 客户端边界

- **WHEN** 受管客户端申请 ALL、省略首次范围、冒用主体或超出角色上限
- **THEN** 拒绝整次请求，合法票不得超出委托截止时间，旧独立客户端保留兼容行为。

#### Scenario: FRS-0189-02 撤销重试

- **WHEN** 重复提交或撤销同一委托并在另一副本访问
- **THEN** 同键同内容幂等，异内容冲突，撤销后禁止使用或续期，不影响其他委托且不回调平台。
