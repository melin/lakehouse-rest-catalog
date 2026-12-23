## Why

需要让独立客户端与受管平台共用目录服务，同时保护同名身份、数据和运行任务。[专属业务库模式](../../../docs/frs/realm-directory.md) 支持统一域运维及请求隔离。共享进程、后台隔离和平台联验仍未完成。

## What Changes

- 登记 FRS-0184 至 FRS-0193，关联 [LC-DP/3 和联合矩阵](../../../docs/multi-tenancy-design.md)。
- 默认单域保持现有协议。按域限制角色、委托、数据、后台任务及存储访问。Workspace Binding 归 DataPeak，目录独立判权。

## Impact

- Affected specs: realm。单域交付已同步至[主规范](../../specs/realm/spec.md)。[可信入口和版本门禁](../../../docs/frs/realm-gateway.md)已在专属库模式验收。本提案保留后台任务与审计配额。FRS-0188、FRS-0189、FRS-0190 已按独立单域部署验收，平台联合场景继续跟踪。
- 影响认证、三格式接口、管理面、持久化和任务执行。多域仅在双库迁移、旧版本隔离及联合验收通过后开启。
