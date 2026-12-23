# P0-D 域管理和专属业务库验收

适用 FRS-0184、0186、0187。一个逻辑实例使用独立 CONTROL 注册库，每个 Realm 使用独立 MEMBER 业务库、数据库账号、进程组和仓库。进程只读写一个业务库，不能按请求切换数据源。这样连原生 SQL 和进程缓存也不跨域共享。成本是每域至少一个服务和一个连接池，每个请求增加一次注册库查询。共享业务库、共享 JVM 和外部平台联合部署仍未开放。

> 本文记录 P0-D 首版。现行版本必须在各库迁移和约束初始化后、首次启动前执行[可信网关和版本切换](realm-gateway.md)，还需为只读账号授权 lakehouse_realm_route 表。下列流程以该门禁为前提。

## 部署次序

1. 原有部署保持默认 `lakehouse.realm.mode=SINGLE`。不要把正在服务的 DEFAULT 库直接改作运维库或新域。新建独立 MySQL 或 PostgreSQL 库，分别执行现有 Flyway 至 V23，每个库独立初始化 UUID，禁止克隆后沿用同一 UUID。
2. 运维节点设置 `lakehouse.realm.mode=CONTROL` 和 `lakehouse.realm.operator-token`，通过密钥管理服务注入至少 32 字符的随机值。首次启动执行 [realm-control.sql](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/realm-control.sql)。仅向运维网络开放下表接口。给每个业务部署单独授予注册库连接和 `lakehouse_realm_directory`、`lakehouse_realm_route` 的 SELECT 权限，禁止写入、读取操作回执或访问其他业务库。
3. 每个新业务库在接流量前由 DBA 执行一次 [realm-member.sql](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/realm-member.sql)，加入引用约束和业务库标记。首次启动前还须执行[任务与配额初始化](realm-work.md)。MySQL DDL 可部分提交，若失败应检查约束并在空库重建，禁止跳过标记检查。读取 `select instance_id from lakehouse_realm where realm_id=1` 取得 storeId。此处的 1 是库内兼容键，外部身份使用注册库的 instanceId 和新分配的 realmId。
4. 注册该 storeId 和 gatewayHost，设置业务节点 `lakehouse.realm.mode=MEMBER`、`key`、`gateway-host`、`gateway-secret`、`registry-url`、`registry-username`、`registry-password`，后六项同属 `lakehouse.realm`。registry-url 指向强一致主库。连接故障时拒绝请求。应用的 spring.datasource 仅连接本域业务库。启用 `lakehouse.rest.auth.enabled` 和 `lakehouse.rest.authorization.enabled`，设置 `lakehouse.rest.auth.console.oidc.enabled=false`。使用独立的登录账号、JWT 签名密钥和存储加密密钥。仅支持本域密码登录、OAuth 客户端与本地换票。禁用静态令牌和外部 OIDC 回退，OIDC 开启时拒绝启动。
5. 为每域设置独立 default-warehouse 和 initial-catalog.warehouse，部署一致的[存储根分配清单](realm-storage.md)，键使用注册库返回的 instanceId-realmId。未分配根时拒绝托管域凭据下发。本地 FILE 仓库需要显式配置 file:/// 绝对目录，只用于非角色范围请求，返回空凭据。文件权限由独立挂载点和操作系统保障，避免让不同域挂载相同目录。使用数据库、网络和对象存储权限限制各自访问范围。网关必须验证主机映射并清除客户端传入的域头和密钥头，经 TLS 向固定后端注入唯一的 `Polaris-Realm`、`X-Forwarded-Host`、`X-Forwarded-Proto` 和 `X-Realm-Gateway`。后者为每域独立的至少 32 字符随机值，不可写入访问日志。禁止客户端直接连接后端。
6. 运维人员核验绑定、初始管理员和存储权限后激活。暂停影响后续 HTTP 请求，已开始的任务、已发出的云凭据不自动撤销。归档前应停派发、排空、备份及核对引用。回滚时保持停流，成组恢复注册库和业务库，核对 UUID 与修订并轮换密钥。禁止降级到不识别标记的旧程序。还需按[任务与配额指南](realm-work.md)核对域内任务。

