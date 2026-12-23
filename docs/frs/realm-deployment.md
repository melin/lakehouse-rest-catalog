# Realm 全量回归与隔离部署验收

范围为 FRS-0184 至 FRS-0193。以 `52cc4d7` 为基线，服务端使用 JDK 17、已有控制台静态资源和全新构建目录。验收使用本地临时库、测试账号、测试仓库和一次性证书。本地阶段未修改线上服务。后续 K8s 阶段仅使用临时资源。两阶段均不覆盖 DataPeak、外部执行集群和真实云端 STS。

## 部署发现及修复

独立启动 CONTROL 时，业务接口已被拦截，但初始化器仍会创建默认目录、授予目录权限并写入 11 个内置敏感类型。两个初始化器共用的 SeedTransaction 现在在 CONTROL 模式下直接返回。SINGLE 和 MEMBER 继续按原配置初始化。升级不会删除已有记录。已有注册库若存在业务数据，需要先核实来源并备份，不能据此自动清理。

## 复验方法

1. 在 JDK 17 下运行 `bash scripts/test-server.sh`。需要真实凭据测试时先按[本地 MinIO 准备步骤](realm-storage.md#复验方法)建桶并注入测试环境变量，再运行 `mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true package`。该命令用于本地验收，需已有控制台静态资源。
2. 使用本机 Docker 分别运行 `bash scripts/test-coordination.sh realm` 和 `bash scripts/test-coordination.sh directory`。前者检查 V22 安装升级，后者使用 V23 库运行 CONTROL、A 域两个副本、B 域一个副本。每域有独立账号及存储根。
3. 运行 `bash scripts/test-realm-gateway.sh`，再用下方命令将同一网关模板连接到真实服务。需要 Docker Desktop、postgres:16、nginx:1.28-alpine、Python 3、curl、OpenSSL 和 unzip。设置 JAVA_HOME，并保证容器能通过 host.docker.internal 访问宿主回环端口。

```sh
python3 scripts/test-realm-deployment.py \
  lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar
```

脚本从 JAR 提取 Flyway 迁移和专属库脚本，用临时 PostgreSQL 完成初始化和版本切换。CONTROL 与 MEMBER 分别通过 java -jar 启动。注册库只读账号只可读取目录和路由表。测试通过真实 Nginx 双段 TLS 访问 MEMBER，保留主机名及证书校验。测试结束关闭进程并清理本次容器、数据库、测试密钥和文件。

## 结果

| 场景 | 结果 |
| --- | --- |
| 安装、升级与重试 | MySQL 8.0.46、PostgreSQL 16.16 的 RealmMigrationLiveTests 共 4 项通过。V22 迁移均观察到至少 500 ms 的锁等待，含等待耗时分别为 2650 和 1282 ms。此项在修复前运行，迁移逻辑未变。 |
| 双库多域 | RealmDirectoryLiveTests 修复后两库各 1 项通过。新建 CONTROL 的目录、授权和敏感类型表均为 0 行。两个域正常初始化，验证了同名表、三格式入口、任务隔离、接管与配额。 |
| 存储凭据 | 临时 MinIO 的 RealmStorageTests 与 RoleScopeTests 合计 13 项通过，验证同一角色在不同实例下的读写边界、近似前缀和临时凭据。 |
| 网关 | Nginx 1.28 模板检查通过。独立进程使用 PostgreSQL 16，直接访问 MEMBER 及客户端自行指定其他域均返回 403。穿过网关登录后可查询 TEAM_A 本域身份及审计。 |
| 暂停、恢复、重启 | 暂停后原票返回 403，恢复后原票返回 401。新登录读取的修订号由 2 变为 4。重启 MEMBER 后旧票仍被拒绝，新登录可用。再次查询确认三张业务表在 CONTROL 为空，在 MEMBER 非空。 |
| 单域故障恢复 | 使用临时内存卷单独运行 CoordinationLiveTests，H2 和两种真实数据库共 3 项通过。双 JVM 租约到期后 MySQL 约 51 ms、PostgreSQL 约 19 ms 接管。两库各 3 次投递、2 个预期副作用、2 次确认。 |

## 全量统计

修复前服务端 1079 项，1070 通过、9 跳过。修复后启用临时 MinIO，服务端 1079 项中 1071 通过、8 跳过，依赖模块另有 5 项通过。两轮均无失败或错误。角色与凭据 13 项已包含在第二轮通过数中。

默认跳过的 8 个测试条目包含 3 组已独立执行的套件。RealmMigrationLiveTests、RealmDirectoryLiveTests、CoordinationLiveTests 展开数据库参数后分别为 4、2、3 项，全部通过。其余 RemoteSensitivityLiveTests 和 GovernanceMigrationLiveTests 不属于本次 Realm 验收，未单独运行。此次不验证生产网络、网关高可用或线上滚动发布。

## K8s 双域隔离与滚动切换

基于 `a7cf4ac`，使用独立临时命名空间和仅限该命名空间的服务。未改现网发布清单、镜像标签、路由或数据。使用已有镜像作为 Java 17 运行环境，实际启动只读挂载的新 JAR，构建时移除默认数据库和认证配置。上传前后核对 SHA-256 为 `c4644228ffac541552a6bcf7fc001e72fd3ae94dda09f99bb9b19abdc5cc6bb5`。本次不验证新镜像发布。

- Kubernetes v1.33.4，amd64。PostgreSQL 16.16 临时实例，新建三个库并分别执行 23 个 Flyway 迁移。CONTROL 使用注册库，两个 MEMBER 各用专属业务库及单独的注册库只读账号。
- 2 GiB Longhorn RWX 临时卷。两个 MEMBER 只挂载各自仓库子目录及只读 JAR，测试密钥按 Pod 独立注入。使用内部 Nginx 和一次性证书，入口和上游均验证 TLS。
- 通过网关分别登录并核对服务发现和本域审计。客户端指定其他域返回 403，跨域复用两边登录票均返回 401。暂停 A 后该域返回 403，B 继续成功。恢复后 A 修订由 2 升至 4，旧票返回 401，B 始终为 2。
- A 创建 Paimon 表 `qaonly.orders`。A 的 Deployment 使用同一构建按 `maxUnavailable=0` 和 `maxSurge=1` 从 node2 切换至 node1。B 位于 node5。切换期间复用两个域已有令牌，各轮询 server-info 24 次，48 次均成功且身份和修订匹配。结果只代表采样窗口。
- 切换后 A 读取表详情返回 200，字段类型仍为 BIGINT。B 读取同一标识返回 404，业务库表记录为 0。A 的 `qaonly.db/orders/schema/schema-0` 仍在，额外写入的探针文件 SHA-256 与切换前一致。CONTROL 目录、授权及敏感类型表仍为空。未写入数据行，不包含行级一致性、跨版本升级或数据库故障恢复验收。
- 首选 PostgreSQL 镜像与 Java 镜像检查在 node4 长时间处于 Pending。改用 node1 上成功启动的 PostgreSQL 16 Alpine 和其他已验证的节点。未修改 node4 配置，未判定该节点的镜像拉取根因。
- 验收后确认临时命名空间和 PV 均已回收，原 Catalog 的就绪副本数为 1。

## 初始化工具与 Helm 验收

对应 FRS-0184、0185、0186、0191。[操作指南](../realm-provisioning.md)列出初始化、部署和重试步骤。

- 使用 JDK 17 和 V23 JAR，在临时 MySQL 8.0 和 PostgreSQL 16 上运行 `scripts/test-realm-init.sh`。CONTROL 和 MEMBER 均可完成切换。同模式重跑返回相同 UUID，错误模式被拒绝。两种数据库的测试容器均在运行后删除。
- `scripts/test-realm-cli.py` 的 4 项测试验证幂等键复用、最新回执、暂停与归档保护、绑定冲突及输入校验。`scripts/test-realm-helm.sh` 覆盖原 SINGLE、CONTROL、独立 PVC 和对象存储配置的模板渲染，以及缺少证书、错误域名、保留 key 等错误输入。对象存储仅验证模板。
- Kubernetes 隔离命名空间使用 git-9be869e 的 amd64 镜像和 PostgreSQL 16。脚本初始化三个库，Helm 3.14 安装一个 CONTROL 和两个 MEMBER，每域独立 TLS 网关、只读注册账号和 1 GiB Longhorn RWX 卷。两域重复注册均保持 PROVISIONING 修订 1，首次及重复激活均返回 ACTIVE 修订 2。
- BETA 首次安装时镜像拉取超过 180 秒的测试等待窗口，上游未就绪时网关返回 502。沿用原参数、PVC 和密钥重试 Helm 成功。两域登录和服务发现返回 200，交叉使用令牌均返回 401，外部域头返回 403。ALPHA 创建的数据库只在本域可见，CONTROL 未生成业务目录。
- 冲突主机名返回 409。暂停的 ALPHA 保持 PAUSED 修订 3，初始化工具拒绝自动恢复。显式由运维恢复后，注册工具返回最新 ACTIVE 修订 4，双域回归通过。
- 已核对临时命名空间及两个 PV 回收，既有 DEFAULT 服务仍有 1 个就绪副本。

## CONTROL 控制台验收

FRS-0184 沿用注册库的运维契约。使用 JDK 17 与本地临时资源，未调整现网部署。

- `bash scripts/test-coordination.sh directory` 在 MySQL 8.0 和 PostgreSQL 16 验证目录为空、两域按 ID 翻页、状态与标识或域名组合查询、百分号字面匹配、非法参数以及业务令牌拒绝。保留原有注册幂等、权限隔离、暂停、恢复、归档及审计断言。
- 在 `lakehouse-rest-console` 运行 `npm test`，168 项通过。新增输入约束、可用操作和超时重试幂等键测试。运行 `npm run build` 后打包，JAR 同时包含业务页面和独立运维入口。
- 使用本地 PostgreSQL 16、Chrome 和打包的 CONTROL 执行 `python3 scripts/test-realm-deployment.py "$JAR" --console`。需提供 Node、Playwright Core（可用 PLAYWRIGHT_MODULE 指向其 index.mjs）及 Chrome（CHROME_BIN）。错误令牌被拒绝，WEB_TEST 登记后展示 OWNER，激活后另一个客户端先暂停，过期操作提示刷新。随后恢复、暂停、输入标识归档成功，归档行只读，状态与域名筛选正确。浏览器本地存储及 Cookie 为空，退出重登和刷新均验证。修复归档后退出仍引用已清空行的问题。
- WEB_TEST 使用临时 UUID 仅验目录操作。独立 TEAM_A 使用真实业务库复验 MEMBER 直连拒绝、TLS 网关登录、审计、暂停恢复、重启与 CONTROL 业务数据隔离。没有由页面创建基础设施。
- 服务端认证、控制台与架构定向回归 39 项通过，另有双库目录 2 项通过。SINGLE 和 MEMBER 均拒绝独立运维页面。控制台静态检查 266 项通过。

### P1 双 Realm 控制台 K8s 验收

基线为 `6959617`。在 Kubernetes v1.33.4 的临时命名空间 `realm-p1-3cm75d` 中使用 Helm 渲染的 CONTROL 和两个 MEMBER，搭配独立 Nginx TLS 网关、PostgreSQL 16 三个独立数据库和两个注册库只读账号。复用集群 Catalog 镜像，在临时 Pod 中通过 PropertiesLauncher 加载本次 JDK 17 构建的三个变更类及内部类和运维静态资源。仓库使用独立 emptyDir。本次验证控制台功能，不覆盖新镜像发布、持久卷或跨节点切换。

- 使用初始化脚本取得两个 MEMBER 的 Store UUID。Chrome 通过本地端口转发访问 CONTROL，错误运维令牌返回 403。页面创建 ALPHA、BETA 后核对列表、域名筛选和各自 OWNER，用对应 OWNER 部署 MEMBER 后在页面激活。两域业务登录与服务发现均通过，修订均为 2。
- 交叉使用业务令牌均返回 401。伪造域头和业务令牌读取运维目录均返回 403。ALPHA 创建的 only_alpha 数据库在 BETA 不可见。暂停 ALPHA 后业务请求返回 403，BETA 原令牌仍可用。恢复后 ALPHA 旧票返回 401，新登录修订为 4，原数据库仍可见。
- 再次暂停并归档 ALPHA，输入错误标识无法确认。归档后页面只读，状态筛选、退出及刷新通过。ALPHA 请求返回 403，BETA 原令牌继续返回 200。注册库核对 ALPHA ARCHIVED v6、BETA ACTIVE v2，操作记录分别为 6 和 2，CONTROL 业务目录为 0。
- 清理前 6 个 Pod 全部就绪且无重启，未创建 PVC。按 UID 核对后删除测试命名空间，再次查询为空。原 lakehouse-rest-server 仍为 1/1。

## 控制台准备 MEMBER 业务库

对应 FRS-0184-03。使用 JDK 17 和本地隔离容器，未操作现网数据库。在线入口和 CLI 复用同一初始化器，部署前参阅[连接数据库](../realm-provisioning.md#连接数据库)。

- `bash scripts/test-coordination.sh directory` 在 MySQL 8.0 和 PostgreSQL 16 分别通过真实 CONTROL HTTP 接口执行。测试连接后目标仍为空库。未授权请求、未批准目标、带参数库名、错误密码、缺少确认、无效旧账号、并发连接、CONTROL 库和已有业务表都被拒绝。原表数据保留，排空后初始化成功。重复初始化和再次测试返回相同 UUID，与 MEMBER_V2 及 guard 标记一致。移除临时库配额标记后拒绝复用。
- `python3 scripts/test-realm-deployment.py "$JAR" --console` 在 Chrome 连接临时 PostgreSQL。修改库名后旧确认失效，重新测试、确认初始化、自动回填、清空密码、重新连接后创建并执行生命周期操作。比对注册库 store_id 和业务库 instance_id，检查服务日志不含输入的两个数据库密码。另复验真实 MEMBER 的 TLS 网关、暂停恢复及重启。
- `bash scripts/test-realm-init.sh "$JAR"` 分别验证两种数据库的 CLI 初始化、重放及模式冲突。远端数据库证书验证参数由 MemberDatabaseTests 核对。本轮数据库均为回环地址，未做外部证书链或线上升级验收。
