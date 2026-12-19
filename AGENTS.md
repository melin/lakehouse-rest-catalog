# AGENTS.md

给在本仓库里干活的编码代理看的操作说明。**人类读者请先看 [`README.md`](README.md)**——
它更完整；本文只写「代理必须先知道、且不知道就会做错」的东西。

> 本仓库所有文档、注释、提交信息都是**中文**，注释风格是
> **解释「为什么」而不是复述「做了什么」**（见第 7 节）。

---

## 0. 一句话

用 Spring Boot + JPA 实现 **Apache Paimon 的 REST Catalog API**、**Apache Paimon 的
REST Management API**（RBAC 管理面）与一个 **Vue 3 管理控制台**；另有 Spark SQL 语法扩展，
用 SQL 管理主体、角色与授权。

四个对外面 + 一个界面 + 一份接口文档（记牢这几个基址，改动都要落在对应面上）：

| 面 | 基址 | 规格来源 | 鉴权 |
| --- | --- | --- | --- |
| Catalog API（数据面） | `/v1/{prefix}/...` + `/v1/config` | `spec/rest-catalog-open-api-paimon.yaml` | `lakehouse.rest.auth.*` |
| **Lance Catalog API** | **`/lance/v1/...`** | Lance Namespace REST spec（副本已入库：`spec/lance-namespace-rest-openapi.yaml`，54 个 operation；设计见 `docs/lance-rest-catalog-design.md`） | 同上，**且必须同时登记在认证与授权两条拦截器的路径清单里**（`WebConfig` 两处各一行，漏一处就是整个面不判权且无测试发现） |
| Management API | `/api/management/v1/...` | Paimon REST Management API：`spec/rest-management-open-api.yaml`（官方只覆盖 `permissions` 3 个；扩展端点的形状源自已移除的 Polaris 规格） | 同上 |
| Console API + OAuth | `/api/console/v1/...`、`/api/catalog/v1/oauth/tokens` | 自有（`docs/console-auth.md`） | 同上（登录端点豁免） |
| 控制台界面 | `/console/`（SPA 深链回退 `index.html`） | — | 开关 `lakehouse.rest.auth.console.required` |
| 接口文档 | `/doc.html`（阅览页）、`/v3/api-docs/**`（原文） | knife4j-next 5.7.9 扫控制器生成 | **不鉴权**——阅览页公开，端点仍各自判定（`ApiDocEndpointTests` 钉住） |

---

## 1. 硬约束（违反会坏构建或坏部署）

1. **JDK：构建、测试和服务端运行统一使用 17。** Maven 在 validate 阶段检查运行 Maven 的 JDK。
   - **服务端运行时必须 17，不能 18+**：JDK 18 的 `InetAddress` 解析器 SPI（JEP 418）
     撞上 `paimon-s3` 插件包的多版本 jar 布局 → `PluginFileIO` 切过类加载器后，那块作用域里
     **任何** `InetAddress` 解析都抛 `ServiceConfigurationError` → 对象存储的表写不出 schema /
     快照。症状：「S3 表建得出来、REST 读写也正常，桶里却没有 `schema/` 与 `snapshot/`」。
     `Dockerfile`（运行镜像）钉 17 就是为了这条，机理详见其顶部注释与 README 第 6 节第 21 条。
   ```bash
   JAVA_HOME=$(/usr/libexec/java_home -v 17) mvn test   # 测试（macOS；通用写 /path/to/jdk-17）
   JAVA_HOME=/path/to/jdk-17 mvn -pl :lakehouse-rest-server spring-boot:run   # 起服务端
   ```
2. **仓库里没有 Maven Wrapper。** 没有 `mvnw`、没有 `.mvn/`。README 与 `docs/console.md`
   里多处写的 `./mvnw` 在本仓库**跑不起来**，一律换成系统 `mvn`（3.9+）。
   **镜像里也没有 Maven**：`Dockerfile` 只装预先构建好的 jar，所以「没装 Maven 就用
   Docker 构建」这条退路不存在——构件必须在宿主机或 CI 上先 `mvn package` 出来。
3. **ANTLR 运行时版本必须精确等于目标 Spark 自带的版本**（现钉 `4.9.3`，对应 Spark 3.5.9）。
   写高了会把 Spark 的 `antlr4-runtime` 顶掉，症状是**整个会话连 `SELECT 1` 都解析不了**
   （`Could not deserialize ATN with version 3 (expected 4)`）。改 `spark.version` 时
   同步核对根 `pom.xml` 的 `antlr.runtime.version`。
4. **两个父 POM ＝ 两个依赖世界。根聚合器刻意不继承 `spring-boot-starter-parent`。**
   根 `pom.xml`（`lakehouse-rest-parent`）是**纯聚合器**，同时是 `lakehouse-rest-spark-parent`
   （Spark 侧聚合，其下再有 common / 3.5 / 4.1 三个模块）与 `lakehouse-rest-optimizer` 的父 POM；服务端那套（core / storage / protocol-paimon / server）
   挂在 `lakehouse-rest-spring-parent` 下，**由它**继承 Boot 父 POM。合并的后果：Boot 的
   `dependencyManagement` 会把 Spark 侧的 Jackson 2.15.2 抬到 2.21.x、替换 netty/jersey，
   Spark 模块直接坏。**不要把 Boot 提为根聚合器的父。**
   两条附带约束：

   - **`<relativePath>` 不用写——五个服务端模块的目录就嵌在 `spring-parent/` 里面。**
     子目录到父 POM 的距离是默认值：`../pom.xml` 恰好就是 `spring-parent/pom.xml`。
     反过来才是坑：若把它们放成仓库根下的**平级兄弟**目录，就必须显式写
     `<relativePath>../lakehouse-rest-spring-parent/pom.xml</relativePath>`——默认值会解析到
     根聚合器，那里没有这个 artifactId，Maven 便回退去远程仓库找，**离线构建（`-o`）直接失败**。
   - **`-pl` 一律带冒号：`-pl :lakehouse-rest-server`。** `-pl` 收的是
     `[groupId]:artifactId` 或**相对路径**，裸名字按后者解析。模块挪进 `spring-parent/` 之后
     `-pl lakehouse-rest-server` 直接报
     `Could not find the selected project in the reactor`。带冒号的写法只看坐标、
     与目录层级无关，所以 `-pl :lakehouse-rest-spark-3.5` 也照样写（Spark 目录确实还在根下）。
   - **共享依赖放 `spring-parent` 的 `<dependencies>`，但 `paimon-core` 不进。**
     服务端共用 webmvc / data-jpa / validation / lombok，写在 `spring-parent` 里；
     `paimon-core` 一旦也写进去，`core` 会连带拿到 Paimon，enforcer 立刻红（见第 10 条）。
5. **`sql/schema-mysql.sql` 是生成物，不要手改**（`scripts/gen-mysql-ddl.sh` 从 JPA 实体生成，
   29 表 / 26 唯一约束 / 33 索引，下次生成会覆盖）。PostgreSQL 同源生成物 `sql/schema-postgres.sql`
   由 `scripts/gen-postgres-ddl.sh` 生成（29 张表，唯一约束内联、自增列用 `identity`）。
   **改了实体就必须重跑对应生成**，否则启动时 `ddl-auto=validate` 直接失败。
   Flyway 的迁移基线 `db/migration/{vendor}/V1__baseline.sql` 是这两份的**下游派生**
   （`scripts/gen-flyway-baseline.py`，剥建库/切库语句与注释行），改实体后也要一起重跑。
   **但 V1 只在「尚未出现 V2」时可重派生**：V1 内容一变，应用过 V1 的库会 checksum 校验
   失败而拒绝启动，此后改结构只能手写 `V2__xxx.sql`（脚本对此有硬保护，见 README §2.1）。
   进入这个阶段后**脚本的两条路径会分叉**：写路径拒绝运行（exit 2），`--check` 降级为
   信息性跳过（exit 0）——因为「V1 与快照是否逐字一致」此时本就不再成立，而新列与快照的
   一致性改由 `FlywayBaselineTests` + `verify-console.py` 第 22 组守。
6. **构建服务端 jar（含控制台）用 `clean package`，不要裸 `package`。** 控制台产物按内容哈希命名，
   `maven-resources-plugin` 只覆写不删除 → `target/classes/static/console` 累积历次旧产物
   （jar 里出现多个 `index-*.js`）。服务端 POM 已把一次 `clean` 绑到 `initialize` 兜底。
7. **测试分模块跑，不要用 `-Dtest=` 一次性筛全仓。** 两个 Spark 版本模块里没有匹配的测试类时，
   surefire 报 `No tests matching pattern` 并让整个构建 **BUILD FAILURE**（像回归，其实不是）。
   限单模块 + `-Dsurefire.failIfNoSpecifiedTests=false`：
   ```bash
   mvn -o test -pl :lakehouse-rest-server -Dtest=StaticCredentialApiTests -Dsurefire.failIfNoSpecifiedTests=false
   ```
8. **Spark 的 `spark.sql.extensions` 只能「包装」，不能「改写」语法。** Spark 3.5 的
   `SqlBase.g4` 没有兜底分支，本模块自带一份只描述管理语句的小语法，「能否整句匹配到 EOF」
   成功才接管，失败原样交回原生解析器。**管理语句的识别依据是语法，不是字符串前缀。**
9. **Spark 模块里被 Scala 引用的 Java 类型不能写成 `record`。** IDE 混合编译让 scalac 直接
   解析 Java 源码取签名，而 Scala 2.12 的 Java 解析器不认识 `record` → 这些类型在 IDE 里
   整体消失（`value X is not a member of object ...`，连带 lambda 报 `missing parameter type`）；
   Maven 不受影响（`sendJavaToScalac=false`，scalac 读的是 class 文件），于是「Maven 绿、IDE 红」。
   被 Scala 摸到（**按名字或靠返回值推断都算**，如 `client.listCatalogs().asScala.map { c => c.name() }`）
   的类型一律写普通静态嵌套类，见 `ManagementApiClient` 里五个摘要类型及其上方注释。
10. **模块依赖方向由 maven-enforcer 守着，破方向即构建失败。** 四条不变量：
    `core` 不含任何表格式依赖（`org.apache.paimon:*` / `org.apache.iceberg:*` 一律禁止）；
    三个协议面（`protocol-paimon` / `protocol-iceberg` / `protocol-lance`）**两两互不依赖**；
    `iceberg-core` 只准出现在 `protocol-iceberg`；`protocol-lance` **不引任何 Lance / 格式库**
    （manifest 由客户端写，服务端只做元数据）。
    合法依赖图：`core ← storage ← protocol-paimon / protocol-iceberg / protocol-lance ← server`
    （箭头读作「被谁依赖」），
    `spark` / `optimizer` 不参与这条链。三个容易踩的点：
    - **`searchTransitive` 的默认值是 `true`**（查整棵依赖树），`core` / `storage` /
      `protocol-paimon` 靠它拦住「传递依赖里混进格式库」。但 `server` 必须显式写
      `<searchTransitive>false</searchTransitive>`——可执行模块最终要**经由**
      `server → protocol-iceberg` 传递地拿到 `iceberg-core`，查整树会把自己误杀。
    - **`storage` 的 `paimon-core` 必须 `<optional>true</optional>`。** 它是唯一允许依赖
      Paimon 的非协议模块，而 `searchTransitive=true` 会把它传给 `protocol-iceberg`——
      那个面自己的规则于是把自己误杀。它对外只暴露「路径 + 文本」，optional 才是它真正的
      语义（见 `StorageFileAccess`）。
    - **「某模块要用 Paimon 类型」几乎总是分类问题，不是加依赖问题。** 往 `core` 加 Paimon
      依赖是最典型的方向性错误；正确做法是把那个类型挪到 `protocol-paimon`。
      具体的六处偏离（哪些类实际落在哪、为什么）见
      [`docs/maven-module-design.md`](docs/maven-module-design.md) §8.1。