## 运维契约

`POST /api/operations/v1/realms` 使用独立运维令牌，接受 TEST 或 INITIALIZE，详见[数据库准备契约](../../spec/realm-member-database-open-api.yaml)和[配置说明](../realm-provisioning.md#连接数据库)。该操作按数据库状态重放，账号、密码与请求体不进入目录的幂等回执。仅 PUT 注册、PATCH 修改生命周期需要下述幂等键。

[CONTROL 控制台](../realm-provisioning.md#使用-control-控制台)与脚本共用运维认证。集合接口 `GET /api/operations/v1/realms` 按 realmId 升序返回 `items`，每项与单条 GET 相同。传入上一页的 `nextAfter` 作为下一页的 `after`，无下一页时游标为空或省略。after 默认 0 且非负，limit 默认 25，范围 1 至 100。可用 query 按标识或网关域名做不区分大小写的字面子串搜索（最多 253 字符），state 按枚举值精确过滤。更改筛选条件时从头开始。

单项路径为 `/api/operations/v1/realms/{key}`。key 为大写字母开头的 1 至 63 位大写字母、数字或下划线，DEFAULT 保留。使用独立 Bearer 运维令牌，不传域头。单项写操作必须携带全实例唯一的 Idempotency-Key。同键同载荷返回原操作回执，异载荷返回 409，最新状态以 GET 为准。

| 方法 | 请求体 | 成功结果 |
| --- | --- | --- |
| PUT | `{"storeId":"<业务库 UUID>","gatewayHost":"a.catalog.test"}` | PROVISIONING，revision 从 1 开始 |
| GET | 无 | instanceId、realmId、realmKey、storeId、gatewayHost、state、revision |
| PATCH | `{"state":"ACTIVE","expectedRevision":1}` | 状态更新并递增 revision |

PROVISIONING 可激活或归档。ACTIVE 仅可暂停为 PAUSED。PAUSED 可恢复或归档。ARCHIVED 为终态，保留 ID、键、库绑定和审计。旧修订返回 412，非法转换返回 409。事务内锁定注册库的 DEFAULT 行，串行化低频运维写入，状态和回执原子提交。注册库没有业务读取入口。

## 回归方式

JDK 17、Docker 和已缓存的 Maven 依赖环境执行 `bash scripts/test-coordination.sh directory`。脚本在回环端口启动 MySQL 8.0、PostgreSQL 16 临时库，核对两个参数化用例无失败和跳过，退出时回收容器。每种库启动一个运维服务、A 域两个副本、B 域一个服务，使用独立 Spring 上下文和 HTTP 端口。测试刻意复用 JWT 签名密钥，验证发行方、受众、域和修订约束。生产必须拆分密钥。

## 本轮结果

MySQL 8.0 和 PostgreSQL 16 的 RealmDirectoryLiveTests 各通过一次。两库均验证运维回执、版本冲突、双副本暂停与恢复、归档、跨域登录与换票、外键拒绝和血缘写入回滚。两个本地仓库分别向同名 Paimon 表写入 101 和 202。A 域预览从 101 变为脱敏后的空值，B 域仍为 202，跨域表 ID 返回 404，分页总数相差一且跨域令牌返回 400。

真实写入暴露了 Paimon 对 JSON null 缺省值的转换问题。物化时忽略缺省的 defaultValue，保留显式字符串。该处理只影响新物化的 schema，不重写既有磁盘文件。本地 FILE 挂载验证同时覆盖未分配根、跨目录和符号链接越界拒绝。

JDK 17 服务端定向 Maven package 共 119 项，118 通过，0 失败，0 错误，1 项独立 MinIO 环境测试跳过。本次双库测试使用 directory 模式对应的 Maven 参数及预先启动的临时容器。ManagedRealmTests 单独模拟注册查询不可用、旧预览游标和外部令牌，未连接实际 OIDC 提供方。未执行全量服务端回归。
