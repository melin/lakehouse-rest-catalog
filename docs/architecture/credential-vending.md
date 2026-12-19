# 凭据下发与缓存

[架构指南](README.md) · [文档首页](../README.md)

目录访问令牌用于调用 Catalog，存储凭据用于访问文件。两者的签发方、作用范围、到期时间和刷新方式要分开记录。

~~~mermaid
sequenceDiagram
  participant E as 引擎
  participant C as 目录服务
  participant K as 凭据缓存
  participant S as 云端提供方
  E->>C: 表标识及访问意图
  C->>C: 校验资源、策略和位置
  C->>K: 按目录、范围、用途查票
  alt 有效命中
    K-->>C: 复用有效会话
  else 未命中且使用临时身份
    K->>S: 合并同键签发请求
    S-->>K: 会话与过期时间
    K-->>C: 校验作废代次后缓存
  end
  C-->>E: 协议对应的凭据响应
~~~

## 三个容易混淆的边界

- **授权与缓存**。服务端先检查本次申请，缓存只减少重复签发。目录与表、读与写必须隔离。作废后，较早开始的签发也不能重新填回旧值。
- **停用与过期**。停用目录静态凭据会影响后续获取，恢复后按当前配置重新判断。云端已发出的会话可能继续有效，需另行核对提供方的失效语义。
- **静态转发与临时会话**。静态转发没有短期降权和自动续期保证。对受保护表拒绝原始凭据，避免绕开受管读取路径。

参见[存储接入](../integration/object-storage.md)、[引擎刷新证据](../frs/p0-credential-refresh.md)和[凭据设计](../credential-vending-design.md)。

## 核对依据

规范 · [credential-vending](../../openspec/specs/credential-vending/spec.md)、[vending](../../openspec/specs/vending/spec.md)、[storage](../../openspec/specs/storage/spec.md)

实现与测试 · [CredentialService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java/io/github/melin/lakehouse/rest/paimon/service/CredentialService.java)、[IcebergCredentialService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg/src/main/java/io/github/melin/lakehouse/rest/iceberg/service/IcebergCredentialService.java)、[StorageCredentialCache.java](../../lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/lakehouse/rest/service/StorageCredentialCache.java)、[StorageCredentialCacheTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/StorageCredentialCacheTests.java)

[文档索引](README.md) · 下一篇 [行过滤与列脱敏](data-policy.md)