11. **Java 架构边界由 server 测试目录的 `architecture/` 检查。** ArchUnit 只作为测试依赖。
    - `LayerArchitectureTests` 检查实体、仓储、服务、DTO 和控制器的直接依赖。控制器直接访问仓储的存量依赖按类对登记。
    - `ProtocolIsolationTests` 按构建产物识别 core，按包检查 Paimon、Iceberg、Lance 协议隔离。保留 Maven Enforcer 对依赖树的检查。
    - `GovernanceArchitectureTests` 检查引擎和格式隔离、扫描内核及跨业务分组的循环依赖。分组依据包名和类名前缀，新增治理能力或改名时检查 `Capability` 映射。公共基础设施和未匹配的类不参与环路计算。
    - 存量类对消失时同步删除相应例外。新增依赖触发失败时检查调用方向，避免整包豁免或自动刷新基线。

---

## 2. 命令速查

```bash
# ---- 构建 / 测试（JDK 17）----
JAVA_HOME=$(/usr/libexec/java_home -v 17) mvn -o -DskipTests clean install   # 全量（18 个模块，含 enforcer 校验）
JAVA_HOME=$(/usr/libexec/java_home -v 17) mvn -o -DskipTests -pl :lakehouse-rest-server -am clean package
                                                # 只要服务端 jar（-am 会连上游 core/storage/三个协议面一起构建）
JAVA_HOME=$(/usr/libexec/java_home -v 17) mvn -o test        # 全量测试（含前端构建，见第 8 节陷阱 8）
JAVA_HOME=$(/usr/libexec/java_home -v 17) mvn -pl :lakehouse-rest-server -am -Dfrontend.skip=true \
  -Dtest=LayerArchitectureTests,ProtocolIsolationTests,GovernanceArchitectureTests,ScanKernelBoundaryTests \
  -Dsurefire.failIfNoSpecifiedTests=false test
./scripts/test-server.sh                                     # 只测服务端：跳过前端，约 20 分钟（推荐）
./scripts/test-server.sh -Dtest=ScanCallbackAuthTests        # 单跑一个类 / 通配

# ---- 容器镜像（Dockerfile 只装 jar、不编译，见第 8 节）----
docker build -t registry.cn-hangzhou.aliyuncs.com/melin_1204/lakehouse-rest-catalog:1.0.0 .                   # 当前架构
./scripts/build-image.sh                                     # amd64 + arm64（多架构）

# ---- 本地起服务（h2 profile 免 MySQL）----
java -jar lakehouse-rest-spring-parent/lakehouse-rest-server/target/lakehouse-rest-server-1.0.0.jar \
  --spring.profiles.active=h2 --server.port=8080
open http://127.0.0.1:8080/console/        # 默认账号密码 admin/admin
open http://127.0.0.1:8080/doc.html        # 接口文档，阅览页不需要登录

# ---- 端到端验收（都要先有一个运行中的实例）----
BASE=http://127.0.0.1:8080 ./scripts/api-sweep.sh            # Catalog API 全部 60 个 operation
BASE=http://127.0.0.1:8080 ./scripts/management-sweep.sh     # 管理面扩展端点 + 权限端点
./scripts/e2e-spark-sql.sh                                   # 自起 h2 实例，跑 Spark 四件套
./scripts/e2e-flink-sql.sh                                   # 自起 h2 实例，Flink 1.20 与 2.3 各跑 Paimon + Iceberg
./scripts/e2e-keycloak-sso.sh                                # 真实 Keycloak（脚本头部有 docker run）：登录→建主体→拿角色→换票，65 项
SERVER_IMAGE=... SCANNER_IMAGE=... ./scripts/e2e-sensitivity-scan-k8s.sh
                                                             # 真集群：服务端与扫描 Job 都在集群里，验提交→拉起→回调→收尾→取消（42 项）
BASE=... CLIENT_ID=... CLIENT_SECRET=... STATIC_TOKEN=... ./scripts/sweep-console-auth.sh
cd lakehouse-rest-console && BASE=... CLIENT_ID=... CLIENT_SECRET=... npm run check:login

# ---- 代码生成 / 文档校验（改规格或实体后）----
PYTHON=/path/to/python3 ./scripts/build-console.sh        # 单独重建前端→校验（含产物新鲜度）
                                                          # （出 jar 时前端已由 mvn package 构建，这条是便捷入口）
python3 scripts/verify-console.py                         # 只校验不构建（多解释器时用 PYTHON=...）
python3 scripts/gen-management-contract.py                # 重生成 docs/management-api-contract.md
python3 scripts/verify-management-contract.py             # 反解文档与规格逐行比对
python3 scripts/verify-spark-sql-doc.py                   # Spark SQL 文档 ↔ 语法文件/PermissionDtos/客户端
python3 scripts/verify-k8s-manifests.py                   # K8s 清单
python3 scripts/verify-lineage-doc.py                     # 血缘文档 ↔ 控制器映射 / 配置键
python3 scripts/verify-lance-endpoints.py                  # Lance 面：规格副本 ↔ 控制器 ↔ 授权登记
./scripts/gen-mysql-ddl.sh                                # 重生成 sql/schema-mysql.sql
./scripts/gen-postgres-ddl.sh                           # 重生成 sql/schema-postgres.sql（PostgreSQL）
/opt/homebrew/bin/python3.11 scripts/gen-flyway-baseline.py --check   # 基线是否与快照漂移（出现 V2 后改为信息性跳过）
```

- 这些 Python 脚本除 `verify-lineage-doc.py` 外都解析 OpenAPI 规格，依赖 **PyYAML**
  宿主机常有多个解释器，装了 PyYAML 的未必是默认那个——用
  `PYTHON=/path/to/python3 ./scripts/xxx.sh` 指定。
- `-o`（离线）在依赖已缓存时可用。
- **`-pl` 一律写成 `-pl :artifactId`。** `-pl` 收的是坐标或**相对路径**，裸名字按后者解析；
  服务端四个模块嵌进 `lakehouse-rest-spring-parent/` 之后，`-pl lakehouse-rest-server`
  会直接报 `Could not find the selected project in the reactor`（另见第 1 节第 4 条）。
- `api-sweep.sh` / `management-sweep.sh` 会建库建表再清理，**要求目标实例是初始状态**。

---

## 3. 仓库地图

