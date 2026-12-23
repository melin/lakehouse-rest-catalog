# 新建隔离 Realm

本流程用于空库，适用于一个 CONTROL 和多个 MEMBER，保留原 SINGLE 服务。每域独立数据库、数据库账号、存储、服务和域名。以 TEAM_A 为例，TEAM_B 使用另一套资源和 key 重复 MEMBER 步骤。先读[版本切换门禁](frs/realm-gateway.md)与[任务配额](frs/realm-work.md)。

## 初始化空库

准备 Python 3.9+、JDK 17、同版本可信的可执行服务端 JAR。配置 JAVA_HOME。运维脚本解压 JAR 内依赖和迁移到临时目录，需约 1 GiB 空间。脚本不安装 Python 依赖。

DBA 在 MySQL 8.0.16+ 或 PostgreSQL 新建专属空库和独立业务账号。账号需具备建表、迁移及写入权限，PostgreSQL 使用 public schema。先停用并排空全部旧账号。全新环境可使用已锁定的初始化专用账号。脚本不创建或锁定账号，也不修改已有业务库。迁移期间禁止其他客户端写入。

在受控运维进程中注入 `LAKEHOUSE_DB_URL`、`LAKEHOUSE_DB_USERNAME`、`LAKEHOUSE_DB_PASSWORD`、`REALM_DBA_USER`、`REALM_DBA_PASSWORD`。URL 使用无账号信息的 JDBC 地址，指定目标库；业务账号和 DBA 分离。按[门禁要求](frs/realm-gateway.md)为 DBA 配置权限。每次只向本次进程提供对应库的凭据。

```sh
JAR=lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.1.0-SNAPSHOT.jar
python3 scripts/realm.py init --jar "$JAR" --mode CONTROL \
  --database catalog_control --legacy retired_control

# 切换上述环境变量，指向 TEAM_A 的独立空库
python3 scripts/realm.py init --jar "$JAR" --mode MEMBER \
  --database catalog_team_a --legacy retired_team_a
```

脚本校验目标库名后执行 Flyway 至 V23，MEMBER 再执行 realm-member.sql 和 realm-work.sql，最后通过对应方言的切换脚本进入 CONTROL_V2 或 MEMBER_V2。输出 JSON 中的 storeId 是该物理库 UUID。对已完成的同模式库重跑会校验并返回原 UUID。拒绝直接接管已有 DEFAULT 库、转换模式或修复不完整迁移。若 DDL 部分成功或门禁失败，先由 DBA 核实状态，按切换手册处理，不得跳过门禁手工改标记。初始化后及时移除运维环境的 DBA 凭据。

## 注册和首次激活

1. 按 [Helm 指南](../deploy/helm/lakehouse-catalog/README.md)部署 CONTROL。为每个域建立独立的注册库只读用户，只授予连接权限以及 lakehouse_realm_directory、lakehouse_realm_route 的 SELECT。
2. 通过受控通道访问运维服务。以下命令在独立终端执行，默认仅绑定本机回环。
   ```sh
   kubectl -n "$NS" port-forward svc/ops-catalog 18080:8080 --address=127.0.0.1
   ```
3. 通过受保护的环境变量注入 REALM_OPERATOR_TOKEN。STORE_ID 使用 MEMBER 的初始化输出。远程连接只允许 HTTPS，可用 `--ca` 指定 CA 文件。工具不转发重定向。
   ```sh
   python3 scripts/realm.py register --control http://127.0.0.1:18080 \
     --key TEAM_A --host a.catalog.example.com --store "$STORE_ID"
   ```
4. 用回执中的 instanceId 和 realmId 拼出 OWNER，按 Helm 指南安装 MEMBER、网关和 TLS 证书。确认配置、卷和管理员归属，再激活。
   ```sh
   python3 scripts/realm.py register --control http://127.0.0.1:18080 \
     --key TEAM_A --host a.catalog.example.com --store "$STORE_ID" --activate
   ```

同一工具使用相同的注册参数生成稳定的幂等键，先读注册回执，再 GET 最新状态。只有 PROVISIONING 且修订为 1 才发起首次激活。已激活的重试不会再次递增修订，已暂停或归档的域不会恢复。其他工具注册的同名域可能返回 409，请核对原绑定和操作回执，不要重新分配 UUID。

## 检查命令

```sh
python3 -B scripts/test-realm-cli.py
bash scripts/test-realm-helm.sh
bash scripts/test-realm-init.sh "$JAR"
```

最后一项使用 Docker 临时 MySQL 和 PostgreSQL 实例。运行完自动移除本次容器。

## 使用 CONTROL 控制台

完成业务库初始化后，可以通过控制台替代上面的注册和激活命令。使用相同的端口转发，打开 [本机运维入口](http://127.0.0.1:18080/console/)。远程访问须走受控 HTTPS 通道，勿将 CONTROL 暴露给普通用户。SINGLE 和 MEMBER 仍使用原业务控制台。

1. 输入 CONTROL 的运维令牌。无需业务账号或域头。令牌仅留在当前页面内存，退出或刷新页面后需重新输入。
2. 点击「创建 Realm」，填写大写标识、MEMBER 初始化返回的 storeId 和唯一小写网关域名。此操作仅登记目录，状态为待激活，不会创建数据库、域名或工作负载。
3. 从列表复制 OWNER（instanceId 与 realmId 以短横线连接），按 Helm 指南部署 MEMBER。核对业务库、仓库、网关和管理员后再点「激活」。激活本身不探测基础设施。
4. 列表按标识或网关域名搜索，可筛选状态、翻页和刷新。运行中的域先暂停才能归档。恢复会提高修订，旧票不会再次生效。暂停不会自动撤销已下发的云凭据或停止已开始的任务。
5. 归档前排空任务并完成备份。待激活或暂停的域输入完整标识确认归档。归档为终态，保留记录和业务数据。
6. 版本冲突时刷新列表，核对最新修订后再操作。超时可在当前页面重试同一请求，页面重载后先查目录，避免盲目重复写入。
