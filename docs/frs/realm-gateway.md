# 可信网关和多域版本切换

适用 FRS-0185、FRS-0191。SINGLE 仍用原有 V22/V23 库和令牌，无需执行切换脚本。下文仅适用于一个 CONTROL 加每域独立 MEMBER 进程、数据库、运行账号和存储根的部署。共享业务库仍未开放。启动 MEMBER 前同时执行[任务与配额初始化](realm-work.md)。

## 切换前准备

1. 备份注册库、业务库和配置。验证每个库的 `select instance_id, realm_key, state_value from lakehouse_realm` 仅有一条 DEFAULT 记录。按[专属库初始化步骤](realm-directory.md)完成迁移和业务库约束，不要提前启动服务。
2. 暂停流量与调度，排空任务、回调和连接池。按库清点旧程序、连接代理、异步进程与所有数据库账号。移除旧程序的 Secret 和网络访问，轮换运行账号、签名密钥、注册库查询密码和网关密钥。旧程序不得获得新账号。新建库可将初始化专用账号作为需停用的旧账号。禁止共用超级用户。
3. MySQL 对旧账号的全部 host 变体执行 `ALTER USER ... ACCOUNT LOCK`，PostgreSQL 对旧角色执行 `ALTER ROLE ... NOLOGIN`。同时撤销角色继承和代理授权，检查已登录会话已退出。账号锁定本身不会关闭存量连接。脚本只检查指定旧账号和目标库当前可见的会话，不会终止进程。若有多个旧账号，DBA 必须逐个锁定并验证，最后再执行切换。
4. 在每个目标库单独执行 [MySQL](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/realm-cutover-mysql.sql) 或 [PostgreSQL](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/realm-cutover-postgresql.sql) 脚本。使用有 PROCESS 和 mysql.user 读取权限的 DBA 或 PostgreSQL 超级用户。使用新的自动提交会话。手工将 REPLACE_UUID 替换成该库 UUID，REPLACE_OLD 替换成旧账号名（仅限字母、数字、下划线），REPLACE_MODE 替换成 CONTROL_V2 或 MEMBER_V2。**只有更新一行才能继续**。零行时检查账号、会话、UUID、模式和当前状态，禁止强制更新。脚本不会重复切换或把托管库改回 ACTIVE。
5. 新版按模式核验持久化状态。要求 ACTIVE 的 V22 至上一版服务会拒绝新状态。更早程序不认识域标记，必须靠数据库登录权限和网络隔离阻断。运维和业务账号不得用于部署旧镜像。新托管票使用带 `/realms/v2/` 的发行方，旧票即使密钥相同也无法登录或换票。已下发的云凭据仍需等待自然到期。
6. 启动 CONTROL 并为各域的注册只读用户授予目录表与 lakehouse_realm_route 的 SELECT。新域按下面契约创建。旧 P0-D 库在停流期间按已核验的 realm_id 向路由表补录唯一 gateway_host，每域一行，核对现有 store_id，不得重新注册。旧创建回执不含主机，使用 GET 查询当前绑定。未绑定或主机不一致时业务节点拒绝启动。

## 路由与入口

运维 PUT 请求同时提供 `storeId` 和 `gatewayHost`。后者为规范小写 DNS 主机名，不含端口或通配符，在注册库全局唯一，归档后也不复用。MEMBER 设置 `lakehouse.realm.gateway-host` 为同一值，配置 `server.forward-headers-strategy=NONE`，保留原始请求头供认证前校验。每个域使用独立、至少 32 字符的高熵 `lakehouse.realm.gateway-secret`。不得向客户端暴露该值或记录内部请求头。

使用 [Nginx 模板](../../deploy/nginx/realm-gateway.conf.template) 时仅替换 REALM_HOST、REALM_KEY 和 MEMBER_HOST 三个变量。默认拒绝站点只配置一次，每个主机有独立证书与后端映射。模板要求上游 8443 提供可验证的 TLS 证书。使用防火墙或 NetworkPolicy 将业务入口限制到网关，运维端口单独隔离。客户端直接请求登记域名，不能指定内部域头、网关凭据或转发主机。网关校验 SNI、Host 后仅注入唯一的 Polaris-Realm、X-Realm-Gateway、X-Forwarded-Host 和 X-Forwarded-Proto。请求源地址不是域身份。

路由冲突、重复或未认证的 MEMBER 请求返回空体 403，注册库不可用返回 503。已通过入口校验的请求仍需域内身份认证。仅本域服务管理员能读取 server-info。合法路由在每次请求时重新核对主机、库 UUID、实例、域 ID、活动状态和修订。SINGLE 收到网关内部凭据时返回 400。

## 恢复与限制

切换后只能在停流状态用支持相应模式的版本成组恢复。重新核对库 UUID、域 ID、路由、状态与修订，轮换令牌密钥并清空旧验证密钥，避免恢复旧备份导致历史票重新生效。禁止以旧程序打开新库。若必须恢复整个旧单域环境，先在独立隔离网络中恢复切换前配套备份并对账增量，不得覆盖在线多域数据。

## 验收记录

网关与服务进程完整链路见[部署验收](realm-deployment.md)。以下为此前分段测试的记录。

- `bash scripts/test-realm-gateway.sh` 通过。使用 Nginx 1.28 Alpine、临时证书及容器内 TLS 回环上游，核对上游证书验证、域与主机注入、伪造头拒绝和错误 Host 不到达业务站点。
- `bash scripts/test-coordination.sh directory` 两项通过。MySQL 8.0 和 PostgreSQL 16 每库使用一个注册库和两个业务库。对于每个库，保持旧账号可用、停用后保留旧会话、填入错误 UUID 均无法切换。旧账号不能重连，退出旧连接后切换成功，重复执行更新零行。旧版所需的 ACTIVE 行不再存在。兼容节点启动后，比对同密钥签发的旧格式票，访问和换票均失败。
- 同一组测试通过 HTTP 访问 Paimon、Iceberg 配置与 Lance 名称空间，错误主机、缺失或重复域头、未知域、直接访问、其他域密钥均在认证前返回空体 403。注册库主机变更即时阻止旧路由，另一域不受影响。管理员读取本域修订，暂停恢复后由 2 变为 4。网关和后端分段测试，未部署真实生产网关或 DataPeak。
- `bash scripts/test-coordination.sh realm` 四项通过，覆盖 V21 升级、空库安装、迁移中断恢复及持锁。人为阻塞至少 500 毫秒后，MySQL 和 PostgreSQL 的 V22 迁移总耗时分别为 1450 和 676 毫秒。该耗时含锁等待，不是生产性能指标。
- 本轮通过真实数据库会话和旧版启动前提验证退版拦截，未使用历史镜像执行完整滚动降级，也没有在已有生产库上执行切换。停流、旧账号清点、备份恢复和密钥轮换仍由部署方负责。
- JDK 17 定向 package 回归 50 项，49 通过，1 项依赖独立 MinIO 的测试跳过。加上双库路由 2 项和安装升级 4 项，共 55 通过，0 失败，1 跳过。未运行服务端全量回归。