```
pom.xml                      lakehouse-rest-parent：纯聚合器（spring-parent + spark + optimizer）
lakehouse-rest-spring-parent/   服务端世界的父 POM（继承 Boot 4.2.0）
  pom.xml                    只有 POM、无源码；<modules> 列出下面七个（相对本文件解析，不带 ../）

  lakehouse-rest-scan-kernel/  敏感识别的纯计算内核（9 个主类 + 1 个边界测试）：探测器 / 打分器 / 校验器 /
                        打码 / 列引用哈希 / 扫描作业协议记录
    ↑ **目录在 spring-parent 里面，父 POM 却是仓库根**（`<relativePath>../../pom.xml</relativePath>`）：
      spring-parent 的 `<dependencies>` 有 spring-boot-starter-webmvc / data-jpa / lombok，
      而这个模块的产物要**同时进服务端进程与集群上跑扫描作业的 Spark 容器**，继承那份依赖
      等于把 Spring 拖进 Spark 容器的类路径（编译期过、运行期 NoClassDefFoundError）。
      它只是 spring-parent 的一个 `<module>`（同反应堆、不拿 ~/.m2 的旧 jar），
      所以 `-f pom.xml -pl :lakehouse-rest-optimizer` **必须带 `-am`**，否则内核不在反应堆里
    ↑ 不引 Spring / JPA / Jackson / slf4j：`ScanKernelBoundaryTests` 把源码当文本查禁用前缀，
      是构建期会失败的断言。依赖方向 `core → kernel`，内核不反向依赖

  lakehouse-rest-core/     与表格式无关的地基（86 个类）——唯一不依赖任何格式库的服务端模块
    config/               RestServerProperties、Bearer 鉴权、授权拦截器、CatalogAccessRules、
                        RequestContext、WebConfig、ClockConfig、JsonContentTypeConfig
    web/                  ConfigController（`/v1/config`）、OAuthTokenController、GlobalExceptionHandler
    service/              CatalogService（catalog 增删改查）、授权判定与 Paimon 权限模型、
                        登录与令牌（AccessToken / Oidc / ClientCredentials / TokenAuthentication）、
                        LoginAttemptLimiter、PermissionManagementService
    domain/entity/        19 个实体（catalog 侧 12 + 管理侧 7）+ AuditedEntity 基类 + JsonConverters
    domain/repo/          19 个 Spring Data 仓储
    dto/                  与规格对应的共享词表：Common / Console / Grant / Permission / Storage /
                        Type Dtos + ManagementEnums + Privilege（生成物）
    support/              Json、ApiException、AuditPrincipal、StorageConfigs、CredentialCipher、
                        Digests、Jwt/Jwks、Paging、Patterns、Values、FileIoType、
                        VendedStorageCredential、ResourceType、Secrets

  lakehouse-rest-storage/  FileIO 构造与仓库文件访问（8 个类）——
                        唯一「非协议面」却允许依赖 paimon-core 的模块（只用它的 FileIO）
    service/              StorageFileIoFactory、StorageRuntimePolicy、StorageCredentialManager
                        及 Default / Noop 实现与 StorageCredentialCache、CatalogFileService
    support/              Paths

  lakehouse-rest-protocol-paimon/   LakeHouse Catalog 协议面（35 个类）
    paimon/web/           9 个控制器（Table / Database / View / Function / Branch / Tag /
                        Partition / Consumer / SemanticView），路径与规格一一对应
    paimon/service/       同名资源的 service，及 TableMetadataService（schema/快照物化）、
                        SchemaChangeService、TableLookup、CredentialService
    paimon/dto/           与 rest-catalog-open-api-paimon.yaml 的 schema 对应的 9 个 DTO 文件
    paimon/support/       Codecs、SchemaSupport、TableDefaults、TableKinds
    ↑ 唯一一个包名比 core / storage / server 多一层 `.paimon` 的模块，理由见第 7 节

  lakehouse-rest-protocol-lance/  Lance 协议面（16 个类）：基址 **`/lance/v1/**`**，不在 `/v1/{prefix}` 下
    lance/web/          5 个控制器：namespace / table / version / tag / 未实现 operation 的兜底（恒 406 + code 0）
    lance/service/      declare / register 两条登记路径、弱存在性检查、storage_options 与凭据下发；
                        LanceVersionService：版本只读 + `managed_versioning=true` 时的版本写；
                        LanceTagService：标签只读代理（不落库、不校验版本存在、写端点仍 406）
    lance/support/      LanceIds：`delimiter` 拼出的 id 解析（catalog 是第一级）与字符白名单；
                        LanceManifest（protobuf，未知字段跳过）+ LanceVersionNaming（V1/V2）+ LanceJsonArrow
    lance/dto/          Lance 契约（snake_case）；错误模型 `LanceErrors` 在 core（22 个 code → 状态码）
    ↑ 不引任何 Lance / 格式库；认证与授权两条拦截器都要登记这个基址，见第 1 节第 10 条

  lakehouse-rest-server/   可执行服务端（39 个类；测试也在这一模块：47 个测试类 + `TestClock` 支撑类）
    LakehouseRestServerApplication.java   启动类（组件扫描按**包**不按 jar，见第 7 节）
    web/                  Management API 4 个（Principal / PrincipalRole / CatalogRole /
                        ManagementCatalog）+ PermissionController；控制台 4 个（ConsoleAuth /
                        ConsoleMeta / ConsoleFile / Optimization）
    service/              RBAC 管理 service、ConsoleMetaService、ManagementMappers，
                        优化调度（Batch / Dispatcher / Job / ConfigResolver / TableOptimization +
                        submit/ 下三个提交器）
    domain/entity|repo/   3 个优化实体 + 3 个仓储（其余实体在 core）
    dto/                  ManagementDtos、OptimizationDtos
    support/              OptimizationOptions、OptimizationStatus
    config/               ConsoleWebConfig、DataInitializer、OptimizationSchedulingConfig
    resources/            application*.yml；static/console/（前端构建产物）。
                        规格副本不再随服务端分发——两份官方 OpenAPI 在仓库根 spec/：
                        console/（前端构建产物，见第 8 节陷阱 1）

lakehouse-rest-console/    Vue 3 + Vite（Element Plus），构建产物直接落进服务端 classpath
lakehouse-rest-spark/      语法扩展（16 条管理语句），一份源码、两个版本产物：
                        shared/src/main/antlr4/  ManagementSql.g4（语法，两版共用）
                        shared/src/main/scala/   AbstractLakehouseRestSqlParser.scala（注入
                        ParserInterface 的共享部分）→ ManagementAstBuilder.scala（语法树 →
                        命令）→ ManagementCommands.scala（13 个 RunnableCommand → HTTP）
                        shared/src/test/         共享测试（两个版本各跑一遍）
                        lakehouse-rest-spark-common/   client/：JDK HttpClient + Jackson 2
                        lakehouse-rest-spark-3.5/  Spark 3.5 / Scala 2.12 / ANTLR 4.9.3
                        lakehouse-rest-spark-4.1/  Spark 4.1 / Scala 2.13 / ANTLR 4.13.1
                        两个版本模块各自只有一个 LakehouseRestSqlParser（4.1 侧补
                        parseRoutineParam），其余代码全部来自 shared/
lakehouse-rest-engine-auth/  引擎侧「拿票 / 续票」（12 个类，纯 Java，不碰 Spark / Flink）：
                        engine/auth/  TokenSource（取票 / invalidate 两方法）、IssuedToken、
                        TokenClient + HttpTokenClient（JDK HttpClient，form-urlencoded）、
                        RefreshingToken（single-flight + 退避 + 「不知道就不能续」）、
                        RefreshingTokens（**进程级**静态表，Paimon 每次刷新数据票都会重建
                        provider，状态放实例字段会变成「目录能读、读表一小时后 401」）、
                        EngineTokenSources（两个消费面共用的装配）、TokenRefreshMetrics、
                        JwtClaims（只读载荷，不验签）、PaimonOAuth2AuthProvider(+Factory)、
                        TokenRefreshException；
                        META-INF/services/org.apache.paimon.factories.Factory 登记 `oauth2`
                        ↑ 部署约束：provider jar 必须与 paimon bundle **同一个 ClassLoader**
                        （Spark 同一处 jars/，Flink 放 lib/），否则只报「找不到 factory」
lakehouse-rest-flink/      Flink SQL 读写 Paimon / Iceberg，一份源码、两个版本（1.20 / 2.3）：
                        shared/src/main/java/…/LakehouseRestFlinkCatalogs.java   两套 catalog 选项
                        shared/src/test/java/…        Paimon 主键更新 / Iceberg 读写（各 3 例）
                        lakehouse-rest-flink-1.20/   Flink 1.20.1 + Paimon 2.1.0 + Iceberg 1.11.0
                        lakehouse-rest-flink-2.3/    Flink 2.3.0 + Paimon 2.1.0（2.2 连接器）+ Iceberg 1.12.0
lakehouse-rest-optimizer/  表优化执行体（被 k8s 提交起来跑，不经服务端 classpath）：
                        PaimonProcedures / IcebergProcedures / LanceProcedures、TableOptimizerJob、
                        OptimizerOptions、OptimizationApiClient
deploy/kubernetes/      单文件三文档：configmap / deployment / service（有独立 README；
                        Namespace 由使用方 `kubectl create namespace` 预先创建，不在清单里）
spec/                   三份 OpenAPI 规格的仓库副本（不随服务端分发）：
                        rest-catalog-open-api-paimon.yaml / -iceberg.yaml /
                        rest-management-open-api.yaml（Paimon 官方 REST Management API）
sql/                    MySQL / PostgreSQL 建表快照（生成物：schema-mysql.sql / schema-postgres.sql，
                        给人执行；Flyway 迁移基线是它们的下游派生，随 jar 走，见 server 的 db/migration/）
scripts/                验收 / 生成 / 校验 / 镜像构建脚本
docs/                   37 份设计文档（另有十一份配套效果图 HTML）
```

服务端四模块的**类数**：core 117 · storage 9 · protocol-paimon 38 · server 46（共 210）。
core / storage / server **共用同一个包树**（`io.github.melin.lakehouse.rest.*`），所以「按包扫描」
的 Spring 组件扫描与 JPA 实体扫描在拆分前后**行为完全一致**，搬类不需要改任何 `import`——
编译通过本身就是搬对了的证据（详见 [`docs/maven-module-design.md`](docs/maven-module-design.md) §8）。
**例外是 Paimon 协议面**：它独占 `rest.paimon.{web,service,dto,support}` 子树，与 core 的
`rest.{dto,service,support,web}` 平级而不重合，为的是给 Iceberg 面留出对称的
`rest.iceberg.*`（见第 7 节最后一条与设计文档 §11）。`rest.paimon.*` 仍是主类所在包的子包，
组件扫描照旧覆盖。
包名与 artifactId 的 `lakehouse` 对齐，各协议面再加一层格式子包。包名是对外契约级改动
（`spark.sql.extensions`），动它之前先看设计文档 §10 的判据。

`docs/` 读哪份：

| 文档 | 什么时候读 |
| --- | --- |
| `catalog-api-endpoints.md` | Catalog API 的端点、基址、前缀、授权映射；**两个协议面各一章**——Paimon 的 60 个与 Iceberg 的 30 个（含 5 个不声明的、各端点的成功码、错误模型） |
| `management-api-overview.md` | Paimon 官方权限端点与服务端扩展端点落在哪几个控制器、易读错的语义 |
| `management-api-contract.md` | **存档**（勿手改）：由已移除的 Polaris 管理规格生成的字段与权限枚举；catalog role 与 64 项 privilege 已不存在 |
| `data-model.md` | 改实体 / 看 37 张表划分、摘要列与审计列的理由、实体与仓储分在哪两个模块、Iceberg 协议面新增的 9 个列（§1.1）、血缘三表（§2.3） |
| `table-optimization.md` | 改表存储优化：三层配置合并、批次与调度游标、组批与提交、前后指标；**三种表格式共用一套策略表与批次表**，参数键与动作能力按格式分派（§2.5 是 Iceberg 的对应物，§6.5 是执行侧差异，Lance 见 `lance-table-optimization-design.md`） |
| `optimization-multi-instance-design.md` | 多副本部署优化调度 / 排查「同一任务被两台机器发起」（**已实现 P0 + P1**，偏差见其 §13）：现状审计（出批与提交已有 CAS，收尾、崩溃回收、配额闸门、手动入口四处没有）、三类重复的实际后果、租约表 + 代理（fencing）提交租约 + 终态收尾 CAS、锁顺序与事务拆分、部署七条前提、双实例验收 SQL |
| `lease-fencing-idempotency-design.md` | 评审「租约能否真的保证至多一次」/ 排查「抢到租约仍并发」「有 fence 仍被旧代覆盖」（**已实现 P0–P3**，outbox 默认关闭）：上一行的加固——那篇靠各处 CAS 保正确、租约只降噪，本文把租约升为第一道闸门。五条不变量（DB 时间 / 每次执行唯一 owner / 续租是 CAS 且失败即停 / fence 只在易主 +1 / 外部副作用用业务键幂等）+ 现状判定（I4 已对、I1–I3 缺、I5 只差 outbox）、租约状态机与迁移矩阵、三张表草案（含「哪张不用新建」）、取时两形态（PG `now()` 是事务开始时刻，必须 `clock_timestamp()`）、P0–P3 与三类故障注入验收、落地记录（代码对应 + 偏差 + 用例） |
| `catalog-execution-cluster-design.md` | 给 catalog 配执行集群 / 评审该方案（**已实现**，偏差见其 §15）：配置从 `optimization.*` 下移到 catalog、kubeconfig 逐 context 解析（`exec:` 硬拒）、探活五问与状态机、fabric8 要点（禁 autoConfigure 回落、client 缓存必关、AKS scope 用 AKS 的 audience 而不是管理面）；**批次策略一张表两组**（表优化 vs 敏感识别各一套 + 各一组 Spark 参数 JSON 列，不进 `config_hash`）——**M5 的配置层 / 前端 / 迁移（V2）/ 守卫已落地；「真正执行扫描」与 `*SparkConf` 下发随敏感识别下推路线（该稿 P4）待做** |
| `event-framework.md` | 加事件 / 接 listener：10 类 45 个领域事件与触发点、与 Polaris 枚举的映射、`audit_event` 表、发布监听链路、按监听器的类别/类型订阅、增量拉取契约（`?since=` / `?category=`）与不发清单 |
| `generic-table-design.md` | parquet / orc / lance / vortex 纳入目录（**设计稿，未实现**）：格式能力矩阵、`table_kind` 方案取舍、端点与权限、Spark 接入、影响面与风险 |
| `metrics-design.md` | 加指标 / 接 Prometheus / 排查「指标太贵」：**设计稿，未实现**——Polaris telemetry 的事实基线（四类来源、realm 基数闸门、SLO 桶、Iceberg 用量报告与运维指标的区别）、`lakehouse.*` 指标目录与基数预算（<1500）、标签黑名单与 catalog 折叠规则、切面替代逐端点 `@Timed`、管理端口暴露与 ServiceMonitor、告警/看板示例、`verify-metrics-doc.py` 一致性校验 |
| `lineage-design.md` | 做 Spark SQL 血缘 / 评审血缘方案：**服务端、控制台与 Spark 侧抽取器（3.5/4.1）都已实现**——为什么在引擎侧抽而不是服务端重解析（五个错法）、为什么必须 `analyzed`（CTE 要再跑一次 optimizer）、参考实现 `kyuubi-spark-lineage` 的机制拆解（属性集下推 / 16 行节点规则 / `__count__` 等三个占位属性 / 表名归一化 / 六个短板）与我们改的 10 处、归一化模型（`~` 前缀、五种列 `kind`、视图口径）、上报契约（幂等 / 异步 / 队列满丢弃）、run 与边两张语义不同的表、图查询（环、`depth`、`truncated`）、展现（分层布局 / Canvas LOD / 折叠 / 列级虚拟列表 / 性能预算）、前端落地视角（§9.11–9.14：组件清单与 0 新增依赖、表详情页「血缘」页签集成、数据流；效果图 `docs/lineage-mockup.html` 五个状态）与配置；**只做 Spark，Flink 不做** |
| `maven-module-design.md` | 改模块划分 / 加模块 / 动对外名字（再加一个格式面照 §5 的顺序与 §12 那份清单走）：依赖图、两条父 POM、三条 enforcer 不变量、对外名字清单与判据（§4 / §10）、类的实际落点（§8） |
| `spark-sql-reference.md` | 语句级参考（第 10 节示例会被测试真跑） |
| `spark-sql-extension.md` | 改 Spark 扩展：做法、两个约束、测试分层 |
| `spark-paimon-rest-e2e.md` | Spark 经本服务端建表：连接配置、可执行 SQL、报错对照、三种非 Paimon 表（Format / Object / Lance）的读写边界（§4.4） |
| `spark-iceberg-rest-e2e.md` | 让 Spark 通过本服务端建 **Iceberg** 表：`spark.sql.catalog.*` 配置（含 `rest.auth.type` 与 `scope=PRINCIPAL_ROLE:ALL` 两个坑）、可执行 SQL、与 Paimon 那套的差异对照、一期不做的 9 个端点会怎么撞上来（含 **CTAS 受 `transactions/commit` 缺失影响**）。**三层都已实测**：协议层、官方 Java 客户端层、Spark 引擎层（`IcebergTableDdlTests`）；第 4 节记着跑出来的四条边界（CTAS / `RENAME TO` 不带 catalog 前缀 / 元数据表不能用四段名 / decimal 规范化） |
| `spark-lance-rest-e2e.md` | 让 Spark 通过本服务端读写 **Lance** 表：`impl=rest` 的七个配置项（`delimiter` / `parent` / **`single_level_ns=false`** 各自不配会怎样）、可执行的 SQL（含 `OPTIMIZE` / `VACUUM` 两条 parser 级命令的三条语法规则）、**§3 的能力边界：这一面没有服务端建表、也没有 `DROP TABLE`**（清理用 `deregister`）、§4 两侧各自写了什么（V2 版本命名、manifest 是带 footer 的**容器**、`Field` 已无 `type`）、§5 类路径上 arrow 两份（以及 0.4.0 才有的 `NamedArgument` 两份）的坑、§6 报错对照。**Spark 引擎层已实测，3.5 与 4.1 各 7 例**（`LanceCatalogLiveTests` 在 `shared/`，`scripts/e2e-lance-spark.sh` 两版各跑一遍） |
| `flink-rest-catalog.md` | 让 Flink SQL 读写 Paimon / Iceberg：两个版本模块为什么拆、两套 catalog 选项（`metastore=rest` vs `catalog-type=rest`、`warehouse` 是 prefix、`token.provider=bear`）、实测矩阵、**主键更新必须配 `sequence.field`**（否则同键先后未定义）、缺 Hadoop / `flink-connector-base|files` / JDK17 `add-opens` 的报错对照、Iceberg 无 upsert |
| `catalog-storage-auth-design.md` | 改创建 catalog 页的「存储认证」区块 / 排查「控制台预览 500、引擎却正常」「引擎能读不能写」——**设计稿，未实现（v3）**：主线是 **catalog 自己也是凭据消费者**，六个功能（预览 / 浏览 / 下载 / 分区列举 / 元数据物化 / 删表目录）推出**三条准入线**（服务端读 / 服务端写 / 引擎读写，服务端写是建表写 `schema-<n>` 的必经路径），**三条全过的方式才进表单**；因此 v2 的「用途（只读 / 可写）」被删——票按调用者的 `UPDATE` 签，「环境身份（不在 catalog 存秘密）」也被删——它与「必须能预览」互斥，且 `roleArn` 单独填变成 400；自检升级为**读 + 写两档**（0 字节对象写到 `_lakehouse_probe/` 再删）；来源枚举收成一维五档（`VENDED` / `STATIC` / `LOCAL` / `LEGACY_ENV` / `INVALID`）配存量无损映射；**G2（引擎票恒只读）是前置**：不先做，签发档不许进列表 |
| `engine-token-refresh-design.md` | 排查「作业跑到约 1 小时后 401」「Iceberg 日志每个 TTL 一次 `Failed to refresh token`」「血缘图后半段没有边」，或要设计引擎侧令牌续期（**已实现：P0-1…P2 全部落地**）：先分清**控制面**（主体令牌）与**数据面**（存储凭据，本来就能续，见 `credential-vending-design.md`）；三个断点——Paimon `bear` 只在构造期读票（但 `AuthProvider.mergeAuthHeader` 每请求都被调，钩子一直空着）、Iceberg 默认走 RFC 8693 exchange 而服务端只认 `client_credentials`（**刷新必然 400 且失败后不再重排**）、`ManagementApiClient` 的 `final String` 令牌 + 血缘 fail-open；定案是**服务端加 token exchange + Paimon 自定义 `AuthProvider`**（四个方案的取舍、`RESTTokenFileIO` 每次刷新 `new RESTApi` 所以缓存必须进程级、provider jar 与 paimon bundle 必须同 ClassLoader、`scope=PRINCIPAL_ROLE:ALL` 不是可选项、验收必须把 ttl 调到 90 秒） |
| `authorization.md` | 权限实体链、授权映射、失败关闭的取舍；**多级 namespace 的判定口径在 §2.6**（两条链存的形状不同，按点号拼成路径再比，逐段比会静默不命中） |
| `console.md` | 改控制台 / 排查「页面空列表」：分层、端点契约表、机械校验、加页面清单 |
| `console-table-detail.md` | 改表详情页：页签随**表格式**（表级 `schema.options.type`）伸缩的数据来源（详细信息含字段/分区列表、表目录文件列表、「为什么没有权限页签」）、按需加载与非 Paimon 表不问快照端点、破坏性操作 |
| `table-data-preview-design.md` | 做「数据预览」页签 / 评审预览方案（**两种格式都已实现**，见 §14 里程碑 M1/M2）：为什么不能靠外部引擎、四种读法选型（格式自带 reader / `parquet-avro` 直读 / 嵌入式 DuckDB / 复用优化任务执行器——前三者各有「主键表读出幽灵行」之类的否决理由）、`POST /api/console/v1/tables/{tableId}/preview` 契约、三段式过滤（分区 → 裁文件 → 筛行）、**分区默认锁最新**（有序性判定 / 按文件数预算的级联收敛 / 哈希分区不编「最新」/ 空分区回退 / `partition` 与 `filters` 双通道 / 游标绑定解析结果）、无状态游标、采样与限额的口径（`filesInScope` 与 `filesInTable` 两个分母）、TABLE 级 `SELECT` 判权与 `table.previewed` 审计；配套效果图 `table-data-preview-mockup.html`（右上角可切换四种演示状态，工具行有分区控件与下拉） |
| `row-filter-column-mask-design.md` | 做行过滤 / 列脱敏（行级安全、列脱敏）或评审该方案——**服务端 P0、Spark 引擎侧与 AST 求值器均已实现**（服务端 `DataPolicyApiTests` / `DataPolicyDisabledTests`；引擎侧 `PolicySparkTests`，3.5.9 与 4.1.2 双版本全绿，三个版本差异实测结论见 §9.1.1；求值器 `PolicyExpressionEvaluatorTests` / `PolicyPreviewTests`——预览按策略逐行求值，行过滤读原值、同层 mask 不链式，用户条件落到被脱敏列指名拒绝，分区列举与文件下载维持 403）；**元数据打码已实现**（§7.3：带 mask 时快照 `statistics` 置空、预览分区回显对被脱敏分区列打码、catalog 级文件下载补上收口）；**§13 的七条 SQL 管理语句已实现**（引擎侧 `PolicySqlTests`，3.5 / 4.1 同一份用例；保留字加了 `ROW` / `FILTER` / `MASK` / `POLICY`，参考文档与 `verify-spark-sql-doc.py` 同步）；**`$principal_roles` 已实现**（`PolicyExpressions` 折叠 + `AuthorizationService.principalRoleNames`，引擎/求值器零改动、各留防御分支）；**控制台「数据策略」页签已实现**（表详情新页签 + 结构化编辑器 `TablePolicyPanel`，保存即整份替换、409 不自动重试；verify-console 白名单同步）；**控制台三屏已实现**（总览 `/policies`、向导 `/policies/new`——与页签共用 `src/utils/policyAst.js`、主体试算 dry-run 端点 + 四态横幅）；**P3 两项已实现**（`hiddenColumns` 整列不可见——引擎侧 `PolicyHiddenColumnsRule`：形状判据裁星号 + 显式引用指名失败 + 兜底裁剪，写路径按 `Command` 基类跳过，SQL 的 GET→PUT 原样带回 `PolicySqlCommands.hidden(detail)`，服务端 `hidden_json` 列 + 预览收口 `TablePreviewService.visibleOutput`；`EXPLAIN` 打码——`PolicyOpaque` 恒等包装，物理计划输出 `policy_expr(N literals masked)`）；**P2 两项外部阻塞**（`SupportsAccessControl` 需 Spark 5.0 公开 API、工程无 Trino 模块，升级路径 §14.6），ABAC 出设计草案（§14，未实现）。设计内容：Spark 3.5.9 / 4.1.2 / 4.2.0 的 `spark-catalyst` 里都没有 `RowFilter` / `ColumnMask` / `SupportsAccessControl`（jar 实测），官方 SPIP SPARK-59726 才指向 5.0.0 → 只能靠 `SparkSessionExtensions` 注入；为什么必须用**自定义逻辑节点**而不是裸 `Project`（优化器会把 mask 吃掉或把谓词挪到 mask 下面）；AST 表达式白名单 + `$principal` 占位符（不注册 UDF，两版共用一份源码）；策略下发 TTL 60s 与 **fail-closed**；服务端读路径（预览求值 / 文件下载 / 列统计）各自怎么处理；**能力边界**：凭据一旦下发到客户端，`spark.read.parquet(...)` 直读就是明文，本层拦不住（§7.1）；三家生产实现（Databricks / Kyuubi+Ranger / EMR+Lake Formation）横向对照与**强制等级 L0–L3**（§2.2、§2.3）、Kyuubi #3186 的 DSv2 静默放行教训（§3.4）、**Spark SQL 管理语句的语法设计**（§13：7 条语句进 `ManagementSql.g4`、表达式片段走 `parseExpression` 再按白名单转 AST、`current_user()` 折成 `$principal`、`DROP POLICY` 的会话级防呆）、与 SPIP 的逐条差距清单（附录 A） |
| `console-catalog-detail.md` | 改 Catalog 详情页 / 仓库文件浏览：四页签（概览 / **存储** / 文件列表 / 配置；存储页的口径与来源见 §3.2）、下钻与路径防护、单文件下载、只读取舍、「配置」页的默认表属性（`table-default.*`）编辑与并发冲突处理；建表表单里的默认参数预填（§3.5）与为什么不给 Lance 表建表入口（§3.6）；**「协议与能力」卡片**（§3.1.1：客户端基址、端点清单、不声明支持）以及 Iceberg catalog 下只剩「概览」与「文件列表」两页可用（§9） |
| `console-auth.md` | 配控制台登录：三种登录方式、两个开关的边界、令牌链、**令牌交换（RFC 8693）**、安全考量 |
| `sso-catalog-identity-design.md` | 把平台 SSO 接到 catalog 主体 / 评审「一套用户还是两套用户」（**MVP 已落地**，含控制台五画面：`/identity` / `/group-mappings` / `/identity-audit` 三条新路由）：`TokenAuthenticationService` 三源合流 ⇒ A+C 的桥已通，缺的是供给；身份模型（`sub` vs email、同名本地主体不可劫持、`external_id`）、JIT 幂等与安全默认、组→角色同步的三条不变量与「`groups` 缺失默认不删」、交换侧收尾（audience 收窄、错误分类、引擎模板）、管理端点与 4 个审计事件、15 条测试矩阵、MVP 与 P1/P2 分期；配套原型 `sso-catalog-identity-mockup.html`（五画面） |
| `semantic-layer-design.md` | 做语义层 / 语义模型 / 给 agent 供语义上下文，或评审该方案——**设计稿，未实现**：参照 Polaris 1.7.0 的 Ossie（OSI）语义模型与它的三条社区批评（drift / 复用 / 只存不消费）——格式跟随 Ossie 不发明、模型挂 catalog 不挂 namespace、**引用校验**（source 必须解析到真实表，字段对 schema，建时 fail-closed 读时标 stale）、描述分层（表/列注释是权威源，模型只存增量）；八类使用场景与 text-to-SQL 的四类错误对照（§3）；**agent 上下文包端点 + 只读 MCP + OpenAPI 三通道**（§6）、ai_context 是数据不是指令的注入对策、语义层 fail-open 与策略层 fail-closed 的方向对比（§5.4）、13 条验收断言；配套原型 `semantic-layer-mockup.html`（六画面：列表 / 详情 / 编辑·校验 / 上下文包 / Agent 接入 / 表详情联动） |
| `polaris-capabilities-and-design.md` | 对比 Polaris、看整体设计与已知缺口 |
| `iceberg-rest-catalog-design.md` | 让同一基址、同一份元数据同时服务原生 Iceberg REST 客户端：双协议方案、两套面的差异与代价、catalog 建时区分格式；**已落地的实测记录与与方案不一致的十六处**（§11） |
| `lance-rest-catalog-design.md` | 支持 Lance（Lance Namespace / REST Catalog 协议面）或评审该方案（**P0 + P1 + P2 里能做的都已落地**，含控制台的浏览与建命名空间；未做：`BatchCreateTableVersions`、索引只读）：规范自己划的「最小集 + 两条降级许可」为什么正好覆盖我们（§1.5）、54 个 operation 的三档取舍（19 做 / 35 恒 406）、为什么不做 `CreateTable`/数据面/`managed_versioning`（§3）、三种「Lance」的区分（Paimon `lance-table` / 通用表 / 本面，§2）、基址与 id 解析、`catalog_format=LANCE` 加 3 列 1 张新表、授权与凭据的落点、P0/P1/P2 需求清单与 `verify-lance-endpoints.py`、待拍板决策与实测偏差（§8 / §12）、控制台三面发现端点的差异（§12.9） |
| `lance-table-optimization-design.md` | 给 Lance 表做存储优化（compaction）或评审该方案（**已落地**，前置是上一条的 P0）：为什么只有两条维护语句（`OPTIMIZE` / `VACUUM`）→ 三动作变两动作、`orphan` 恒不可用；Daft 那两层参数（`num_partitions`/`concurrency`/`micro_commit_batch_size`）在 Spark 侧不存在；指标是**增量四元组**不是前后快照；`VACUUM` 无干跑的三层补偿；`isIceberg()` 与 `actionsFor()` 两处二元分派不改就静默走 Paimon（§5.1 / §7.2）；`--add-opens` 只能进镜像 ENV（§5.6）；三条抓包门禁与 P0/P1 需求清单 |
| `data-quality-design.md` | 做数据质量规则管理 / 评审 DQ 方案（**设计稿，未实现**）：规则集中存 catalog 元数据而非管道代码、Spark 在 DataFrame 层执行所以对 Paimon / Iceberg / Lance 同源生效、**但强制点只在 enforcer 写路径上**（沿用行过滤 L0–L3 口径、比 L0 还低一档；三格式约束能力不对等，仅「非空」勉强对齐）；六维 + 四动作（FAIL / DROP / QUARANTINE / FLAG）、四实体（rule / run / violation / metric）、ON_WRITE / ON_READ 两个挂载点、表达式复用行过滤的白名单 AST、端点与 `quality.run.completed` 事件、控制台五画面、P0–P3 分期与验收；配套原型 `data-quality-mockup.html`（五画面） |
| `sensitive-data-design.md` | 做敏感数据自动识别 / 分级打标，或评审「谁来回答哪一列是身份证」（**设计稿，P0 / P1 已实现 —— 已落地：六实体 + 迁移 V3/V4、内置类型 seed、D1/D2/D3 三层探测（D3 走采样）、五个校验器、手工打标与 `/column-tags`、`/sensitivity-settings`、人审 `decide` 与永久抑制项、控制台 `#overview` / `#scan` / `#findings` / `#tags` / `#types` / `#schedules` 六屏 + 表详情「敏感数据」页签（`#table`，只挂 Paimon / Iceberg，Lance 反向不挂）；**`#bindings` 是唯一刻意不建的第八屏**（标签驱动脱敏的 resolve 展开属 P3，建出来只能是空壳，改为页签里一句「这一档属 P3」的说明）；**P3 阶段 0+1 已落地**：`TagMaskExpander` 让标签 → mask 的展开在 `resolve` / 预览 / 主体试算三处同时生效（`PII.*` 前缀通配、显式 mask 优先、`hidden` 冲突拒绝展开，冲突随响应下发），`/tag-mask-bindings` 三条端点（`GET` 列表 / `PUT` 按唯一键 upsert / `DELETE`）；**P2 已落地**：`SensitivityPropagationService` 沿血缘列边三档传播（`DIRECT` ×0.9 落标签 / `DERIVED` 再 ×0.6 并落 `PENDING` 建议 / `AGGREGATE` 只出建议且止于该跳），**触发器是扫描收尾、没有独立端点**（finding 的唯一键在 `scan_id` 上），visited 防环、不跨 catalog、不覆盖 `MANUAL`/`AUTO`、深度默认 5 跳（catalog 可覆盖，超限停在建议）；`SensitivityLifecycleListener`（`name=sensitivity`）三条：`DROP`/`UNREGISTER` 删标签 + finding、`RENAME` 只搬标签（finding 与抑制项刻意不动，抑制项按哈希记、改名即失效）、`ALTER` 在提交后按 `change=alter` 触发该表一次 `trigger_type=LIFECYCLE` 的 `METADATA_ONLY` 扫描（`REQUIRES_NEW` 新事务，`rollback-schema` 与快照提交不扫）；**未实现：P3 的 `#bindings` 屏与引擎侧缓存主动失效**——这几处如实报错而不静默降级：`METADATA_ONLY + SPARK` → 400（除非显式开 `allow-metadata-on-spark`）、不可派发的 catalog 建 SPARK 扫描 → 400（fail-closed，不静默退回进程内）、调度屏已从只读的调度建议页改成 CRUD**——**但该路线已被拍板推翻**：改为 **catalog 自建、与表优化调度方案同形**（复用 `lakehouse_scheduler_lease` 新增 `sensitivity.scan` / `sensitivity.dispatch` 两通道 + `next_run_at` 条件更新 + 同一 `@EnableScheduling` 节拍），落第 6 张表 `lakehouse_sensitivity_schedule` 与 `/sensitivity-schedules` 的 5 条端点登记——**调度那一半已落地**（第 6 张表 + V5 纯新增 + 5 条端点 + `sensitivity.scan` / `sensitivity.dispatch` 两个租约通道 + 节拍 + 控制台 `#schedules` 改成 CRUD 并同批登记进 `EXTENSION_ENDPOINTS`；读模型补 `scheduleName` 与列表过滤轴；`execution=SPARK` 下推已落地，并有真集群 e2e（`scripts/e2e-sensitivity-scan-k8s.sh`，42 项：提交 → 拉起 → 回调 → 收尾 → 取消），控制台也已放开该项）**）：识别落成 catalog 内的列级标签，再驱动按标签脱敏 / 血缘传播 / 对外检索，三格式零改动；五层探测器 + 加权打分（类型级可编辑）+ 三条决策带；`auto_apply` 与阈值是**两个独立开关**，姓名 / 地址 / 薪资 / 病历永不自动应用（防静默误脱敏）；**扫描执行位置（进程内 / 下推 Spark）与触发方式（手动 / 钩子 / 定时）是两个独立可配置项**；**下推 Spark 复用表优化任务的提交 / 探活 / 跟踪 / 取消链路**（一个扫描 = 一个 Job 不组批；逐表回调「没命中也要回」，否则「扫完没发现」与「漏扫」不可分；`execution=SPARK` 对不可派发 catalog 返 400 而不静默退回进程内）；采样只存打码样本、需独立权限 `CATALOG:SENSITIVE_SCAN`；`transform_kind` 决定继承（DIRECT 0.9 / DERIVED 0.6 / AGGREGATE 不自动）；人工拒绝写永久抑制项，重扫不复活；**`lakehouse_tag` 是快照标签，不可复用**；标签本身按级别可见；**分级对齐国标**（`L1–L4` ↔《网络数据分类分级指引》1–4 级；`CORE` / `IMPORTANT` 只人工打标、不进自动识别）；**执行集群「一张表两组策略」**（表优化 / 敏感识别各一套批次策略 + 各一组 Spark 参数，`scan_spark_conf` 走前缀白名单、防成改认证目标的旁路）；**三层配置覆盖**（全局 yml < catalog `/sensitivity-settings` < 单次请求；并发上限只两层）；八画面原型、P0–P4 分期 |

---

## 4. 核心设计不变量（改代码前先理解）

- **前缀路由**：`{prefix}` 是 catalog 的对外标识，由 `GET /v1/config` 下发。未登记的 prefix 在
  `lakehouse.rest.auto-create-catalog=true`（默认）时自动登记 → 客户端可零配置接入，但
  **写错 prefix 会得到一个新的空 catalog 而不是报错**。
- **认证与授权分离**：`BearerAuthInterceptor` 只回答「调用者是谁」，RBAC 判定在授权层；
  分别由 `lakehouse.rest.auth.*` 与 `lakehouse.rest.authorization.*` 控制，可以只开认证不开授权。
- **Catalog API 的授权映射集中在一张表**（`config/CatalogAccessRules.java`）：`/v1/**` 路径 →
  所需权限，**未登记映射的端点直接拒绝而不是放行**。`CatalogEndpointAuthorizationTests`
  从运行时请求映射枚举全部端点核对覆盖率——**新增端点若忘了登记映射，构建会失败**（有意设计）。
- **多态变更不绑死在某个 JSON 库上**：`SchemaChange` / `ViewChange` / `FunctionChange`
  统一按 `List<Map<String,Object>>` 接收，服务层按 `action` 分派。
- **JSON 文档列**：schema、函数定义、分区 spec 等以 JSON 文本存单列，实体字段保持强类型；
  复杂结构走 `AttributeConverter`（`JsonConverters`）。
- **审计主体名归一化**（`support/AuditPrincipal.java`）：`owner` / `created_by` / `updated_by`
  是 `varchar(255)`，主体名无长度上界（未映射令牌本身 272 字符）→ 超长记 `sha256:<前 12 位>`，
  **绝不截断**（截断等于把凭据片段明文入库）。改这三个列的逻辑别绕过它。
- **存储配置收口在 `support/StorageConfigs.java`**：`validate` / `blank` / `copyWith` / `of` /
  `withoutSecrets` / `mergeStaticCredentials`。新增存储类型或字段时这几处都要同步，
  漏一处就是「读得出来写不进去」。
- **加一种存储类型要动的地方**（照 `COS` 那次走一遍，共十处）：`ManagementEnums.StorageType`、
  `StorageDtos`（`WIRE_*` + `@JsonSubTypes` + `permits` + record）、`StorageConfigs` 的五个方法、
  `FileIoType`（wire 名 + `EnumSet`）、`RestServerProperties.Storage`、
  `DefaultStorageCredentialManager`（`KeyFamily` + `otherSource` 分支）、`StorageFileIoFactory`
  的错误信息、两份 `pom.xml`、控制台 `StorageConfigFields.vue`、`ConsoleApiTests` 里的枚举断言。
  漏掉 `StorageFileIoFactory` 这类「错误信息里列了支持的 scheme」的地方不会编译报错，
  只会让用户看到一句过期的提示。
- **`COS` 的 wire 名是 `cosn`，不是 `cos`**：它同时是 Paimon `FileIOLoader` 的 scheme
  （`COSNLoader#getScheme()`），写成 `cos` 的表现是「不支持的 scheme」，看起来像没装插件。
  另两个只靠读上游源码才发现的坑：`fs.cosn.userinfo.secretId` / `secretKey` 是**仅有的两个
  保留大小写**的键（Hadoop `Configuration` 会小写化，COSN 用两项白名单还原，拼错不报错、
  只是 AK 变空串）；`fs.cosn.useHttps` 上游缺省 `false`（明文），本工程必须显式下发 `true`。
  COS **没有任何临时凭据能力**（`org.apache.hadoop.fs.cosn.auth` 下没有能消费 sessionToken
  的 provider），因此 `KeyFamily.sessionToken` 允许为 `null`，`putSecrets` 在「有令牌要发、
  但这一族没有令牌键」时抛 500——不要改成静默丢弃。
- **catalog 静态凭据是唯一来源**（超出 Polaris 规格的扩展，见 `README.md` §5）。
  服务端配置里的六组对象存储凭据（`lakehouse.rest.storage.{aws,gcp,azure,obs,oss,cos}`）
  与具名 `storages` 映射**已全部删除**，`lakehouse.rest.storage` 下只剩落库加密密钥与
  连接池参数——每个 catalog 的存储配置本来就不一样，凭据跟着 catalog 走。
  `secretAccessKey` **只写不读**（AES-GCM 加密落库，响应永不回显）→ `PUT` 省略它
  表示**保持**，这是规格「整体替换」语义的**唯一例外**；清除要显式提交一对空串。
  `storageName` 退化为纯**标签**（早先它指向具名密钥，那时互斥）：DTO 上还留着，但控制台
  不再渲染它、`build()` 会把它从提交体里删掉——留一个没有含义的输入框会让人以为
  「填了它就能不填密钥」。
  **下发顺序是 `stsUnavailable` → 签发 → 转发 → 环境链**：catalog 上那对 AK/SK 配了
  `roleArn`（S3 / OSS）时是**服务端 assume 用的调用方身份**，没配时才是转发给引擎的
  数据面凭据。「静态凭据优先于一切」与「静态凭据 / `roleArn` 互斥 400」两条旧规则都已删。
- **凭据缓存有两个不可省的机制**（`StorageCredentialCache`，2026-10-30 加的 P2-1）：
  ① `resolve(key, loader)` 是 singleflight——同键并发未命中只让一个线程真去签发，
  其余等它的 `CompletableFuture`；**失败不写缓存**，且把 `CompletionException` 拆掉再抛
  （否则异常处理器按 500 处理，丢掉的正是「签发不了 = 503」这个语义）。
  ② `generation` 是作废代数：签发开始时记一次、写回前比对，**作废期间完成的签发不落缓存**，
  否则「点了作废，下一读表还是拿到刚被作废的票」。`clear()` 也推进它，但**不动 `inFlight`**
  （摘掉在途 future 会让等待者永远醒不过来）。
- **限流的退避分两级**（`ThrottlingGuard`，冷却键是 **provider 名**而不是 catalog——
  配额按云账号算）：重试消化偶发限流，重试耗尽后进冷却、冷却期内**直接 503 且一次也不打云**。
  `cooldownRemainingMillis` 到期**不删条目**：条目里带着 streak，删掉就等于把翻倍曲线重置。
  只有 `ThrottledException` 参与重试，`ApiException` 的其它 503 不重试。
- **「凭据作废」端点只清缓存**：`POST /catalogs/{name}/credentials/revoke` 返回被清条数与
  `alreadyIssuedStillWork: true`。四家云都没有按 token 吊销的 API，别把它写成「立即失效」。
- **`accessKeyId` 打码成 `******`，且这个值同时是回写哨兵**（P1-8）。两条**必须同时成立**，
  少一条就会静默改坏配置：只打码不认哨兵 → 「只改个名字」的保存把 AK ID 写成六个星号、
  SK 还是旧的，错误现场在存储侧（`InvalidAccessKeyId`），与「我刚改了什么」联系不上。
  打码只在 `StorageConfigs#withoutSecrets` 一处产生（列表与详情共用
  `ManagementCatalogService#toDto` 这个出口，新加的响应路径也必须走它）；哨兵只在
  `mergeStaticCredentials` 一处消费。`******` + 空密钥 = 两个都不动、`******` + 新密钥 =
  只换密钥、库里没有原值却给 `******` → 400。**`******` 不等于空串**（那是「清除」），
  混用会静默删掉还能用的凭据。范围只到 catalog 的 `storageConfigInfo`；
  执行集群那套凭据的 `accessKeyId` 仍回显，是另一条契约。
- **凭据判权是两个点，不是一个**（P1-7）：`USE_CREDENTIAL`（能取票，`/token` 与
  `/credentials` 的端点判据，已**替换**原来的 `TABLE:SELECT`）与 `USE_SECRET`
  （票里可以含目录里存的那对长期密钥）。第二个**不能**进 `CatalogAccessRules`——判据是
  签发结果（`relay` 发长期密钥、`s3-token` 发现签短期票），不是路径，两个协议面的凭据服务
  在拿到凭据后判。唯一判据是 `VendedStorageCredential#carriesLongTermKeyPair()`
  （`hasSecrets() && !shortLived()`），别在别处重写「什么算长期密钥」。失败姿势两处不同：
  `/token`、`/credentials` → 403 并点名缺的 access；`loadTable` 的
  `X-Iceberg-Access-Delegation` → 不带凭据 + WARN（那里同时承载元数据读取）。
  两个词**并列**：只有 `USE_SECRET` 取不到票。**三个协议面都有这道判定**：Paimon 与
  Iceberg 各有一个凭据端点（端点级那道进映射表）；Lance 的取票是 `describe` /
  `rename` 上的 `vend_credentials=true`（query 参数，路径不进映射表），两道都在
  `LanceCatalogSupport#requireVending` 里判，失败姿势是 403（那个参数本身就是「我要凭据」）。
- **「凭据从哪来」只有一处判定**（`CatalogCredentialSource`，P1-6）：控制台的列表列、
  详情段、新建/编辑表单里的预览读的都是它的结论。三个入口形状不同——批量
  `GET /catalog-credential-sources`、单条草稿 `POST /catalog-credential-source`、
  以及不存在的第三个——但判定是同一段代码，因此不会出现「表单说会签发、建完显示转发」。
  前端**只翻译**（`utils/credentialSource.js` 出标签与颜色、`composables/credentialPreview.js`
  出去抖与过期响应丢弃）：这两个文件里出现 `roleArn` / `stsUnavailable` / `providers`
  或 `'VENDED'` / `'LEGACY_ENV'` 这类档位字面量，`verify-console.py` 第 24 组就红。
  唯一例外是 `utils/credentialSource.js` 本身——它就是那张翻译表，键必须是 wire 上的 mode。
  方式与可用性另有一张表（`utils/storageAuthMethods.js`）：它只说「这张卡片能不能选」，
  因此**不许**出现任何档位取值（第 24 组反向断言），也不许读判据字段。
  这条护栏不是形式主义——`roleArn` 就在表单组件里手边，「顺手推断一下」比发一次请求便宜，
  而那正是漂移的起点。判据是「凭据管理器走哪条分支」，不是「配了哪个字段」。
- **新建 / 编辑 catalog 是一整页**（`CatalogFormView`；路由 `/catalogs/new` 与
  `/catalogs/:catalogName/edit`），不是列表页里的弹窗。两条会**静默**回退的事：
  `/catalogs/new` 必须排在 `/catalogs/:catalogName` 之前（vue-router 按声明顺序匹配，反了
  `new` 会被当成 catalog 名，「新建」打开的是一个 404 的详情页，而菜单与按钮看起来都对）；
  `CatalogsView` 里不许再出现 `el-dialog`（两套表单并存时改一处忘一处，症状是
  「保存成功但那个值没变」）。报文也分叉：更新**不带** `catalogFormat`（服务端改格式一律 400），
  创建**必须带**（不带就用部署默认值，「表单里选 Paimon、建出来是 Iceberg」）。
  引擎接入片段在 `console/src/utils/engineSnippet.js`，**按面各写一份、不做抽象**——
  `token.provider=bear` 不是 `bearer`、Iceberg 的 delegation 头靠 `header.*` 注入、
  Flink 用 `CREATE CATALOG` 而 Spark 用 `spark.sql.catalog.*`、Lance 要多一个 `delimiter`
  且基址写到 `/lance` 为止；抽象成「通用配置」的结果是每一面都跑不起来。改它要跑
  `npm run test:snippet`：片段错了不会让控制台报任何错，失败在现场的引擎那边。
- **schema 与快照都要物化进仓库**（`TableMetadataService`）：`RESTCatalog.supportsVersionManagement()`
  恒返回 `true`，客户端因此走 `CatalogSnapshotCommit`（把快照 POST 给服务端），**自己那份写
  `snapshot-<n>` 的代码根本不会被实例化**；服务端必须替它写 `snapshot-<id>` + `LATEST`
  （回滚反向清理）。写的是**客户端原文**——规格未建模的字段（如 `properties` 序列号水位）
  丢了不报错，但会悄悄改变去重语义。`version` 列存的是**快照文件格式版本**
  （恒为 `Snapshot.CURRENT_VERSION`＝3），**不是自增序号**；`snapshots/{version}` 按
  `RESTApi.loadSnapshot` 契约解析：`EARLIEST` / `LATEST` / **数字即快照 id** / 其余当标签名。

---

## 5. 按改动类型走的清单

### 轻量 OpenSpec 工作流

- 从 [规范索引](docs/README.md) 找到相关行为。纯重构、依赖调整或样式修改若不改变可观察行为，直接按下方清单开发和验证，过程交给 Git。
- 行为改变时直接维护 `openspec/specs/<能力>/spec.md` 的最终要求和场景。技术方案与迁移说明放在 `docs/`，接口契约放在 `spec/`，数据库升级保留 Flyway 迁移。
- 跨模块或需要评审的功能可在 `openspec/changes/` 暂存提案、设计和任务。只把已经实现并验证的行为合入主规范，未交付项留在计划中。
- 仅维护 FRS 台账、验收记录或 OpenSpec 文档时，不自动运行测试。复用已有证据，证据不足的场景保留待验收。
- 修改实现时，在仓库根目录执行 `openspec validate --specs --strict --no-interactive` 并运行受影响的回归测试。验收后清理本次已同步的临时计划，默认免归档。仅在明确要求留存历史时使用归档命令，保留已有归档和其他人的工作。


| 改动 | 步骤 |
| --- | --- |
| **加 Catalog API 端点** | ① 控制器 + DTO 都进 `lakehouse-rest-protocol-paimon`（`web/` 与 `dto/`），字段名与规格逐字一致；② `lakehouse-rest-core` 的 `config/CatalogAccessRules.java` 登记路径 → 权限（漏了构建红）；③ 测试 `PaimonRestCatalogApiTests` 之类 + `CatalogEndpointAuthorizationTests`（**测试目前全在 `lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/`**，见 `maven-module-design.md` §8.6）；④ 更新 `docs/catalog-api-endpoints.md` |
| **改 JPA 实体 / 加表** | ① 改 `domain/entity`——**先判断放哪个模块**：catalog 侧 12 实体、RBAC 管理侧 7 实体与事件审计 1 实体在 `lakehouse-rest-core`（被协议面复用，下沉避免协议层反向依赖 server），表存储优化 3 实体在 `lakehouse-rest-server`；继承 `AuditedEntity` 才有审计列；② `./scripts/gen-mysql-ddl.sh` 重生成 `sql/schema-mysql.sql`（**必须**）；③ 迁移落地二选一：**首次接入期**再跑一次 `scripts/gen-flyway-baseline.py` 重派生 V1（仅当目录里还没有 V2）；**已演进期**手写 `db/migration/mysql/V2__<描述>.sql` 增量——**不要再改 V1**，改动会让已应用过它的库因 checksum 不一致启动失败；④ 摘要列（SHA-256）或唯一约束变化时同步 `docs/data-model.md` |
| **改管理 API / 权限** | ① 实现落在 `lakehouse-rest-server`（`web/` + `service/` + `dto/ManagementDtos`），词表类在 `lakehouse-rest-core`（`dto/ManagementEnums`、`dto/Privilege`）→ 改规格副本与实现后 `python3 scripts/gen-management-contract.py`；② 权限枚举变了 → `scripts/gen-management-privileges.py` 重生成 `dto/Privilege.java`；官方权限词表（access / ResourceType）变了 → 跑 `verify-spark-sql-doc.py`（比对语法/PermissionDtos/客户端三方）；③ 管理语句跟随改动时进 `lakehouse-rest-spark/shared`（语法 + AstBuilder + Command 三处；两个版本模块编译同一份源码，改一处即两边生效） |
| **跨模块搬类 / 加模块** | ① **先算依赖图再动手**——凭「看起来该属于这里」搬会把方向搬反，本仓实测出现过 46 条反向边；工具在 `outputs/maven-module-refactor/module-graph.py`（分类表 `RULES`、允许方向 `ALLOWED`）；② 包名不动 → 不需要改任何 `import`，`mvn -o -DskipTests clean install` 编译通过＝搬对了，enforcer 红＝方向搬反；③ 同步 `docs/maven-module-design.md`（§8 落地记录）与本文第 3 节的类数 |
| **改控制台** | ① 按 `docs/console.md` §5.3 清单做（endpoints.js → api/*.js → views/ → router）；② `mvn package` 会自己构建前端（`frontend-maven-plugin` 绑 `generate-resources`），无需手工步骤；只想单独重建前端时才跑 `./scripts/build-console.sh`（**产物不入库，但不构建就没有**，见第 8 节陷阱 1）；③ 页面渲染不写进服务端测试，服务端侧只覆盖托管机制（`ConsoleApiTests`） |
| **改配置项** | ① `lakehouse-rest-core` 的 `config/RestServerProperties.java` 加字段 + javadoc（默认值、留空含义、非法取值行为）；② `lakehouse-rest-server` 的 `application.yml` 加注释示例；③ `README.md` §5 配置表加一行。涉及存储凭据时，`docs/polaris-capabilities-and-design.md` 的「下发优先级」表也加一级 |

---

## 6. 验证阶梯（按序自检，别只跑单元测试）

| 层 | 命令 | 抓什么 |
| --- | --- | --- |
| 单元/集成 | `mvn -o test`（服务端 473 + Spark 175，共 648；Spark 侧 41 个跳过，其中 38 个是需要真实服务端的六类；optimizer 另有 25 个，`-pl :lakehouse-rest-optimizer` 单独跑） | 行为回归。注意 Spark 模块的 `example/PaimonS3Test` 当前会在 BUILD FAILURE 停下（缺 `spark.sql.extensions`，与 S3 环境无关）；要单独看服务端结果用 `mvn -o test -pl :lakehouse-rest-server` |
| 端点多面 | `verify-console.py`、`verify-management-contract.py`、`verify-spark-sql-doc.py`、`verify-k8s-manifests.py`、`verify-lineage-doc.py`、`verify-lance-endpoints.py`（后两个不读规格、不需要 PyYAML）
| 契约（桩） | `ManagementSqlExecutionTests`（真实 SparkSession + 桩服务端） | 扩展真被加载、真执行 |
| 契约（真服务端） | `./scripts/e2e-spark-sql.sh` | 客户端与服务端的**实际**契约（桩只能证明客户端与自己的假设自洽） |
| HTTP 冒烟 | `api-sweep.sh` / `management-sweep.sh` / `sweep-console-auth.sh` | 规格端点全覆盖、真实报文与错误码 |
| 前端登录逻辑 | `npm run check:login` | 前端**发出的请求形状**与登录态流转（服务端测试看不到） |

两条经验：

- **写了机械校验就要做变异测试**：故意把被校验的东西改错（DTO 字段改名、前端类型列表少一项），
  确认校验脚本**报得出来**。不做的校验往往是空跑。
- 新增校验组要顺手把「总数」写进 `README.md` / `docs/console.md`。**这条现在由机制兜着**
  （`verify-console.py` 第 27 组断言这两处写的「N 组 M 项」与脚本实际一致，也断言那一组自己）——
  在此之前它只是句人情话，真漏过一次：`docs/console.md` 写 37、`README.md` 写 38、实际 38。
- **前端字段分层的改动要连 `build()` 一起看**：catalog 表单的字段拆成了
  `BASIC_FIELDS` / `ADVANCED_FIELDS`（高级那张进折叠区），而 `build()` 读的是两者合并后的
  `fields`。改这两张表时不要顺手让折叠状态参与提交——展开看一眼再收起就改变报文，
  只能靠 diff 才发现。第 13 组盯着这一条。

---

## 7. 代码与文档约定

- **注释写「为什么」**，尤其「为什么不选另一种做法」——本仓库注释密度就是这个风格，
  见 `pom.xml` 顶部、`CredentialCipher`、`StorageConfigs`、`AuditPrincipal`。
- **Java**：Java 17（record / sealed）；javadoc 引用代码用 `{@code ...}`；服务端是
  Spring Boot 4 / Jackson 3 / Hibernate 7，**Spark 模块是 Jackson 2**，两边 JSON 工具不要互串。
- **Strict 分层**：`web → service → domain/repo`；DTO 不泄漏实体，实体不外传
  （对外一律过 DTO，存储配置对外必须先 `withoutSecrets`）。跨模块方向见第 1 节第 10 条。
- **包名是 `io.github.melin.lakehouse.rest.*`。core / storage / server 共用同一个包树，
  三个协议面各占一层子树。**
  共用是刻意的：Spring 组件扫描与 JPA 实体扫描按**包**匹配，不认 jar，所以把一个类从
  `server` 搬到 `core` 不需要改一行 `import`，也不需要动任何 `@ComponentScan` 配置。
  **代价**是包名不再能告诉你类在哪个模块——判断方式只有「看它在哪个目录」，
  以及用 `outputs/maven-module-refactor/deps.py <类名>` 查它的出入边。
- **协议面独占 `rest.<格式>.*` 子树**（Paimon 面是 `rest.paimon.{web,service,dto,support}`），
  与上一条的「共用」不冲突：共用针对跨格式的平台代码，独占针对「注定有两个、且互不依赖」的
  协议面；Iceberg 面按同一形状铺 `rest.iceberg.*` 即可。**从共享包树里往外搬类必须补 `import`**
  ——旧布局下 `rest.dto.TableDtos` 与 `rest.dto.CommonDtos` 同包，源码里直呼其名、不写 import；
  分包后这类引用会整片失效，症状是编译器报「程序包 X 不存在」或「找不到符号」。详见设计文档 §11。
- **改包名属于「对外契约」级改动：唯一被写进用户配置的名字是 `spark.sql.extensions` 的值**，
  现为 `io.github.melin.lakehouse.rest.spark.ManagementSparkExtensions`。别的名字各有各的约束：
  `lakehouse.rest.*` 配置前缀与 k8s 资源名（`lakehouse-rest*`，见 `deploy/kubernetes/`）不能随意改，
  元数据库是 `lakehouse_catalog`、表前缀 `lakehouse_`——逐项的「谁持有、能不能改」见
  `docs/maven-module-design.md` §4，判据见其 §10。
- **错误走 `ApiException`**，由 `GlobalExceptionHandler` 统一成规格要的报错形状；
  不要在控制器里手写响应体。
- **文档里的代码块要与代码同步**——`SparkSqlDocExamplesTests` 会真跑
  `docs/spark-sql-reference.md` 第 10 节示例，**改坏示例会让构建失败**。
- **生成物一律不要手改**：`sql/schema-mysql.sql`、`sql/schema-postgres.sql`、
  `db/migration/{vendor}/V1__baseline.sql`、`docs/management-api-contract.md`、
  `dto/Privilege.java`。要改就改生成器或规格再重跑。
  迁移目录里的 **V2 及更高版本相反——必须手写**（增量语句推不出来），且写进去之后就不能再改。
- **控制台里「表格式」有两个层级，别混**：catalog 级是 `catalogFormat`（`PAIMON` / `ICEBERG`，
  `utils/catalogFormat.js`，创建后不可改），表级是 `schema.options.type`（`table` /
  `format-table` / `object-table` / `lance-table`，`utils/tableKind.js`）。`ICEBERG`
  **只属于前者**——它不在 `TABLE_KIND_LABELS` 里，拿它去比表级类型表会永远不匹配。
  判别顺序是先 catalog 后表，见 `docs/console.md` §10。
- **镜像发布**按 README 第 8.1 节手动执行。

---

## 8. 陷阱清单（都实测踩过）

1. **控制台产物不入库，但必须被构建出来。** `.gitignore` 排除
   `lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/static/console`，
   而 `ConsoleApiTests`、`build-image.sh` 与 `verify-console.py` 第 6 组都要求它存在。
   **正常路径已经不需要手工步骤**：`mvn package` 里的 `frontend-maven-plugin`
   （server POM，绑 `generate-resources`）会跑 `npm ci` + `vite build` 把产物构建出来。
   只有用 `-Dfrontend.skip=true` 打包时才要先自己跑 `./scripts/build-console.sh`（Node 20+）——
   那种情况下产物缺失它一声不响。
   这条翻过两次方向，两次都不是笔误：最初文档写「产物已入库」而 `.gitignore` 正挡着它
   （五处陈述、零处执行，`git status` 干净得像没事，只有干净检出打出的 jar 里没有 `/console`）；
   随后改成真入库，断言是「目录没被忽略 + `index.html` 已跟踪」；2026-10-30 又改回不入库
   （每改一次前端就是 80 多个哈希文件的 diff，而漏搬一半的表现是白屏 + `git status` 干净），
   断言随之反转成「目录确实被忽略 + 入口页确实没被跟踪」，挡的是 `git add -f` 把产物塞回来。
   **判据始终只有一条**：`.gitignore`、文档、校验脚本对同一件事的说法必须一致。
2. **前端构建若被跳过（`-Dfrontend.skip=true`）而产物又没铺好** → jar 里没有 `/console`
   （不是「上一版」，是整块没有）：服务端照常启动、`/console/` 只是 404，构建日志一句抱怨都没有。
   默认路径下 `mvn package` 会自己构建前端，所以这条只在显式跳过时才成立。
   挡它的有三处：`build-image.sh`（`unzip -l` 查 jar）、`ConsoleApiTests`（读 classpath 入口页）、
   `verify-console.py` 第 6/7 组（在不在、新不新）。判是否干净：
   `ls lakehouse-rest-spring-parent/lakehouse-rest-server/target/classes/static/console/assets | wc -l` 应与源码目录一致。
3. **`e2e-spark-sql.sh` 里六个测试类必须同批运行**：一个 JVM 只能有一个 SparkContext，
   而 `spark.sql.extensions` 只在建会话时生效（会话里同时注册了 Paimon 与 Iceberg 两个 catalog）。
   把用桩的 `ManagementSqlExecutionTests` 混进同一批会让 `LiveSparkSession` 报错
   （有意守卫，不是 bug）。Iceberg 那个 catalog 必须先用管理 API 建成 `ICEBERG`
   ——`LiveSparkSession.ensureIcebergCatalog()` 做这件事，别让客户端撞 `/v1/config`
   的自动登记（那会按部署默认值建成 Paimon，之后每次调用都 404）。
4. **`sweep-console-auth.sh` / `check:login` 一分钟跑超 5 次会被服务端自己的失败限速拦下**
   ——不是回归。两者缺 `BASE` / `CLIENT_ID` / `CLIENT_SECRET` 时不跑假失败，直接退出码 2。
5. **shell 里可能有 `http_proxy`** 指向本地代理，`curl http://127.0.0.1:...` 会失败——
   本地探测加 `--noproxy '*'`。
6. **`cdp.mjs`（若有）的 `eval` 只支持同步表达式**；浏览器自动化加
   `--no-sandbox --disable-dev-shm-usage`。
7. **长驻实例不要用裸 `nohup`**（会随 shell 回收）。用后台任务方式启动，停止用
   `pkill -9 -f lakehouse-rest-server`（8080 上出现过「任务失败但进程还活着」的幽灵实例）。
8. **`mvn test` 会顺带构建前端**（`generate-resources` 上绑着 `frontend-maven-plugin`），
   在受限沙箱里这条会**失败而不是变慢**：`npm ci` 先整棵删掉 `node_modules`，
   沙箱的 safe-delete 钩子拒绝「一次删超过 100 个文件」，报
   `[safe-delete][SAFE_DELETE_BULK_CONFIRM_REQUIRED] {"count":960,"threshold":100,…}`
   然后 `frontend-maven-plugin … npm (npm-ci): Process exited with an error: 1` → BUILD FAILURE。
   **钩子不在仓库里**（在宿主 CLI 的 `node-safe-delete-shim.cjs`），普通终端与 CI 没有它，
   所以它长得像「代码坏了」但其实与代码无关。跑后端测试一律走 `./scripts/test-server.sh`
   （等价于 `mvn -o -pl :lakehouse-rest-server -am test -Dfrontend.skip=true`）。
   打包**不要**带这个开关，理由见陷阱 1/2。

---

## 9. 安全红线

- **不要在输出、日志、提交信息、测试用例里回显真实的数据库口令或 AK/SK。**
  `application.yml` 的 `spring.datasource` 里带着一套可直接连的 MySQL 地址与明文口令
  （本地调试配置，已被 git 跟踪）。演示配置就写占位符
  （`jdbc:mysql://127.0.0.1:3306/lakehouse_catalog`、`paimon/paimon`），不要复制原值，也不要贴进回复。
- **静态凭据的两个字段都不许回显真值**：`secretAccessKey` 连键都不出现，`accessKeyId`
  固定是 `StorageConfigs.MASKED`（`******`）。任何响应、日志、控制台展示都不许给原文；
  读路径一律走 `StorageConfigs.withoutSecrets(...)`。新增读路径时检查这条——
  绕过它的写法不会报错，只会让打码「漏一格」。
- **未配置 `lakehouse.rest.storage.credential-secret-key` 时必须 fail-closed**：
  保存静态凭据返回 400，而**不是**明文落库。
- 控制台的 `admin/admin` 默认口令在启动时会有告警；不要把默认口令写进示例截图或文档正文
  （`docs/console-auth.md` 是成文例外，它本来就讲这个）。
- **SSO 登出必须真的结束 IdP 那边的会话**（`auth.logout()` 返回的地址要整页跳过去）。
  只清本机令牌不算登出：同一台机器上换个人点「登录」会直接进来，中间没有一次密码——
  而这在界面上看不出任何异常。三个判据见 `docs/console.md` §6.1，
  由 `verify-console.py` 第 25 组守着。

---

## 10. Git 协作约定

- **改动做完先汇报，不要自动 `git commit` / `git push`**，等明确指示。
- 遵守[Git 原子提交规范](docs/git-commit-convention.md)。用户明确要求 `git commit` 后，按依赖顺序自动拆分为最小可独立审查、构建、验证和回滚的提交，无需逐个确认。明确要求推送时，全部提交完成后统一推送。
- 仅修改当前问题必需的代码。必要前置重构单独提交，禁止夹带无关重命名、全文件格式化、依赖升级。实现与相应测试、必要配置及行为变化对应的 OpenSpec 同交，修复带回归测试，不删减断言换取通过。验收通过再更新 FRS 和证据。
- 先检查已有暂存区、工作区和未跟踪文件。显式指定路径，共用文件用 `git add -p` 或等效分块暂存。禁止未经审查的批量暂存、提交他人改动或清除已有暂存项。每次复核 `git diff --cached`，验证暂存版本，整批执行集成回归。
- 标题用 `type(scope): 中文描述`，正文按需说明原因，关联已有需求用 `Refs: FRS-0128`。普通重构、维护无需新建 FRS。每次提交前运行 `python3 scripts/verify-git-commit.py --message-file <提交说明文件>` 或等效的 `--message` 检查。超过 10 个文件或 300 行复核范围，超过 500 行优先拆分，确需保持完整的变更说明原因。
- 不要提交 `target/`、`node_modules/`、`.idea/`、`.DS_Store`。
- 提交信息用中文，说清「改了什么 + 为什么」；跨模块的品牌串/配置键改名要在一个提交里做完，
  并跑第 6 节的校验阶梯。
- **搬类不要用 `git mv` 之外的手段**，否则 `git log --follow` 断掉，改动的可审查性大幅下降；
  一次提交里搬完 + 同步文档，不要「先搬一半、下个提交再搬」——中间态的依赖方向是反的，
  enforcer 会红，别人拉到这个提交就构建不了。

---

## 参考

- 全局说明：[`README.md`](README.md)（工程结构、配置项、测试清单、部署、已知边界 21 条）
- 模块划分：[`docs/maven-module-design.md`](docs/maven-module-design.md)（依赖图、两条父 POM、enforcer 不变量、落点与依赖分工 §8、对外名字 §4）
- 设计对照：[`docs/polaris-capabilities-and-design.md`](docs/polaris-capabilities-and-design.md)
- 存储凭据下发：[`docs/credential-vending-design.md`](docs/credential-vending-design.md)（**P0 已实现、P1 部分实现**：`lakehouse.rest.credential.providers` **默认开三家**（`s3-token` / `azure-sas` / `oss-sts`），写成 `[]` 才只走 relay 转发长期 AK/SK；S3 catalog 配了 `roleArn` 就改走 STS `AssumeRole` + session policy 收窄（代价：读表路径上多一次远程调用，roleArn 配错时是 503 而不是「看起来能读」）；**服务端自己也按 catalog 的允许位置单独取票（P1-9）**；**腾讯云 COS 已按 COSN 原生落地（P1-12，`fs.cosn.*` 键族 + `cosn` wire 名 + `useHttps` 缺省反向修正）**，但 COS 在这条链上没有临时凭据能力，`G18` / `P1-13` 经 jar 实测后作废；其余四家与权限点仍是 P1；Gravitino / Polaris 的三层抽象与键名契约、**2026 年 7–10 月 Gravitino `vended` PR 的九条改动**（静态用 `expireTimeInMs()==0` 表达而非 mode 开关、`USE_CREDENTIAL`/`USE_SECRET` 两个权限点、打码值回写、Flink 非 REST 后端只取一次凭据、联邦 delegation 头、服务端自身 FileIO、ADLS 多路径、COS）、七种存储的签发映射（**COS 定案 COSN 原生 `fs.cosn.*`，但只在 Paimon 面成立**——Iceberg 只能 `HadoopFileIO` 收不到下发凭据、Lance 是 Rust 没有 COSN）、18 条缺口、引擎侧四面矩阵与那段 AK/SK 配置的逐行点评、§10 控制台三态与引擎片段生成规则、P0/P1/P2 路线与 P0 的对应用例名；配套原型 `docs/credential-vending-mockup.html`）
- 事件框架：[`docs/event-framework.md`](docs/event-framework.md)（10 类 45 个领域事件、与 Polaris 枚举的映射、发布点清单与不发清单、按监听器的类别/类型订阅、增量拉取契约；加事件或接 listener 先读它）
- 通用表（设计稿）：[`docs/generic-table-design.md`](docs/generic-table-design.md)（parquet / orc / lance / vortex 纳入目录：格式能力矩阵、`table_kind` 方案取舍、端点与权限、Spark 接入、影响面与风险；**未实现**）
- 指标（设计稿）：[`docs/metrics-design.md`](docs/metrics-design.md)（Polaris telemetry 基线、`lakehouse.*` 指标目录与基数预算、标签闸门、管理端口与 ServiceMonitor；**未实现**）
- 血缘：[`docs/lineage-design.md`](docs/lineage-design.md)（为什么在引擎侧抽、为什么是 `analyzed`、参考实现 `kyuubi-spark-lineage` 的机制拆解与差异清单、归一化模型与五种列 `kind`、上报契约、run（事件）与边（状态）、图查询口径、展现（分层布局 / Canvas LOD / 折叠 / 性能预算）、前端组件与依赖清单及效果图 `docs/lineage-mockup.html`；**服务端、控制台、Spark 3.5/4.1 抽取器都已实现；只做 Spark**）
- 数据模型：[`docs/data-model.md`](docs/data-model.md)
- 控制台：[`docs/console.md`](docs/console.md)、[`docs/console-auth.md`](docs/console-auth.md)
