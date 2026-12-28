#!/usr/bin/env python3
"""校验控制台与接口规格、服务端静态资源三者一致。

为什么需要它：控制台是用字符串拼 URL 的，而服务端的路径属于契约
（catalog API 见 spec/rest-catalog-open-api-paimon.yaml，管理 API 见
spec/rest-management-open-api.yaml，Iceberg 协议面见
spec/rest-catalog-open-api-iceberg.yaml）。路径写错时前端只表现为「空列表」或 404，
看不出是拼错了还是服务端改了；而这批路径分散在几十个端点里，靠人工比对不现实。

本脚本不构建前端、不启动服务端，只做静态比对——它读的是磁盘上的产物与源码，
因此可以放进提交前的检查里。

校验项：
  1. 端点存在     src/api/endpoints.js 里的每条路径都能在规格中找到（扩展端点走显式白名单）
  2. 白名单有效   声明为规格外扩展的端点确实被使用，且没有过期条目
  3. 端点引用     src/ 里按名字调用的端点都在 endpoints.js 中声明
  4. 无死条目     endpoints.js 里声明的端点都在 src/ 中被调用过
  5. 基址一致     vite 的 base、路由的 base、构建输出目录、服务端静态资源目录四处指向同一处；
                  以及控制台契约表里的令牌端点路径与服务端下发的 tokenEndpoint 是否一致
  6. 产物完整     入口页存在（已构建），它引用的每个 assets 文件都存在，且产物**确实不进版本库**
                  （目录被 .gitignore 排除、入口页没被跟踪——反过来防 `git add -f` 又塞回来）
  7. 产物新鲜     构建产物不比控制台源码旧（改了源码没重新构建会在这里暴露）
  8. 对话框       每个 el-dialog 都声明 destroy-on-close（否则编辑时会残留上一次的状态）
  9. 下拉选项     每个 el-select 都声明了候选来源（漏写 el-option 时点开只有「无数据」，
                  而这类漏写编译、类型检查与单元测试都不会报）
 10. 静态凭据     catalog 自带 AK/SK 这条链路跨「服务端 DTO / 支持的类型 / 能力开关的
                  暴露 / 前端表单」四处，任何一处漏改都表现为「填了没反应」或「填完才 400」
 11. 优化参数键   存储优化的表单字段名必须与服务端 OptimizationOptions.KNOWN_KEYS（Paimon）、
                  IcebergOptimizationOptions.KNOWN_KEYS（Iceberg）与
                  LanceOptimizationOptions.KNOWN_KEYS（Lance）各逐字一致
                  （键名写错的表现是保存时吃一个 400，只有点进去才会发现；
                  三套键混用的表现更糟——被收下、然后静默不生效）
 12. 表格式       catalog 的 PAIMON / ICEBERG / LANCE 跨「服务端枚举 / meta 下发 / 前端兜底 /
                  新建表单 / 列表徽标与筛选 / 三个页面按格式伸缩」六处，且格式**不可变**；
                  清单与判据都不能由前端另抄一份。Lance 另有两处独有：详情页的台账数字
                  （端点 / operation / 恒 406）要与 verify-lance-endpoints.py 相加一致，
                  以及它**没有 /v1/config**，因此那条发现请求一行都不能发
 13. Iceberg 浏览   Iceberg catalog 的目录浏览走 namespaces/** 而不是 databases/**。
                  这一组钉「契约形状」：endpoints 逐条对 Iceberg 规格、参数名是 pageSize
                  而不是 maxResults、namespace 段用 0x1F、建表体是 Iceberg 的 schema/spec；
                  以及 Iceberg 表详情页（IcebergTableView）的契约：文件列表走 catalog 级
                  文件端点、快照处理 -1 哨兵、存储优化页签复用共用面板并传 ICEBERG。
                  错法的共同点是**不报错**——列表少一页、层级被切错、填了保存不进去
 14. 存储字段分层  catalog 表单的字段被拆成「基本 / 高级」两张表，高级那张进折叠区。
                  两条静默风险：拆表时漏一个字段（只是保存不进去，不报错）、
                  以及顺手让折叠状态参与提交内容（展开看一眼再收起，报文就变了）
 15. 事件页       事件流的增量契约要前后端钉在一起：端点路径、since/nextCursor 的
                  消费、事件类型清单对 CatalogEventType 的 wire 值、目标类型显示名
                  对 CatalogEvent 的 TARGET_* 常量、独立路由。前端另抄一份名单
                  或丢了 since，页面都不报错——只是契约悄悄失效
 16. 提示图标     问号图标必须「悬停即显示」：trigger 显式写成 hover、show-after 为 0，
                  且命中区比 14px 的图标本身大一圈。加延迟或要求点击时，用户看到的
                  现象是「移到图标上没反应」，而页面不会报任何错
 17. 目录浏览入口  工具条常驻、页头不重复、Iceberg catalog 下能建视图
 18. 存储页       两种格式同一套读法：KPI 来自管理面聚合端点，口径（加权平均、
                  小文件判据）钉在服务端的聚合里，前端不另算一遍
 19. 表格远程分页  页码、页大小与过滤全部下推服务端，页面只持有一页数据
 20. 数据预览     分区默认锁最新、采样必须标注、只走一个端点（不绕过判权另开读路径）
 21. 血缘         表详情页的「血缘」页签：图/邻接表/列映射三视图共用一次响应，
                  绘制层不依赖 UI 库、格式色只读 CSS 变量、布局是纯函数、
                  LOD 阈值只有一处（带滞回）。这些错法都不报错——图会画歪、
                  颜色会与图例不一致、刷新一次位置全变
 22. 执行集群     catalog 级执行集群（优化任务提交到哪个 k8s）：六个端点都挂在 catalog 下、
                  三类型/五状态在前端与 enum 各只有一份、凭据只进不出、yml 里不再有提交参数、
                  fail-closed 的两个落点都在。这些错法全都不报错——任务静默地不跑，
                  或者跑到了服务端自己所在的集群。含 M5 的三处静默风险：两组批次策略与两组
                  Spark 参数的字段名在实体/DTO/前端三处必须对齐（写错一个字母=保存静默忽略）、
                  它们**不得进 config_hash**（否则改配额就把状态打回「待验证」）、
                  Spark 白名单前缀服务端过滤与前端提示必须逐字一致
 23. 定时刷新     Catalog 与优化任务列表的「定时刷新」：默认开启 5 秒、档位与默认值各只有一份、
                  每一拍走静默路径（不出遮罩、失败不清空表格）、后台标签页暂停、卸载清定时器。
                  这些错法都不报错——页面看起来在跑，数据其实停在几分钟前，
                  或者反过来：表格每 5 秒闪一次空
 24. 凭据来源     每个 catalog「引擎拿到的钥匙从哪来」（短期签发 / 转发长期密钥 / 不下发 /
                  配置有误）只有服务端一个判据，控制台只翻译；四档取值与服务端 Mode
                  枚举逐字对应。前端自己算来源时界面会与凭据管理器漂移——
                  表现是「列表说在签发、实际在转发」，只在出事那天才被发现
 25. 登出         「退出登录」什么时候要离开本应用去 IdP 结束 SSO 会话：判据只有
                  「这张票是 IdP 发的」、地址只来自服务端下发的 end_session_endpoint、
                  且必须在清令牌之前算。三处任一处判错都不报错——要么把口令登录者
                  扔到别人的 IdP 页面上，要么登出悄悄退回「只清本机」
 26. 引擎片段     「引擎怎么连」那几行可复制配置里的续期契约：Paimon 的 token.provider
                  默认仍是 bear（写 oauth2 而 classpath 上没有 provider jar 会让建 catalog
                  当场失败）、Iceberg 两面的 scope 必须与服务端 SCOPE_ALL 逐字相同
                  （否则第一次刷新才报 invalid_scope）、续期能力分控制面/数据面两列、
                  片段里不得出现真实密钥
 27. SSO 身份    OIDC 配置 / 组映射 / 身份审计三页。钉的是「不该有的能力」与「两个不可逆
                  动作的确认」：仅支持保存启停与范围、探活五步与四档对着
                  Java 源比对、危险映射与空组同步的确认都来自服务端信号。这些错法全都不
                  报错——多一个保存按钮要等有人真的改坏准入规则那天才知道
 28. Maven 接线    `mvn package` 会自己构建控制台前端这件事必须真的成立：server POM 里
                  frontend-maven-plugin 的三条 execution（install-node-and-npm / npm ci /
                  npm run build）都在 generate-resources 阶段、skip 开关与 node 版本属性在、
                  node 版本满足 vite 的 engines、且前端产物的 outDir 仍指向服务端静态资源目录。
                  这些是**构建链的契约**，删掉或改错都完全不报错——只是打出的 jar 悄悄没有
                  /console，或者干净环境里 node 版本不够而 npm run build 中途失败
 29. 敏感数据     分类分级各屏（总览 / 类型 / 标签 / 人审 / 调度）与表详情页的「敏感数据」页签。
                  这一组的错法**全都不报错、只把话说错**：以标签为骨架渲染会让没扫过的列
                  从页面消失、按 ordinal 比级别会把最严的两档算成最低、归属来源不分优先级
                  会把「人工覆盖过」抹掉、把「有标签」当成「已保护」会宣称一条没生效的保护。
                  调度那一屏另外钉三处：走 CRUD 而不是生成 curl（过渡态已作废）、启停必须
                  整份回传请求体（只发 enabled 会静默改写范围与模式）、编辑态不提供改名
30. 文档计数     文档里写的「N 组 M 项」与脚本实际一致——加校验组的人要顺手改文档，
                  而这条约定此前没人执行（真漂过一次：docs/console.md 37、实际 38）

用法：
    python3 scripts/verify-console.py

本机若有多个 Python，确保用的是装了 PyYAML 的那个；build-console.sh 会透传
PYTHON=... 给本脚本。

退出码：0 全部通过，1 存在不一致，2 环境不满足（缺依赖）。
"""
import os
import re
import shutil
import subprocess
import sys

try:
    import yaml
except ImportError:  # 只在环境缺依赖时触发；脚本要读规格，yaml 是硬依赖
    sys.stderr.write(
        "缺少 PyYAML：本脚本需要解析 OpenAPI 规格。\n"
        "安装方式（任选其一）：\n"
        "  %s -m pip install --user PyYAML\n"
        "  PYTHON=/path/to/python3 scripts/build-console.sh   # 换一个已装 PyYAML 的解释器\n"
        % os.path.basename(sys.executable))
    sys.exit(2)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

CONSOLE_DIR = os.path.join(ROOT, "lakehouse-rest-console")
ENDPOINTS_JS = os.path.join(CONSOLE_DIR, "src/api/endpoints.js")
VITE_CONFIG = os.path.join(CONSOLE_DIR, "vite.config.js")
ROUTER = os.path.join(CONSOLE_DIR, "src/router/index.js")
CLIENT_JS = os.path.join(CONSOLE_DIR, "src/api/client.js")

CATALOG_SPEC = os.path.join(ROOT, "spec/rest-catalog-open-api-paimon.yaml")
# Iceberg 协议面另有一份规格副本。控制台在 Iceberg catalog 下走的是这一套路径
# （namespaces / identifiers / kebab-case 报文），因此端点比对必须把两份规格
# 并起来——只比 Paimon 那份的话，新加的 Iceberg 端点会被判成「规格里没有」。
ICEBERG_SPEC = os.path.join(ROOT, "spec/rest-catalog-open-api-iceberg.yaml")
# Lance 面是第三份规格，且**挂在另一个前缀下**：控制台写的是服务端真实路径
# `/lance/v1/namespace/{id}/list`，而规格里是 `/v1/namespace/{id}/list`
# （见该文件 servers 段——Lance 没有 `/v1/config` 握手，基址由调用方直接拼）。
# 因此比对时给规格路径补 `/lance`，而不是让控制台写一个它在服务端并不存在的路径。
LANCE_SPEC = os.path.join(ROOT, "spec/lance-namespace-rest-openapi.yaml")
LANCE_PATH_PREFIX = "/lance"
# 管理面的当前契约是 Paimon 官方 REST Management API（spec/rest-management-open-api.yaml）：
# 只有 labels / permissions / policies 共 7 条路径，服务端实现的 3 个 `permissions`
# 端点落在里面。catalog / principal / principal-role / 优化 / 表统计这些**扩展端点**
# 没有规格可对（Polaris 那份已从仓库移除），因此全部登记在 EXTENSION_ENDPOINTS 里，
# 第 1 组的「端点存在性」靠它们兜底。Polaris 规格的快照只剩
# docs/management-api-contract.md 一份，不再参与机械比对。
MANAGEMENT_SPEC = os.path.join(ROOT, "spec/rest-management-open-api.yaml")

CONSOLE_ASSETS = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/static/console")

# 服务端拆成四个模块后，被校验的源码分处两个模块目录。包名没变，变的只是
# 「这个包在哪个 jar 里」——因此这里按包的归属分别定位，而不是拼一个总前缀。
# 归属见 docs/maven-module-design.md §3.3：dto/support 里与格式无关的公共类型在 core，
# 控制台自己的服务与控制器在 server。
CORE_JAVA = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest")

SERVER_JAVA = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest")

STORAGE_DTOS = os.path.join(CORE_JAVA, "dto/StorageDtos.java")
STORAGE_CONFIGS = os.path.join(CORE_JAVA, "support/StorageConfigs.java")
CONSOLE_DTOS = os.path.join(CORE_JAVA, "dto/ConsoleDtos.java")
CONSOLE_META_SERVICE = os.path.join(SERVER_JAVA, "service/ConsoleMetaService.java")
MANAGEMENT_CATALOG_SERVICE = os.path.join(
    SERVER_JAVA, "service/ManagementCatalogService.java")

STORAGE_CONFIG_FIELDS = os.path.join(
    CONSOLE_DIR, "src/components/StorageConfigFields.vue")
CATALOGS_VIEW = os.path.join(CONSOLE_DIR, "src/views/CatalogsView.vue")
# 新建 / 编辑表单。它曾经是 CatalogsView 里的一个 `el-dialog`，现在是一整页
# （`/catalogs/new` 与 `/catalogs/:catalogName/edit`）。表单相关的断言因此要盯**这个**文件：
# 弹窗搬走之后，继续在 CatalogsView 里找 `dialog.catalogFormat` 只会得到一句
# 「找不到」——那种失败看起来像断言坏了，实际是它指着的那个字段已经不在那儿了。
CATALOG_FORM_VIEW = os.path.join(CONSOLE_DIR, "src/views/CatalogFormView.vue")

# 表格式（PAIMON / ICEBERG）这条链路的六个落点。与静态凭据那一组同一个理由：
# 一个字段横跨服务端枚举、meta 下发、前端兜底与四个页面，任何一处漏改都表现为
# 「界面看起来正常，点下去才发现不对」——正是静态校验该管的事。
CATALOG_FORMAT_UTIL = os.path.join(CONSOLE_DIR, "src/utils/catalogFormat.js")
CATALOG_FORMAT_ENUM = os.path.join(CORE_JAVA, "support/CatalogFormat.java")
CATALOG_DETAIL_VIEW = os.path.join(CONSOLE_DIR, "src/views/CatalogDetailView.vue")
BROWSE_VIEW = os.path.join(CONSOLE_DIR, "src/views/BrowseView.vue")
# Lance 面的浏览页（可建命名空间）：组件本身、以及它唯一的调用面（`api/lance.js`）。
# 两者要一起看——「页面能做什么」一半由端点表保证（写端点只登记了 create），
# 一半由组件保证（没有 confirmDanger 这类删除确认，就发不出删除）。
LANCE_BROWSE_VIEW = os.path.join(CONSOLE_DIR, "src/views/LanceBrowseView.vue")
LANCE_API = os.path.join(CONSOLE_DIR, "src/api/lance.js")
TABLE_VIEW = os.path.join(CONSOLE_DIR, "src/views/TableView.vue")
PERMISSIONS_VIEW = os.path.join(CONSOLE_DIR, "src/views/PermissionsView.vue")

OPTIMIZATION_OPTIONS = os.path.join(SERVER_JAVA, "support/OptimizationOptions.java")
ICEBERG_OPTIMIZATION_OPTIONS = os.path.join(SERVER_JAVA, "support/IcebergOptimizationOptions.java")
LANCE_OPTIMIZATION_OPTIONS = os.path.join(SERVER_JAVA, "support/LanceOptimizationOptions.java")
OPTIMIZATION_UTIL = os.path.join(CONSOLE_DIR, "src/utils/optimization.js")

# 管理规格的 servers[0].url 是 {scheme}://{host}/api/management/v1，路径要去掉基址才可比

CONSOLE_BASE = "/console/"

# 规格之外的扩展端点。每一条都要有理由，且必须在控制台里真的被调用——否则就是过期条目。
EXTENSION_ENDPOINTS = {
    ("GET", "/api/console/v1/meta"): "控制台元数据（枚举取值与服务配置摘要），非 Polaris 规格",
    # 每个可见 catalog 的凭据来源（短期签发 / 转发长期密钥 / 不下发 / 配置有误）。
    # 判定必须在服务端做：判据要读 catalog 自己的 storageConfigInfo
    # （有没有 roleArn / 静态凭据 / stsUnavailable）与 credential.providers
    # （有没有启用签发），其中 providers 前端拿不到；把优先级抄进 JS 一定与
    # DefaultStorageCredentialManager 漂移，而漂移的表现是「界面说在签发、
    # 实际在转发」——只在出事那天才被发现。
    # 批量返回（一次全部可见 catalog），因此它是一个端点而不是逐 catalog 一条。
    ("GET", "/api/console/v1/storage-capabilities"): "控制台：当前部署和租户可用的认证方式与签名来源",
    ("GET", "/api/console/v1/catalog-credential-sources"): "控制台：每个 catalog 的凭据来源判定（只读，服务端推算）",
    # 同一套判定，输入换成**表单还没保存的那份配置**（POST 一份 storageConfigInfo）。
    # 单独一条而不是给上一条加草稿参数：两者答的问题不同——那边是「这个 catalog 现在
    # 会怎样」（库里查得到，还要按可见性过滤），这边是「我这样填完保存会怎样」
    # （库里还没有，无从谈可见性）。roleArn 填了但没启用 s3-token 时，结果与什么都
    # 没填一模一样（都退回环境凭据链），这句话只有保存前说才有用。
    ("POST", "/api/console/v1/catalog-credential-source"): "控制台：表单草稿的凭据来源判定（只读，不发凭据）",
    # 保存前自检：拿草稿里的凭据与位置，真的去存储上探一次（HEAD 读档 / 0 字节写档）。
    # 它是整个控制台**唯一会按用户给的地址发请求**的端点，因此边界必须写在服务端：
    # file:// 硬拒、只探 allowedLocations、读只 HEAD、写只 0 字节且写完即删、
    # 每主体每分钟限次、只回分类不回云侧原文（ConsoleStorageProbeService 的类注释）。
    # 两份规格都不涉及这件事，按扩展端点登记。
    ("POST", "/api/console/v1/catalog-storage-probe"): "控制台：保存前存储自检（读/写两档，限频，不落库）",
    # 仓库文件浏览：列 catalog 仓库里某个目录的一层内容（`?path=` 相对仓库根）。
    # 与 meta 一样是控制台扩展端点，服务端实现见 ConsoleFileController；
    # 它读的是物理目录（表目录下有哪些文件、有没有残留），两份规格都不涉及文件系统，
    # 因此按扩展端点登记。只读，且可以用 file-browser.enabled=false 关掉。
    ("GET", "/api/console/v1/catalogs/{catalogName}/files"): "控制台仓库文件浏览（列一层目录，只读，可配置关闭）",
    # 同一套浏览能力、根换成表目录：表详情页的「文件列表」。
    # 以表元数据的 path 为根，path 参数相对表目录，`..` 与绝对路径被服务端拒掉，
    # 因此这个端点列不出表外的东西。只读，同样受 file-browser.enabled 管辖。
    ("GET", "/api/console/v1/tables/{tableId}/files"): "控制台表目录文件浏览（表详情页，根为表目录，只读）",
    # 单文件下载：与列举同一开关、同一路径防护（必须指到文件，目录 400），仍是只读——
    # 把已有的字节流出去，不产生任何写入。没有它，「看一眼盘上的 Parquet 头」要登机器。
    ("GET", "/api/console/v1/catalogs/{catalogName}/files/download"): "控制台仓库单文件下载（流式，只读，可配置关闭）",
    ("GET", "/api/console/v1/tables/{tableId}/files/download"): "控制台表目录单文件下载（流式，根为表目录，只读）",
    # 登录引导。在服务端鉴权范围之外（WebConfig 用精确路径排除），
    # 因为登录页要先知道服务端支持哪些认证方式，才谈得上发起登录。
    ("GET", "/api/console/v1/auth"): "控制台登录引导（可用认证方式、令牌端点、当前令牌状态）",
    # 用户名 + 密码换令牌：控制台的默认登录方式（账号在服务端配置里，默认 admin/admin）。
    # 与下面那条令牌端点一样必须在鉴权之外——它就是用来换令牌的。
    # 用 JSON 而不是表单：调用方只有控制台，不背 OAuth 的 form-urlencoded 约定。
    ("POST", "/api/console/v1/login"): "控制台用户名密码登录（默认方式，响应是驼峰字段而非 OAuth 形状）",
    # OAuth 2.0 客户端凭据令牌端点。路径与 Polaris 一致（其官方 console 的默认
    # VITE_OAUTH_TOKEN_URL 就是这个地址），但它不是 catalog API 规格里的一节，
    # 因此在这里登记。同样必须在鉴权之外——它就是用来换令牌的。
    ("POST", "/api/catalog/v1/oauth/tokens"): "OAuth 2.0 客户端凭据令牌端点（RFC 6749 第 4.4 节）",
    # Paimon 官方 REST Management API 的权限端点（principal 直授，user:/role:）。
    # 官方 wire 契约在其 rest-management-open-api.yaml，不在本仓库的两份规格副本里，
    # 因此按扩展端点登记；服务端实现见 PermissionController。
    ("GET", "/v1/{prefix}/permissions"): "Paimon 官方权限端点：列出 principal 直授",
    ("POST", "/v1/{prefix}/permissions/grant"): "Paimon 官方权限端点：授予 principal 直授",
    ("POST", "/v1/{prefix}/permissions/revoke"): "Paimon 官方权限端点：撤销 principal 直授（幂等）",
    # 授权清单的「一行」：同主体同范围的多条赋权先折叠再分页。官方权限端点只给平铺的
    # 逐条赋权，而折叠必须发生在切页之前——否则同一组被页边界切成两行，界面上就是
    # 同一个主体出现两次。因此由控制台自己提供这层聚合视图（只读）。
    ("GET", "/v1/{prefix}/permissions/scopes"): "控制台授权清单（服务端折叠 + 分页，只读聚合）",
    # ---- 管理面扩展端点（catalog / principal / principal-role 三组）----
    # 这三组的报文形状源自 Polaris 的管理规格，但**那份规格已从仓库移除**：官方 Paimon
    # 管理 API 只规范 labels / permissions / policies，catalog 与主体的生命周期是本工程
    # 自己的扩展。没有规格可比，就只能按白名单登记——这也是第 1 组「端点存在性」对它们
    # 唯一的保障（漏登记 = 前端拼错路径也查不出来）。服务端实现见 ManagementCatalogController
    # 与 Principal / PrincipalRole 两个控制器。
    ("GET", "/api/management/v1/catalogs"): "管理面扩展：catalog 列表",
    ("POST", "/api/management/v1/catalogs"): "管理面扩展：建 catalog",
    ("GET", "/api/management/v1/catalogs/{catalogName}"): "管理面扩展：catalog 详情",
    ("PUT", "/api/management/v1/catalogs/{catalogName}/credentials/state"): "管理面扩展：停用或恢复目录静态凭据",
    ("PUT", "/api/management/v1/catalogs/{catalogName}"): "管理面扩展：整体替换 catalog 属性（PUT 语义）",
    ("DELETE", "/api/management/v1/catalogs/{catalogName}"): "管理面扩展：删 catalog（级联范围见事件框架）",
    ("GET", "/api/management/v1/principals"): "管理面扩展：主体列表",
    ("POST", "/api/management/v1/principals"): "管理面扩展：建主体（返回一次性 client_secret）",
    ("GET", "/api/management/v1/principals/{principalName}"): "管理面扩展：主体详情",
    ("PUT", "/api/management/v1/principals/{principalName}"): "管理面扩展：改主体属性",
    ("DELETE", "/api/management/v1/principals/{principalName}"): "管理面扩展：删主体",
    ("POST", "/api/management/v1/principals/{principalName}/reset"): "管理面扩展：重置主体凭据",
    ("POST", "/api/management/v1/principals/{principalName}/rotate"): "管理面扩展：轮换主体凭据",
    ("GET", "/api/management/v1/principal-roles"): "管理面扩展：principal role 列表",
    ("POST", "/api/management/v1/principal-roles"): "管理面扩展：建 principal role",
    ("GET", "/api/management/v1/principal-roles/{principalRoleName}"): "管理面扩展：principal role 详情",
    ("PUT", "/api/management/v1/principal-roles/{principalRoleName}"): "管理面扩展：改 principal role",
    ("DELETE", "/api/management/v1/principal-roles/{principalRoleName}"): "管理面扩展：删 principal role",
    ("GET", "/api/management/v1/principal-roles/{principalRoleName}/principals"): "管理面扩展：角色下的主体",
    ("GET", "/api/management/v1/principals/{principalName}/principal-roles"): "管理面扩展：主体所属的角色",
    ("PUT", "/api/management/v1/principals/{principalName}/principal-roles"): "管理面扩展：装配主体的角色（整体替换）",
    ("DELETE", "/api/management/v1/principals/{principalName}/principal-roles/{principalRoleName}"): "管理面扩展：解除单个角色绑定",
    # ---- SSO 身份接入与主体供给（本工程扩展，三份规格都没有身份这一层）----
    # 这一组全部是「控制台需要、但规格里没有」的东西：IdP 的接入参数是部署配置，
    # 组映射是本工程自己的一张表，claim 样例是最近一次登录的替身数据。
    #
    # 仅开放登录开关与部署范围内的 scope。
    ("PUT", "/api/management/v1/identity-provider"): "保存 OIDC 登录开关与范围",
    ("GET", "/api/management/v1/identity-provider"): "OIDC 配置：生效配置（只读，无密钥字段）",
    ("POST", "/api/management/v1/identity-provider/probe"): "OIDC 配置：连通性探活（不走缓存，五步分类）",
    ("GET", "/api/management/v1/identity-provider/claim-samples"): "OIDC 配置：最近登录的 claim 形状（打码，进程内）",
    # 组 → 角色。预览与登录时的同步**共用服务端的同一段计算**（`desired()`）：
    # 分开实现的话，表现是「预览说会加两个，保存后只加了一个」。
    ("GET", "/api/management/v1/group-mappings"): "组映射：列表（组名精确匹配，关键字下推）",
    ("POST", "/api/management/v1/group-mappings"): "组映射：新建（映射到 service-admins 需二次确认）",
    ("PUT", "/api/management/v1/group-mappings/{id}"): "组映射：修改",
    ("DELETE", "/api/management/v1/group-mappings/{id}"): "组映射：删除（不回收已同步的成员关系）",
    ("POST", "/api/management/v1/group-mappings/preview"): "组映射：同步预览（与登录同步同一段计算）",
    # 手动重算一个主体的 IDP 来源角色。`groups` 必须给：服务端不保存「上次登录在哪些组」，
    # 留空就是「按不在任何组重算」——那是一次撤权，因此控制台对此单独走红色确认。
    ("POST", "/api/management/v1/principals/{principalName}/sync"): "主体：按组同步角色（幂等，空组即撤权）",
    # 表存储优化（本工程扩展，挂管理 API 基址）。三份规格里都没有它：策略与批次是
    # 服务端自己的资源，不是 Paimon 元数据的一部分。服务端实现见 OptimizationController。
    #
    # 两个回调端点（`/jobs/{id}/submission`、`/jobs/{id}/items/{itemId}`）刻意不在这里：
    # 它们的调用方是 k8s 里的任务，控制台没有那条调用路径。
    ("GET", "/api/management/v1/optimization/catalogs/{catalogName}/settings"): "优化：catalog 级默认设置（读）",
    ("PUT", "/api/management/v1/optimization/catalogs/{catalogName}/settings"): "优化：catalog 级默认设置（逐键写）",
    ("GET", "/api/management/v1/optimization/tables/{catalogName}/{databaseName}/{tableName}/policy"): "优化：表策略（含生效值与差异）",
    ("PUT", "/api/management/v1/optimization/tables/{catalogName}/{databaseName}/{tableName}/policy"): "优化：表策略（逐字段写）",
    ("POST", "/api/management/v1/optimization/tables/{catalogName}/{databaseName}/{tableName}/run"): "优化：立即优化一张表（返回新建的批次）",
    ("GET", "/api/management/v1/optimization/tables/{catalogName}/{databaseName}/{tableName}/items"): "优化：单表的执行历史",
    ("GET", "/api/management/v1/optimization/jobs"): "优化：批次列表",
    ("GET", "/api/management/v1/optimization/jobs/{jobId}"): "优化：批次详情（含表级明细）",
    ("POST", "/api/management/v1/optimization/jobs/{jobId}/retry"): "优化：重试失败的表（新建批次）",
    ("POST", "/api/management/v1/optimization/jobs/{jobId}/cancel"): "优化：取消批次",
    # 表索引管理（本工程扩展，挂管理 API 基址）：建 / 删全局索引复用优化任务的批次机制，
    # 但参数不进 catalog 默认值、表策略或调度，由前端按钮按需提交；服务端见 IndexController。
    # 执行侧把 index_type 原样透传进 CALL sys.create/drop_global_index，这里只登记两个入口。
    ("POST", "/api/management/v1/indexes/tables/{catalogName}/{databaseName}/{tableName}/build"): "索引：建全局索引（提交 CALL sys.create_global_index，复用优化批次）",
    ("POST", "/api/management/v1/indexes/tables/{catalogName}/{databaseName}/{tableName}/drop"): "索引：删全局索引（提交 CALL sys.drop_global_index，复用优化批次）",
    # 存储页的聚合端点（本工程扩展，挂管理 API 基址）：一次查询取 catalog 下全部表的
    # 当前快照统计，替代「一张表一个请求」的逐表扫描。服务端实现见
    # ManagementCatalogController#tableStats。
    ("GET", "/api/management/v1/catalogs/{catalogName}/table-stats"): "存储页：catalog 存储汇总（SQL 聚合，只读）",
    ("GET", "/api/management/v1/catalogs/{catalogName}/table-stats/tables"): "存储页：表明细的一页（远程分页，只读）",
    # 目录事件流：游标增量拉取（`?since=` 只回比它新的事件），契约见
    # docs/event-framework.md §4。两份规格都不涉及事件——这是本工程自己的
    # 审计面，服务端实现见 ConsoleEventController。只读。
    ("GET", "/api/console/v1/events"): "控制台目录事件流（游标增量拉取，只读）",
    # 数据预览：本工程第一个**真的把行数据读出来给浏览器看**的控制台端点。
    # 两份规格都不涉及读数据（协议面只搬元数据），因此按扩展端点登记。
    # 它与其他控制台端点的区别是**要判权**：TABLE 级 SELECT（不是 DESCRIBE），
    # 见 TablePreviewController。只读：不写文件、不提交快照、不做 DDL。
    ("POST", "/api/console/v1/tables/{tableId}/preview"): "表详情页数据预览（读一页行数据，TABLE 级 SELECT）",
    # 分区选择器的数据源。只读清单、不读数据文件；分区值与文件数本身是数据分布信息，
    # 因此与预览同一道门（TABLE 级 SELECT）。
    ("GET", "/api/console/v1/tables/{tableId}/snapshot-files"): "指定快照的数据文件",
    ("GET", "/api/console/v1/tables/{tableId}/partitions"): "表分区枚举（分区选择器，只读清单）",
    # 名字 → 内部 id。只为 Iceberg 表详情页存在：那一页按名字加载表
    # （LoadTableResult 里没有本服务端的 id），而预览的两个端点按 id 寻址。
    # 判权与预览同一道门（TABLE 级 SELECT），不另开一条"能确认表存在"的路。
    ("GET", "/api/console/v1/tables/lookup"): "按名字查表的内部 id（供 Iceberg 表详情页调预览）",
    # 血缘读端点（本工程扩展，挂管理 API 基址）：表级上下游与列级映射。
    # 三份规格都没有它——血缘是**跨 catalog** 的关系，不是某张表上的操作，
    # 而 catalog API 的每个端点都必须在 CatalogAccessRules 登记权限映射。
    # 服务端实现见 LineageController；三条都只读，写入口（POST /lineage/runs）
    # 只给引擎侧上报器用，控制台不登记。
    ("GET", "/api/management/v1/lineage/tables"): "表详情页血缘图（表级上下游，一次一跳，只读）",
    ("GET", "/api/management/v1/lineage/columns"): "表详情页血缘图的列映射视图（按目标列分组，只读）",
    ("GET", "/api/management/v1/lineage/column-edges"): "血缘图列级开关的批量列边（节点集合由调用方给，只读）",
    # QualityRunController：结果回写仅供执行器使用。
    ("GET", "/api/management/v1/catalogs/{catalog}/quality/schedules/{tableId}"): "查看表级质量巡检计划",
    ("PUT", "/api/management/v1/catalogs/{catalog}/quality/schedules/{tableId}"): "保存表级质量巡检计划",
    ("DELETE", "/api/management/v1/catalogs/{catalog}/quality/schedules/{tableId}"): "删除表级质量巡检计划",
    ("GET", "/api/management/v1/catalogs/{catalog}/quality/runs"): "表详情页查询质量运行历史",
    ("POST", "/api/management/v1/catalogs/{catalog}/quality/runs"): "表详情页申请质量巡检",
    ("GET", "/api/management/v1/catalogs/{catalog}/quality/runs/{runId}"): "查看单次运行及逐规则统计",
    # 数据策略（本工程扩展，挂管理 API 基址）：行过滤 / 列脱敏 / 豁免名单 / 主体白名单，
    # 一张表最多一条。服务端实现见 DataPolicyController；设计见
    # docs/row-filter-column-mask-design.md §8.3。引擎侧（Spark 扩展与 §13 的 SQL 语句）
    # 读写的是同一个对象，这里只是控制台这一个入口。GET 在表上没有策略时回 204。
    # PUT 是整份替换并带 baseVersion 乐观锁（409 不自动重试）；DELETE 物理删除——
    # SQL 侧 DROP POLICY 的 confirm-destructive 开关只约束 SQL 通道，REST 的确认由控制台自己做。
    ("GET", "/api/management/v1/policies/tables/{catalogName}/{databaseName}/{tableName}"): "表详情页数据策略（读一条策略，无策略 204）",
    ("PUT", "/api/management/v1/policies/tables/{catalogName}/{databaseName}/{tableName}"): "表详情页数据策略（整份替换，baseVersion 乐观锁）",
    ("DELETE", "/api/management/v1/policies/tables/{catalogName}/{databaseName}/{tableName}"): "表详情页数据策略（删除整条策略，控制台二次确认）",
    # 策略总览页（mockup 画面 1）：跨表列表，带 catalog 过滤 / refTable 反查 / 分页。
    # 判权在控制器：带 catalog 过滤要 CATALOG:DESCRIBE，全 catalog 要服务管理员。
    ("GET", "/api/management/v1/policies"): "数据保护总览页（跨表策略列表，条件平铺成 chip）",
    # 主体视角试算页（mockup 画面 4）：按请求体 principal（非当前调用者）判定策略
    # 四态并用预览求值链读一页数据。判权 TABLE:ALTER（试算结果本身就是策略内容）；
    # 只读、不落库，唯一副作用是预览自身的 TABLE_PREVIEWED 审计（操作者本人）。
    ("POST", "/api/management/v1/policies/tables/{catalogName}/{databaseName}/{tableName}/dry-run"): "主体视角试算页（以指定主体求值一页预览，四态回显）",
    # ------------------------------------------------------------------ 执行集群
    # catalog 级执行集群（优化任务提交到哪个 k8s、用什么身份）。**六个端点全挂在 catalog 下**，
    # 不引入一级资源：一个 catalog 最多一份配置，既没有「列出全部执行集群」的需求
    # （catalog 列表每行已带摘要），也不存在「不属于任何 catalog 的执行集群」。
    # 服务端实现见 ExecutionClusterController。为什么算扩展端点而不进规格：
    # Polaris 的规格里没有这个概念（它不做优化任务），而这五个端点服务的是
    # 本工程自己的调度链路，写进规格只会让「实现 Polaris」的边界变模糊。
    # 判权：读 CATALOG_ALL:DESCRIBE、改与探活 CATALOG:ALTER、删 CATALOG:DROP——
    # 探活也判 ALTER，因为它会触发真实的 STS 调用与 dry-run 建 Job（审计日志可见）。
    ("GET", "/api/management/v1/catalogs/{catalogName}/execution-cluster"): "执行集群配置（读；没配时 404，凭据只回摘要不回明文）",
    ("PUT", "/api/management/v1/catalogs/{catalogName}/execution-cluster"): "执行集群配置（整份替换，entityVersion 乐观锁，密文留空=不改）",
    ("DELETE", "/api/management/v1/catalogs/{catalogName}/execution-cluster"): "执行集群配置（删除整份，含凭据，控制台二次确认）",
    ("POST", "/api/management/v1/catalogs/{catalogName}/execution-cluster/kubeconfig/parse"): "kubeconfig 只解析不落库（逐 context 给 OK/WARN/不支持/不可用）",
    ("POST", "/api/management/v1/catalogs/{catalogName}/execution-cluster/probe"): "五问探活（凭据/身份/权限/准入/回调；?full=false 只跑前三步）",

    # ---- 敏感数据识别（本工程扩展，挂管理 API 基址）----
    # 四份规格（catalog / iceberg / management / lance）都不涉及「识别数据里的敏感内容」，
    # 因此整组按扩展端点登记。服务端实现见 SensitiveTypeController /
    # SensitivityScanController / ColumnTagController / SensitivitySettingsController；
    # 设计见 docs/sensitive-data-design.md。
    #
    # **路径与设计稿 §9 的写法不同**：§9 写 `/api/catalogs/{c}/...`，但服务端
    # `WebConfig.addInterceptors` 的受管前缀只含 `/v1/**`、`/lance/v1/**`、
    # `/api/catalog/v1/**`、`/api/management/v1/**`、`/api/console/v1/**`——
    # 照字面挂会落在受管前缀之外，变成**匿名可调**。这里按实际实现登记。
    #
    # 判权在控制器：类型表**归服务管理员**（这张表没有 catalog 列，类型是全局的）；
    # 扫描/标签/设置按 catalog 判 DESCRIBE（读）或 ALTER（写）。
    # 有意**不**登记的两条（P4 的第二半才有）：`/sensitivity-scans/{id}/submission` 与
    # `/items/{id}`——下推作业的回调口，调用方是 k8s 里的任务而不是控制台。
    # `/sensitivity-schedules` 的五条在调度骨架落地后**从「不登记」翻成「登记」**：
    # `#schedules` 屏从「生成一行 curl」的过渡态改成了 CRUD，五条端点都被它调用。
    # `decide` 与两条抑制项端点已在 P1 补齐，因此同样**从「不登记」翻成「登记」**。
    ("GET", "/api/management/v1/sensitive-types"): "敏感类型清单（内置 + 自定义，全局资源，判服务管理员）",
    ("POST", "/api/management/v1/sensitive-types"): "新建自定义类型（builtin 恒 false，判服务管理员）",
    ("GET", "/api/management/v1/sensitive-types/{typeCode}"): "敏感类型详情（含五层探测器配置与 configuredLayers）",
    ("PUT", "/api/management/v1/sensitive-types/{typeCode}"): "改类型（含内置；last-write-wins，无乐观锁；改权重进审计）",
    ("DELETE", "/api/management/v1/sensitive-types/{typeCode}"): "删类型（内置返 409，只可停用）",
    ("POST", "/api/management/v1/sensitivity-scans"): "发起扫描（返 202，扫描是长任务；判 CATALOG:ALTER）",
    ("GET", "/api/management/v1/sensitivity-scans"): "扫描历史（含 execution / triggerType 两列；不带 catalog 要服务管理员）",
    ("GET", "/api/management/v1/sensitivity-scans/{scanId}"): "单次扫描详情与计数（含 tablesFailed 与 B 路线的 Job 坐标）",
    ("GET", "/api/management/v1/sensitivity-findings"): "命中清单 / 人审队列（catalog 必填；state=PENDING 即待审队列）",
    ("POST", "/api/management/v1/sensitivity-findings:decide"): "批量确认/拒绝（确认落 MANUAL 标签，拒绝落永久抑制项；判 CATALOG:ALTER）",
    ("GET", "/api/management/v1/sensitivity-suppressions"): "永久抑制项清单（含已解禁的；判 CATALOG:DESCRIBE）",
    ("DELETE", "/api/management/v1/sensitivity-suppressions/{id}"): "显式解禁（置 enabled=false 不删行；判 CATALOG:ALTER）",
    ("GET", "/api/management/v1/column-tags"): "列级标签查询 + 覆盖率（对外主接口；coverage 只随范围变）",
    ("PUT", "/api/management/v1/column-tags"): "手工打标（upsert，更新带 entityVersion 乐观锁；source 恒 MANUAL）",
    ("DELETE", "/api/management/v1/column-tags/{id}"): "删标签（回 204；同时写抑制项，否则下次扫描会复活）",
    ("GET", "/api/management/v1/sensitivity-settings"): "catalog 级治理设置（含 resolved* 生效值；判 CATALOG:ALTER）",
    ("PUT", "/api/management/v1/sensitivity-settings"): "改 catalog 级设置（entityVersion = catalog 自己的版本号；变更进审计）",

    # --- 定时调度项（`#schedules` 屏；P4 的 catalog 自建调度）
    # 读 CATALOG:DESCRIBE、写 CATALOG:ALTER；列表不带 catalog 时要服务管理员。
    # 五条都必须在控制台里真的被调用：`#schedules` 已从过渡态改成 CRUD。
    ("GET", "/api/management/v1/sensitivity-schedules"): "调度项清单（不分页；按 catalog 过滤，跨 catalog 要服务管理员）",
    ("POST", "/api/management/v1/sensitivity-schedules"): "新建调度项（同名 409；cron 写入前解析，非法 / 永不匹配 400）",
    ("GET", "/api/management/v1/sensitivity-schedules/{id}"): "调度项详情（编辑器打开时取当前值；不存在 404，id 非数字 400）",
    ("PUT", "/api/management/v1/sensitivity-schedules/{id}"): "改调度项（整份替换；改名 400；每次重算 next_run_at；entityVersion 乐观锁）",
    ("DELETE", "/api/management/v1/sensitivity-schedules/{id}"): "删调度项（真删；停用是 PUT enabled=false，两者语义不同）",
    # 表索引元数据（全局索引 / 删除向量等）。数据来自 Paimon 的 $table_indexes 系统表，
    # 由服务端用 Paimon Java SDK 直接读取、不依赖 Spark；表详情页「索引」页签调用它。
    # 两份规格（catalog / management）都不涉及这件事——读索引不是 Paimon 元数据操作，
    # 规格面只搬 snapshot / tag / branch，因此按扩展端点登记（服务端见 TableController#listIndexes）。
    ("GET", "/v1/{prefix}/databases/{database}/tables/{table}/indexes"): "表详情页「索引」Tab：Paimon $table_indexes 系统表读取（Java SDK，无 Spark）",
}

problems = []
checks = 0


def check(description, ok, detail=""):
    global checks
    checks += 1
    print(("  [OK]   " if ok else "  [FAIL] ") + description)
    if not ok:
        problems.append(description)
        if detail:
            for line in str(detail).splitlines():
                print("         " + line)


def read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


# ------------------------------------------------------------------ 0. 解析输入

endpoints_source = read(ENDPOINTS_JS)
# 形如 `  listDatabases: { method: 'GET', path: '/v1/{prefix}/databases' },`
entry_pattern = re.compile(
    r"^\s*(\w+):\s*\{\s*method:\s*'([A-Z]+)',\s*path:\s*'([^']+)'\s*\},?\s*$", re.M)
endpoints = {}
duplicate_names = []
for match in entry_pattern.finditer(endpoints_source):
    name, method, path = match.group(1), match.group(2), match.group(3)
    if name in endpoints:
        duplicate_names.append(name)
    endpoints[name] = (method, path)

catalog_paths = yaml.safe_load(read(CATALOG_SPEC))["paths"]
iceberg_paths = yaml.safe_load(read(ICEBERG_SPEC))["paths"]
management_paths = yaml.safe_load(read(MANAGEMENT_SPEC))["paths"]
lance_paths = yaml.safe_load(read(LANCE_SPEC))["paths"]

spec_routes = set()
for path, operations in catalog_paths.items():
    for method in operations:
        spec_routes.add((method.upper(), path))
for path, operations in iceberg_paths.items():
    for method in operations:
        spec_routes.add((method.upper(), path))
# Lance 规格里的路径是 `/v1/...`，服务端把它挂在前缀 `/lance` 下（控制台也照这个写）。
for path, operations in lance_paths.items():
    for method in operations:
        spec_routes.add((method.upper(), LANCE_PATH_PREFIX + path))
# 官方管理规格的路径自带 `/v1/{prefix}`（catalog API 的基址），不拼管理面基址；
# 扩展端点在 `/api/management/v1/**` 下、没有规格，靠 EXTENSION_ENDPOINTS 兜底。
for path, operations in management_paths.items():
    for method in operations:
        spec_routes.add((method.upper(), path))

console_routes = {(method, path) for method, path in endpoints.values()}
all_problems_before = len(problems)

# ------------------------------------------------------------------ 1. 端点存在

print("1. 端点存在性")
missing = sorted(console_routes - spec_routes - set(EXTENSION_ENDPOINTS))
check(f"endpoints.js 的 {len(console_routes)} 条路径都能在规格或扩展白名单中找到",
      not missing,
      "\n".join(f"{method} {path}" for method, path in missing))
check("endpoints.js 中没有重名的端点",
      not duplicate_names,
      ", ".join(duplicate_names))

# ------------------------------------------------------------------ 2. 白名单

print("2. 扩展端点白名单")
stale = sorted(set(EXTENSION_ENDPOINTS) - console_routes)
check("白名单里的扩展端点都在控制台中被使用（没有过期条目）",
      not stale,
      "\n".join(f"{method} {path}" for method, path in stale))
unjustified = sorted(route for route in EXTENSION_ENDPOINTS if not EXTENSION_ENDPOINTS[route])
check("每个扩展端点都写明了理由", not unjustified)

# ------------------------------------------------------------------ 3. 端点引用

print("3. 端点引用")
source_files = []
for base, _, files in os.walk(os.path.join(CONSOLE_DIR, "src")):
    for name in files:
        if name.endswith((".js", ".vue")):
            source_files.append(os.path.join(base, name))
all_source = "\n".join(read(path) for path in source_files)

# `download` 也算引用：它是下载端点的调用入口（响应按二进制处理，见 client.js），
# 与 get/post 等动词一样按端点名调用，不认就会把下载端点误判成死条目
called = set(re.findall(r"\b(?:get|post|put|del|request|download)\(\s*'(\w+)'", all_source))
unknown = sorted(called - set(endpoints))
check(f"src/ 中按名字调用的 {len(called)} 个端点都已声明",
      not unknown,
      ", ".join(unknown))

# ------------------------------------------------------------------ 4. 死条目

print("4. 无死条目")
unused = sorted(name for name in endpoints if name not in called)
check(f"endpoints.js 声明的 {len(endpoints)} 个端点都在 src/ 中被调用过",
      not unused,
      ", ".join(unused))

# ------------------------------------------------------------------ 5. 基址一致

print("5. 基址一致")
vite_source = read(VITE_CONFIG)
router_source = read(ROUTER)
expected_out = os.path.relpath(CONSOLE_ASSETS, CONSOLE_DIR)

check(f"vite.config.js 的 base 为 {CONSOLE_BASE}",
      f"base: '{CONSOLE_BASE}'" in vite_source,
      "未找到 base 配置")
check(f"vite.config.js 的 outDir 指向 {expected_out}",
      f"outDir: '{expected_out}'" in vite_source,
      "未找到 outDir 配置")
check(f"路由的 history base 为 {CONSOLE_BASE}",
      f"createWebHistory('{CONSOLE_BASE}')" in router_source,
      "未找到 createWebHistory 配置")
# 服务端侧：静态资源处理器与转发目标
web_config = read(os.path.join(
    ROOT,
    "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/config/ConsoleWebConfig.java"))
check("服务端静态资源位置与构建输出目录一致",
      f'CONSOLE_LOCATION = "classpath:/static{CONSOLE_BASE}"' in web_config,
      "ConsoleWebConfig 中的资源位置不是 classpath:/static/console/")
check("client.js 的默认 API 基址是同源（空串）",
      "return localStorage.getItem(BASE_URL_KEY) || ''" in read(CLIENT_JS),
      "默认基址不是同源，会让生产构建后的相对路径请求打到别处")

# 查询串只能住在 params.query：buildPath 只从那里取。曾有调用方把 prefix/database/table
# 平铺在 params 顶层——buildPath 只替换路径占位符，多余的键被静默丢掉，请求原样发出
# （GET /api/console/v1/tables/lookup 一个参数都没带），服务端回
# "Required parameter 'prefix' is not present"，从 400 里看不出前端少传了什么。
# 顶层 query 已有守卫（request 里那个 throw），这一条钉的是 buildPath 对
# 「既不是路径占位符也不是 query 的键」的当场抛错——错形状在拼 URL 这最后一道口上响。
check("buildPath 拒收既非路径参数也非 query 的 params 键（静默丢弃会变成无参请求）",
      "placeholders.includes(key)" in read(CLIENT_JS) and "请写进 params.query" in read(CLIENT_JS),
      "守卫不在，错形状的参数会静默丢掉，服务端只看到一个缺参 400")

# 令牌端点的路径在两处出现：控制台的契约表，以及服务端下发给前端的 tokenEndpoint
# （外部 OAuth 客户端按它对接）。控制台实际上用的是自己的契约表，两者不一致时
# 外部客户端打的是对的、浏览器登录打的是错的——「只有登录按钮坏」这种故障
# 很难从现象反推回原因，因此在这里钉死。
auth_controller = read(os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/web/ConsoleAuthController.java"))
advertised = re.search(r'TOKEN_ENDPOINT\s*=\s*"([^"]+)"', auth_controller)
console_token_path = endpoints.get("token", (None, None))[1]
check("控制台的令牌端点与服务端下发的 tokenEndpoint 一致",
      advertised is not None and console_token_path == advertised.group(1),
      f"endpoints.js={console_token_path}，ConsoleAuthController="
      f"{advertised.group(1) if advertised else '未找到 TOKEN_ENDPOINT 常量'}")

# ------------------------------------------------------------------ 6. 产物完整

print("6. 构建产物完整")
index_path = os.path.join(CONSOLE_ASSETS, "index.html")
exists = os.path.isfile(index_path)
# 「已构建」而不是「已提交」：产物不入库（见 .gitignore 那段说明）。
# 正常路径下 `mvn package` 会在 generate-resources 阶段把前端构建出来；
# 这条挡的是「用 -Dfrontend.skip=true 打包、却没先铺好产物」。
check("入口页 index.html 已构建", exists,
      f"{index_path}\n  → 跑 ./scripts/build-console.sh，或直接 mvn package（需要 Node 20+）")
if exists:
    html = read(index_path)
    referenced = re.findall(r'(?:src|href)="(/console/[^"]+)"', html)
    check("入口页引用了构建产物", bool(referenced))
    missing_assets = [
        ref for ref in referenced
        if not os.path.isfile(os.path.join(CONSOLE_ASSETS, ref[len(CONSOLE_BASE):]))
    ]
    check(f"入口页引用的 {len(referenced)} 个资源都存在",
          not missing_assets,
          "\n".join(missing_assets))

# 上面三条查「产物在磁盘上是否自洽」；下面两条查「它在不在版本库里」——而期望是
# **不在**。方向看着反直觉，理由是这个仓库在这件事上翻过两次车：
#
#   - 曾经 `.gitignore` 里有一行 `static/console`，而 docs/console.md §1、README、
#     server/pom.xml 四处都写着「产物随源码入库」。文件都在磁盘上、索引里一个没有，
#     `git status` 一片干净，只有新克隆的仓库打出没有 /console 的 jar。
#   - 后来改成入库，机械检查换成「目录没被忽略 + 入口页已被跟踪」。
#     代价是每次前端改动都要提交 80 多个哈希文件。
#   - 现在（2026-10-30）改回**不入库**，于是这两条断言跟着反过来。
#
# 所以这里要挡的不是「漏提交」，而是「有人 `git add -f` 把产物又塞回索引」——
# 那会让 .gitignore 里那段说明重新变成空话，而且完全看不出异常（多了一批文件而已）。
# 只加前一条不够：`git add -f` 能绕过 ignore 但绕不过「已跟踪」这条。
def git(*args):
    """跑一次 git，返回退出码；git 不可用或 ROOT 不在仓库里时返回 None。"""
    if not shutil.which("git"):
        return None
    try:
        done = subprocess.run(["git", "-C", ROOT, *args],
                              capture_output=True, text=True, check=False)
    except OSError:
        return None
    if done.returncode == 128 and "not a git repository" in done.stderr:
        return None
    return done.returncode


if git("rev-parse", "--git-dir") is None:
    print("  [SKIP] 不在 git 仓库里（或没有 git），跳过「产物是否入库」两条")
else:
    assets_rel = os.path.relpath(CONSOLE_ASSETS, ROOT)
    check("产物目录已被 .gitignore 排除",
          git("check-ignore", "-q", "--", assets_rel) == 0,
          f"{assets_rel} 没有被忽略：构建产物不该入库（见仓库根 .gitignore 那段说明），"
          "每改一次前端就会多出几十个哈希文件的 diff")
    check("产物没有被版本库跟踪",
          git("ls-files", "--error-unmatch", "--",
              os.path.join(assets_rel, "index.html")) != 0,
          f"{assets_rel}/index.html 仍被跟踪：文件已入库，.gitignore 对它不再生效"
          "（ignore 只作用于未跟踪文件）。产物改回不入库时需 `git rm -r --cached` 摘掉索引，"
          "并确认 server POM 的 frontend-maven-plugin 仍在 generate-resources 构建前端")

# ------------------------------------------------------------------ 7. 产物新鲜度

print("7. 构建产物新鲜度")
if not exists:
    print("  [SKIP] 入口页不存在，先构建再谈新鲜度")
else:
    built_at = os.path.getmtime(index_path)
    stale = []
    watched = [VITE_CONFIG, os.path.join(CONSOLE_DIR, "package.json")]
    for base, _, files in os.walk(os.path.join(CONSOLE_DIR, "src")):
        watched.extend(os.path.join(base, name) for name in files)
    for path in watched:
        if os.path.isfile(path) and os.path.getmtime(path) > built_at:
            stale.append(os.path.relpath(path, ROOT))
    check("构建产物不比控制台源码旧",
          not stale,
          "以下文件晚于构建产物，需要重新执行 npm run build：\n" + "\n".join(stale))

# ------------------------------------------------------------------ 8. 对话框状态

print("8. 对话框（打开/关闭时的状态残留）")

# 对话框默认常驻 DOM，内部维护副本的组件只在创建时读一次 props，
# 于是第二次打开（编辑）时表单还停在上一次的值上——保存就会把 A 类型改写成 B 类型。
# `destroy-on-close` 让每次打开都拿到新实例，是这条链路最便宜的保险。
dialog_status = []
vue_files = sorted(
    os.path.join(base, name)
    for base, _, names in os.walk(os.path.join(CONSOLE_DIR, "src"))
    for name in names if name.endswith(".vue"))

for path in vue_files:
    text = read(path)
    for match in re.finditer(r"<el-dialog\b[^>]*>", text, re.S):
        tag = match.group(0)
        if "destroy-on-close" not in tag:
            line = text[:match.start()].count("\n") + 1
            dialog_status.append(
                f"{os.path.relpath(path, ROOT)}:{line} 缺少 destroy-on-close")

dialogs = sum(len(re.findall(r"<el-dialog\b", read(p), re.S)) for p in vue_files)
check(f"全部 {dialogs} 个对话框都声明了 destroy-on-close",
      not dialog_status,
      "\n".join(dialog_status))

# ------------------------------------------------------------------ 9. 下拉选项

print("9. 下拉选项（el-select 的候选来源）")

# `el-select` 漏写 `el-option` 时，它不是一个「空列表」，而是一个点开只写「无数据」的面板：
# 带着 `allow-create` 还能让用户手工敲进去，看着像是能用；没有就成了一个点了没反应的下拉。
# 关键在于这类漏写**编译、类型检查、单元测试全都不会报**——只有在浏览器里点一下才暴露，
# 于是最容易被当成「某个下拉坏了」的偶发问题。所以在这里逐个数出来，让它变成静态可查。
empty_selects = []
select_count = 0
FREE_INPUT_MARK = "el-select-free-input"


def blank_comments(source):
    """把 HTML 注释换成等长空白，但原样保留 `el-select-free-input` 标记。

    换成等长空白而不是删掉，是为了让后面报出的行号仍然是文件里的真实行号。
    保留标记，则是为了让「有意的自由输入」能豁免下面这条检查——豁免写在源码里，
    评审时看得见；藏一张名单在脚本里就没人知道它为什么被放过了。
    """
    def repl(match):
        text = match.group(0)
        parts = []
        rest = text
        while True:
            idx = rest.find(FREE_INPUT_MARK)
            if idx < 0:
                parts.append(re.sub(r"[^\n]", " ", rest))
                break
            parts.append(re.sub(r"[^\n]", " ", rest[:idx]))
            parts.append(FREE_INPUT_MARK)  # 原样保留，长度不变
            rest = rest[idx + len(FREE_INPUT_MARK):]
        return "".join(parts)
    return re.sub(r"<!--.*?-->", repl, source, flags=re.S)


# 标记在 blank_comments 之后仍然长这样
MARK_PLACEHOLDER = FREE_INPUT_MARK

for path in vue_files:
    text = blank_comments(read(path))
    for match in re.finditer(r"<el-select\b", text):
        select_count += 1
        line = text[:match.start()].count("\n") + 1
        location = f"{os.path.relpath(path, ROOT)}:{line}"
        # 标记写在 el-select 紧邻的上方（注释换行也算在内，故留一段余量）
        if MARK_PLACEHOLDER in text[max(0, match.start() - 400):match.start()]:
            continue
        rest = text[match.start():]
        # 只看 select 自己的开始标签：内部 <el-option ... /> 也是自闭合的，
        # 直接找「第一个 />」会把它错当成 select 自闭合，从而把所有正常写法误判成漏写。
        open_tag = re.match(r"<el-select\b[^>]*>", rest, re.S)
        if open_tag is None:
            empty_selects.append(f"{location} 的开始标签没有正常闭合")
            continue
        if open_tag.group(0).endswith("/>"):
            empty_selects.append(
                f"{location} 写成自闭合标签，无法携带 el-option；"
                f"若确是有意的自由输入，在其上方加 <!-- {FREE_INPUT_MARK} --> 说明")
            continue
        body = rest[open_tag.end():]
        close_tag = body.find("</el-select>")
        if close_tag == -1:
            empty_selects.append(f"{location} 找不到配对的 </el-select>")
            continue
        if not re.search(r"<el-option\b|<el-option-group\b|:options\s*=", body[:close_tag]):
            empty_selects.append(
                f"{location} 没有 el-option / el-option-group / :options；"
                f"若确是有意的自由输入，在其上方加 <!-- {FREE_INPUT_MARK} --> 说明")

check(f"全部 {select_count} 个下拉都声明了候选来源（或显式豁免为自由输入）",
      not empty_selects,
      "\n".join(empty_selects))

# ------------------------------------------------------------------ 10. 静态凭据

print("10. 静态凭据（表单 ↔ 服务端字段与能力开关）")

# catalog 自带的 AK/SK 是超出规格的扩展，它这条链路横跨四个文件：服务端 DTO 声明字段、
# StorageConfigs 决定哪些类型有这对字段、ConsoleDtos / ConsoleMetaService 把「本部署能不能
# 加密落库」报给前端、前端据此决定渲染与校验。任何一处漏改的表现都是「填了没反应」
# 或「填完才吃一个 400」——都是要真点进去才发现的那类问题，因此在这里静态钉住。
storage_dtos = read(STORAGE_DTOS)
storage_configs = read(STORAGE_CONFIGS)
fields_vue = read(STORAGE_CONFIG_FIELDS)


def record_shapes(source):
    """从 Java record 声明里取「参数列表」与「storageType() 返回的枚举值」。

    不另抄一份「哪个 record 对应哪个 storageType」的名单：抄了就会漂移，
    而漂移的表现是校验静默放过一个已经改了名字的类型。
    """
    shapes = {}
    for match in re.finditer(r"public record (\w+)\(", source):
        name = match.group(1)
        tail = source[match.end():]
        next_record = re.search(r"\n    public record ", tail)
        block = tail[:next_record.start()] if next_record else tail
        # 字段注解可能带括号和逗号，不能把注解的右括号当成 record 参数的终点。
        declaration = re.sub(r"@[\w.]+\s*\([^()]*\)", "", block)
        header = declaration.partition(")")[0]
        wire = re.search(r"ManagementEnums\.StorageType\.(\w+)", block)
        shapes[name] = (header, wire.group(1) if wire else None)
    return shapes


def parameter_names(header):
    """record 头里的参数名。先去掉泛型（`List<String>` 里的逗号不参与分隔）。"""
    names = []
    for part in re.sub(r"<[^>]*>", "", header).split(","):
        part = part.strip()
        if part:
            names.append(re.split(r"\s+", part)[-1])
    return names


shapes = record_shapes(storage_dtos)
by_type = {wire: name for name, (_, wire) in shapes.items() if wire}

# 哪几种类型承载这对 AK/SK：**从 DTO 的 record 参数反推**，不读服务端的方法名。
# 曾经这里钉的是 `supportsStaticCredentials` 里的 `instanceof` 分支，而那个方法
# 后来改名并扩了语义（多出 Azure / GCS，它们存的是别的秘密，没有这对字段），
# 于是检查红在一句「未解析出 instanceof 分支」上——它守的其实是「两边同一张名单」，
# 而名单的真源一直是 `StorageDtos` 里各 record 的字段。
vue_keys_source = re.search(
    r"STATIC_CREDENTIAL_KEYS\s*=\s*\[([^\]]*)\]", fields_vue)
vue_credential_keys = set(re.findall(r"'([^']+)'", vue_keys_source.group(1))) \
    if vue_keys_source else {"accessKeyId", "secretAccessKey"}

server_types = sorted(
    wire for wire, name in by_type.items()
    if name in shapes and vue_credential_keys <= set(parameter_names(shapes[name][0])))

vue_types_source = re.search(
    r"STATIC_CREDENTIAL_TYPES\s*=\s*\[([^\]]*)\]", fields_vue)
vue_types = sorted(re.findall(r"'([^']+)'", vue_types_source.group(1))) \
    if vue_types_source else []

check("表单承载静态凭据的类型与服务端有那对字段的类型一致",
      server_types and vue_types == server_types,
      f"StorageDtos.java={server_types or '没有 record 带这对字段'}，"
      f"StorageConfigFields.vue={vue_types or '未找到 STATIC_CREDENTIAL_TYPES'}")

vue_keys_source = re.search(
    r"STATIC_CREDENTIAL_KEYS\s*=\s*\[([^\]]*)\]", fields_vue)
vue_keys = sorted(re.findall(r"'([^']+)'", vue_keys_source.group(1))) \
    if vue_keys_source else []
# 「像凭据的」参数名。新加第三个凭据字段却忘了在表单里处理时，这条会报出来
CREDENTIAL_HINT = re.compile(r"(?i)accesskey|secret|credential")

mismatched = []
for wire in vue_types:
    shape = shapes.get(by_type.get(wire, ""), None)
    if shape is None:
        mismatched.append(f"{wire} 在 StorageDtos.java 里找不到对应的 record")
        continue
    declared = sorted(name for name in parameter_names(shape[0])
                      if name != "credentialSource" and CREDENTIAL_HINT.search(name))
    if declared != vue_keys:
        mismatched.append(f"{wire}: 服务端 {declared}，前端 {vue_keys}")
check(f"三种类型的凭据字段名与服务端 DTO 逐字一致（{vue_keys or '未知'}）",
      vue_keys and not mismatched,
      "\n".join(mismatched))

# 这两个字段是本工程加的：万一上游规格哪天也加了同名但语义不同的字段，
# 这条会失败，提醒先去对齐语义再决定是否还叫「扩展」。
management_schemas = (yaml.safe_load(read(MANAGEMENT_SPEC)).get("components")
                      or {}).get("schemas") or {}


def schema_properties(schema):
    names = set(schema.get("properties") or {}) if isinstance(schema, dict) else set()
    for part in (schema or {}).get("allOf") or []:
        if isinstance(part, dict):
            names |= set(part.get("properties") or {})
    return names


spec_properties = (schema_properties(management_schemas.get("StorageConfigInfo"))
                   | schema_properties(management_schemas.get("AwsStorageConfigInfo")))
overlapping = sorted(set(vue_keys) & spec_properties)
check("规格里没有这两个字段（它们确实是本工程的扩展）",
      bool(vue_keys) and not overlapping,
      f"管理规格的 StorageConfigInfo / AwsStorageConfigInfo 已含 {overlapping}，"
      f"需要重新确认语义后再决定是否沿用同一组字段名")

console_dtos = read(CONSOLE_DTOS)
meta_service = read(CONSOLE_META_SERVICE)
check("服务端在 meta 里声明并如实赋值 staticCredentialsEnabled",
      "boolean staticCredentialsEnabled" in console_dtos and "cipher.available()" in meta_service,
      "ConsoleDtos.Enums 需要声明该字段，ConsoleMetaService.enums() 需要传 cipher.available()")

catalogs_view = read(CATALOGS_VIEW)
catalog_form_view = read(CATALOG_FORM_VIEW)
wiring = {
    "表单页从 meta 取值": "enums?.staticCredentialsEnabled" in catalog_form_view,
    "表单页传给存储表单": ':static-credentials-enabled="staticCredentialsEnabled"' in catalog_form_view,
    "表单声明该 prop": "staticCredentialsEnabled: { type: Boolean, default: false }" in fields_vue,
}
check("能力开关从 meta 一路传到表单的 prop",
      all(wiring.values()),
      "\n".join(name for name, ok in wiring.items() if not ok))

check("能力关着时表单给出可操作的提示（而不是把字段藏起来）",
      "lakehouse.rest.storage.credential-secret-key" in fields_vue
      and "openssl rand -base64 32" in fields_vue,
      "StorageConfigFields.vue 应说明该开哪个配置项以及生成密钥的命令")

# 读路径的脱敏：`toDto` 只要漏掉这一层，密文就会原样出现在每个 catalog 的响应里
# ——而客户端拿到一串 base64 并不会报错，它只会安静地把密文当成配置再写回去。
check("管理 API 读路径对存储配置脱敏（withoutSecrets）",
      "withoutSecrets" in read(MANAGEMENT_CATALOG_SERVICE),
      "ManagementCatalogService 的 toDto 需要在返回前抹掉 secretAccessKey 的密文")

# ------------------------------------------------------------------ 11. 优化参数键

print("11. 优化参数键（表单字段 ↔ 服务端 KNOWN_KEYS）")

# 存储优化的每一项动作允许出现哪些参数键，由服务端的 OptimizationOptions.KNOWN_KEYS
# （Paimon）、IcebergOptimizationOptions.KNOWN_KEYS（Iceberg）与
# LanceOptimizationOptions.KNOWN_KEYS（Lance）定义；键名写错的表现是保存时吃一个
# 400「Unknown compact option」——编译器、类型检查与单元测试都不会报，
# 只有点进去保存一次才发现。因此在这里把三处逐字比一遍。
#
# **三种格式各一套键，且两两不重合**：`retain-min`（Paimon，最少保留几个快照）、
# `retain-last`（Iceberg，保留最后几个）、`target-rows-per-fragment`（Lance，
# 目标碎片**行数**）是三套口径完全不同的键。共用一套的话，保存时会 400，
# 或者更糟——互不认识却都被收下，然后静默不生效。因此下面按格式各比一次。
#
# 比的是「前端那份字段定义」而不是前端再抄一份名单：字段定义是渲染表单的依据，
# 也是提交时唯一会出现在请求体里的键，它跟服务端对不上就是真的对不上。
opt_util = read(OPTIMIZATION_UTIL)


def server_option_keys(source, wire_of):
    """服务端某个参数类里的 {动作 wire 名: 排序后的键名}。

    解析的是两件东西：`public static final String STRATEGY = "strategy";` 这样的键常量，
    与 `Action.XXX, Set.of(...)` 这样的「动作 → 键集合」映射，两者用动作常量名对上。
    动作常量本身（`COMPACT("compact", "Compaction")`）只在 `OptimizationOptions` 里声明一次，
    Iceberg 与 Lance 那两份用的是同一个枚举，所以 `wire_of` 由调用方传进来、不从本类里找。
    Lance 的 `Action.ORPHAN, Set.of()`（空集）也能被解析出来——`[^)]*` 允许为空，
    而「空集」正是要断言的东西，不能让它悄悄消失。
    不写死对照表，抄了就会漂移。
    """
    literals = dict(re.findall(r'public static final String (\w+)\s*=\s*"([^"]+)";', source))
    keys = {}
    for constant, names in re.findall(r"Action\.(\w+),\s*Set\.of\(([^)]*)\)", source):
        wire = wire_of.get(constant)
        if wire is None:
            continue
        resolved = []
        for name in names.split(","):
            name = name.strip()
            if not name:
                continue
            # 解析不出的常量名原样带上：与其静默漏掉一个键，不如让它在这里显形
            resolved.append(literals.get(name, "<未解析:" + name + ">"))
        keys[wire] = sorted(resolved)
    return keys


def console_field_keys(source, marker):
    """前端某个字段表里的 {动作 wire 名: 排序后的 `key:` 值}。

    `marker` 是那张表的声明（`const PAIMON_FIELDS = {` / `const ICEBERG_FIELDS = {` /
    `const LANCE_FIELDS = {`）：从它起、到下一个顶层声明（顶格 `const` / `export` /
    `function`）前为止。
    段内的动作块以两格缩进的 `compact: [` 起头——两格是这张表的层级，
    因此不会误吃动作元数据里那些顶格与四格缩进的东西。
    """
    start = source.index(marker) + len(marker)
    tail = source[start:]
    end = re.search(r"^(?:const|export|function)\s", tail, re.M)
    block = tail[:end.start()] if end else tail
    marks = [(match.group(1), match.start()) for match in re.finditer(r"^  ([a-z]+): \[", block, re.M)]
    keys = {}
    for index, (wire, offset) in enumerate(marks):
        stop = marks[index + 1][1] if index + 1 < len(marks) else len(block)
        keys[wire] = sorted(re.findall(r"key: '([^']+)'", block[offset:stop]))
    return keys


def compare_option_keys(label, server_keys, frontend_keys):
    """逐动作比一次，返回不一致的描述（空列表表示一致）。"""
    differences = []
    for wire in sorted(set(server_keys) | set(frontend_keys)):
        server = server_keys.get(wire, [])
        front = frontend_keys.get(wire, [])
        if server != front:
            differences.append(f"{label} {wire}: 服务端 {server}，前端 {front}")
            continue
        if any(name.startswith("<未解析:") for name in server):
            differences.append(f"{label} {wire}: 服务端有一处常量没解析出来 {server}")
    return differences


optimization_source = read(OPTIMIZATION_OPTIONS)
# 动作常量名 → wire 名（`COMPACT("compact", "Compaction")`）。三种格式共用这一个枚举，
# 因此只解析一次，三个参数类都用它。
action_wire = dict(re.findall(r'(\w+)\("([a-z]+)",\s*"', optimization_source))
paimon_server_keys = server_option_keys(optimization_source, action_wire)
iceberg_server_keys = server_option_keys(read(ICEBERG_OPTIMIZATION_OPTIONS), action_wire)
lance_server_keys = server_option_keys(read(LANCE_OPTIMIZATION_OPTIONS), action_wire)
paimon_frontend_keys = console_field_keys(opt_util, "const PAIMON_FIELDS = {")
iceberg_frontend_keys = console_field_keys(opt_util, "const ICEBERG_FIELDS = {")
lance_frontend_keys = console_field_keys(opt_util, "const LANCE_FIELDS = {")

paimon_differences = compare_option_keys("Paimon", paimon_server_keys, paimon_frontend_keys)
check(f"{len(paimon_server_keys)} 项动作的 Paimon 参数键与服务端 KNOWN_KEYS 逐字一致",
      bool(paimon_server_keys) and not paimon_differences,
      "\n".join(paimon_differences))

# Iceberg 那一份必须**真的不同**：两套键若能对上同一批键名，说明有人把 Iceberg 的
# 字段直接复制了 Paimon 那份（`retain-min` 之类会一起跟过来），这条就是那道闸。
iceberg_differences = compare_option_keys("Iceberg", iceberg_server_keys, iceberg_frontend_keys)
check(f"{len(iceberg_server_keys)} 项动作的 Iceberg 参数键与服务端 KNOWN_KEYS 逐字一致",
      bool(iceberg_server_keys) and not iceberg_differences
      and iceberg_frontend_keys != paimon_frontend_keys,
      "\n".join(iceberg_differences) if iceberg_differences
      else "Iceberg 与 Paimon 的参数字段完全相同——Iceberg 那份大概率是复制过来的")

# Lance 那一份的错法与 Iceberg 不同，需要单独钉住：
#
#   · **orphan 是空集**。服务端 KNOWN_KEYS 里 `Action.ORPHAN, Set.of()`，前端也必须
#     是 `orphan: []`——照着 Paimon 那样填上 `older-than-hours` / `dry-run`，症状是
#     第三张卡上出现两个「填了必然 400」的输入框（VACUUM 不读它们）；
#   · **与另两份都不重合**。Lance 的「目标大小」是行数不是字节（`target-rows-per-
#     fragment`），另两套里的 `target-file-size-mb` / `min-input-files` / `retain-*`
#     在 Lance 上都不存在。三份若能对上同一批键名，说明有人复制粘贴后没改。
lance_differences = compare_option_keys("Lance", lance_server_keys, lance_frontend_keys)
check(f"{len(lance_server_keys)} 项动作的 Lance 参数键与服务端 KNOWN_KEYS 逐字一致"
      "（orphan 是空集）",
      bool(lance_server_keys) and not lance_differences
      and lance_frontend_keys.get("orphan") == []
      and lance_frontend_keys != paimon_frontend_keys
      and lance_frontend_keys != iceberg_frontend_keys,
      "\n".join(lance_differences) if lance_differences
      else "Lance 的字段表要么 orphan 不为空集，要么与 Paimon / Iceberg 的完全相同——"
      "大概率是复制过来的，而 Lance 的键与另两套没有一处重合")

# ------------------------------------------------------------------ 12. 表格式

print("12. catalog 表格式（创建时区分 Paimon / Iceberg）")

# 这一组的理由：catalog 的表格式是**创建时选定、之后不可改**的一条属性，
# 它同时决定「客户端能用哪些端点」与「控制台能显示哪些页签」。前端如果在任何一处
# 自己猜（猜候选、猜默认值、猜哪些页面该收敛），错法都很安静：候选少一个 → 建不出
# Iceberg catalog；默认值猜错 → 表单里选 Paimon、建出来是 Iceberg；漏收敛一个页面 →
# 对着 Iceberg catalog 打 Paimon 路径，页面上是一串 404，看着像故障而不是「一期不支持」。
# 这四种都不会被编译、类型检查或单元测试拦住。
format_util = read(CATALOG_FORMAT_UTIL)
format_enum = read(CATALOG_FORMAT_ENUM)
detail_view = read(CATALOG_DETAIL_VIEW)
browse_view = read(BROWSE_VIEW)
table_view = read(TABLE_VIEW)

# --- 12.1 取值只有两个，且服务端是唯一权威 ---------------------------------
# 取枚举常量：`public enum CatalogFormat {` 之后到枚举段结束的 `;` 之前。
# 先去掉注释，否则枚举上的 Javadoc 里的全大写词会被当成取值。
enum_body = format_enum.split("public enum CatalogFormat {", 1)[-1].split(";", 1)[0]
enum_body = re.sub(r"/\*.*?\*/", "", enum_body, flags=re.S)
enum_body = re.sub(r"//[^\n]*", "", enum_body)
server_formats = sorted(re.findall(r"\b([A-Z][A-Z_]+)\b", enum_body))

fallback = re.search(r"CATALOG_FORMATS\s*=\s*\[([^\]]*)\]", format_util)
frontend_formats = sorted(re.findall(r"'([A-Z]+)'", fallback.group(1))) if fallback else []

check(f"前端兜底的取值与服务端 CatalogFormat 枚举逐字一致（{server_formats or '未解析出枚举'}）",
      bool(server_formats) and frontend_formats == server_formats,
      f"CatalogFormat.java={server_formats or '未解析出枚举常量'}，"
      f"catalogFormat.js={frontend_formats or '未找到 CATALOG_FORMATS'}")

# 下发的必须是枚举本身，而不是 meta 服务里另写的一份列表——另写一份就会漂移，
# 而漂移的表现是「界面上能选一个服务端不认的格式」，提交时才 400。
check("服务端 meta 下发的 catalogFormats 来自枚举本身",
      "names(CatalogFormat.values())" in meta_service,
      "ConsoleMetaService 的 enums() 需要传 names(CatalogFormat.values())，不能另写一份字面量列表")

check("服务端 meta 下发的 defaultCatalogFormat 也走同一个枚举",
      "CatalogFormat.of(properties.getDefaultCatalogFormat())" in meta_service,
      "默认值要过 CatalogFormat.of() 归一化，前端拿它预选时才不会与服务端的兜底方向不同")

# --- 12.2 新建表单：候选、默认值、提交体 -----------------------------------
# 「编辑不回传 catalogFormat」这一条原来靠 `updateCatalog(` 之后的 320 字符窗口判断，
# 弹窗改成页面后那段代码挪了位置、窗口里的内容也变了。改成**读 buildPayload() 的两个分支**：
# 服务端把格式当不可变列（改就 400），因此这件事的判据只能是「发给更新接口的那份报文里
# 有没有这个键」，而报文就是这一个函数造的。窗口法看的是「调用点附近像不像」，
# 分支法看的是「报文里到底有没有」——后者才是会真的 400 的那件事。
payload_start = catalog_form_view.find("function buildPayload(")
payload_body = (catalog_form_view[payload_start:].split("\n}\n", 1)[0]
                if payload_start >= 0 else "")
create_branch = re.search(r"return \{[^}]*name: form\.name\.trim\(\)[^}]*\}", payload_body, re.S)
edit_branch = re.search(r"return \{[^}]*currentEntityVersion[^}]*\}", payload_body, re.S)
create_wiring = {
    "候选来自 meta 的 enums.catalogFormats": "enums?.catalogFormats" in catalog_form_view,
    "默认值来自 meta 的 service.defaultCatalogFormat": "service?.defaultCatalogFormat" in catalog_form_view,
    # 绑定形式三种都算过：下拉（`v-model`）、选项卡片（点 `option.value`）、
    # 按钮组（直接迭代格式字符串，点 `option`）。效果图最新一版是按钮组，
    # 改样式时这条断言跟着换，而不是把按钮组改回下拉去迁就断言。
    "表单绑定 form.catalogFormat": 'v-model="form.catalogFormat"' in catalog_form_view
        or '@click="form.catalogFormat = option.value"' in catalog_form_view
        or '@click="form.catalogFormat = option"' in catalog_form_view,
    "创建分支的报文带 catalogFormat": bool(create_branch)
        and "catalogFormat: form.catalogFormat" in create_branch.group(0),
    "编辑分支的报文不带它（格式不可变）": bool(edit_branch)
        and "catalogFormat" not in edit_branch.group(0),
    "更新接口发的是同一份报文（buildPayload）":
        "managementApi.updateCatalog(catalogName, buildPayload())" in catalog_form_view,
}
check("新建表单从 meta 取候选与默认值、提交时带上 catalogFormat；编辑不回传它",
      all(create_wiring.values()),
      "\n".join(name for name, ok in create_wiring.items() if not ok))

# 选项下方**不再**补一行格式说明（`catalogFormatNote`）：三种格式各写一段，等于把
# 「Paimon 走 /v1/{prefix}/databases/**」这类协议细节搬到第 1 节，而同一件事在
# 「引擎接入配置」里已经按面写清了。页头那句「名称与表格式创建后不可更改……
# 它有三档」也一并删掉（v3 起是五档，那句话早就过期）。
# 但这两句删掉之后，**仍然准确的限制必须还有地方说**：Lance 缺库表浏览但文件列表
# 还在，因此它的 TipAlert 必须留着。Iceberg 那条「一期不提供表管理与数据浏览」已经
# 过时——表管理 / 数据浏览 / 存储优化均已落地，再提示等于让用户去用别的客户端。
# 这里反向钉住它不回来，否则哪天有人照着旧设计文档又加回去，校验不会再拦。
check("新建表单不渲染过期格式说明，也不再提示 Iceberg 限制；Lance TipAlert 保留",
      "catalogFormatNote(" not in catalog_form_view
      and ":subtitle=" not in catalog_form_view
      and "控制台一期不提供 Iceberg" not in catalog_form_view
      and "isLanceCatalog(form.catalogFormat)" in catalog_form_view,
      "CatalogFormView 不该再渲染 catalogFormatNote 或页头 subtitle；"
      "Iceberg 的过时限制提示不该回来；Lance 的 TipAlert 必须留着")

# 存储类型改成按钮组之后，两件事会**安静地**回退：
#  ① 界面显示裸枚举值（`S3` / `AZURE` / `FILE`）——不认识 ADLS 的人看不出那是 Azure，
#     `FILE` 也不像「本地文件」；
#  ② 「本部署未接入」的类型变得可点。这条判据原先由 `el-option` 的 `disabled` 承担，
#     Element Plus 替页面挡着；换成 `<span>` 之后没人替它挡了，必须自己写
#     （isUnsupported）。少写不会报错，只会让未接入的类型看起来可选，
#     直到提交时被服务端拒绝。
check("认证能力从后端取得，选择后只展示适用的签名来源",
      "consoleApi.storageCapabilities()" in catalog_form_view
      and ':capabilities="capabilities"' in catalog_form_view and 'selected?.credentialSources' in fields_vue,
      "认证方式须读取当前部署能力")

check("签名来源作为配置元数据提交，工作负载身份不提交长期密钥",
      "config.credentialSource = source.value" in fields_vue
      and "isRole.value && source.value === 'ACCESS_KEY'" in fields_vue
      and "STATIC_CREDENTIAL_KEYS.forEach((key) => delete config[key])" in fields_vue,
      "凭据不能跨身份来源继承")

check("存储类型用中文名显示，且「本部署未接入」的类型点不动",
      "storageTypeLabel(type)" in fields_vue
      and "isUnsupportedStorageType(type, props.supportedTypes)" in fields_vue,
      "StorageConfigFields 应用 utils/storageType.js 的 storageTypeLabel 显示、"
      "用 isUnsupportedStorageType 判定能否点（自绘按钮没有 el-option 的 disabled 兜底）")

# 页尾那张「将提交的报文」已经去掉（它常驻占一整块，而「我填的会被翻译成什么」
# 对着表单本身读更快）。**但它当初承担的那条约定不能跟着消失**：提交体只能由
# `buildPayload()` 造一份。去掉卡片之后这条反而更容易被破坏——页面不再显示报文，
# 谁也不会当场发现「另拼了一份」；等到发现时症状是「存进去的和点出来的不一样」。
check("表单页不再渲染报文卡片，提交体仍只有 buildPayload 一个来源",
      'title="将提交的报文"' not in catalog_form_view
      and "payloadText" not in catalog_form_view
      and catalog_form_view.count("function buildPayload(") == 1
      and "buildPayload().storageConfigInfo" in catalog_form_view,
      "CatalogFormView 已去掉报文卡片（payloadText 随之删除）；提交体仍只能由 "
      "buildPayload() 造，创建分支从它取 storageConfigInfo")

# --- 12.2.1 表单是独立页面，不是列表页里的弹窗 ----------------------------
# 拆成两页之后有两件事会**安静地**回退：
#  ① 弹窗被加回来——两套表单同时存在，字段一改就漂（改了一处，另一处照旧提交旧字段，
#     而后者的症状是「保存成功但那个值没变」）；
#  ② 路由顺序反了——`/catalogs/new` 排在 `/catalogs/:catalogName` 之后时，`new` 会先匹配上
#     「详情页」，于是「新建」打开的是一个叫 new 的 catalog 的详情（404）。vue-router 按声明
#     顺序匹配，菜单与按钮看起来都是对的，只有点下去才知道。
catalog_routes = read(ROUTER)
new_route = catalog_routes.find("path: '/catalogs/new'")
detail_route = catalog_routes.find("path: '/catalogs/:catalogName'")
check("新建 / 编辑是独立页面，且路由排在 /catalogs/:catalogName 之前",
      0 <= new_route < detail_route
      and "path: '/catalogs/:catalogName/edit'" in catalog_routes
      and "name: 'catalogCreate'" in catalog_routes
      and "name: 'catalogEdit'" in catalog_routes,
      "router/index.js 里 /catalogs/new 与 /catalogs/:catalogName/edit 必须排在 /catalogs/:catalogName 之前")

check("列表页不再自带表单（只跳转，不出现 el-dialog）",
      "name: 'catalogCreate'" in catalogs_view
      and "name: 'catalogEdit'" in catalogs_view
      and "<el-dialog" not in catalogs_view
      and "dialog.catalogFormat" not in catalogs_view,
      "CatalogsView 的新建 / 编辑应 router.push 到独立页；把弹窗加回来就会有两套表单")

# --- 12.3 列表：徽标 + 筛选 ------------------------------------------------
check("列表有格式徽标与格式筛选",
      "catalogFormatTagType(row)" in catalogs_view
      and "catalogFormatLabel(row)" in catalogs_view
      and "FORMAT_FILTERS" in catalogs_view
      and 'v-model="formatFilter"' in catalogs_view,
      "CatalogsView 的清单需要「表格式」列（徽标）与一个格式筛选器")

# 筛选下推到服务端之后，「同一个归属」变成两处各一次回落：徽标走 catalogFormatOf()
# （缺列按 Paimon），服务端 formatFiltered() 也必须按同一个方向回落。两边不一致时
# 的现象是「筛 Paimon 出来一行，徽标却写着 Iceberg」——或者更常见的：那一行根本不出现。
check("格式筛选与徽标走同一个归属（缺列按 Paimon 的回落两边一致）",
      "catalogFormatTagType(row)" in catalogs_view
      and "format: formatFilter.value" in catalogs_view
      and "formatFiltered" in read(os.path.join(SERVER_JAVA, "web/ManagementCatalogController.java")),
      "列表徽标用 catalogFormatOf、筛选参数随请求下推、服务端按同一回落过滤，三者缺一")

# --- 12.4 三个页面按格式伸缩 ----------------------------------------------
# 判据不是「模板里藏了内容」，而是**loader 里挡了请求**：只在模板上做 v-if
# 仍然会把注定被拒的请求发出去，页面上留下 404 日志，看起来像故障。
#
# 目录浏览这一条在 Iceberg 支持落地后变了形状：不再是「整页说明」，而是
# **换一个走 Iceberg 契约的组件**。判据因此要盯两件事——换页这一下真的在，
# 以及 Paimon 的那几个 loader 仍保留守卫（watch / 刷新会绕过模板直接调 load）。
page_wiring = {
    "表详情：loader 里挡掉 Paimon 表端点": "if (icebergCatalog.value)" in table_view,
    "表详情：模板给出说明而不是空页": "!icebergCatalog" in table_view,
    "目录浏览：Iceberg catalog 换成 Iceberg 协议面的浏览页":
        '<IcebergBrowseView v-if="icebergCatalog" />' in browse_view,
    "目录浏览：Paimon 的库列表 loader 在 Iceberg / Lance 下仍挡请求":
        "if (icebergCatalog.value || lanceCatalog.value) return []" in browse_view,
    "目录浏览：Paimon 的四个对象列表 loader 一并挡掉":
        "|| icebergCatalog.value || lanceCatalog.value) {" in browse_view,
    "catalog 详情：「配置」页签两种格式都在，table-default 编辑器对两者都开放":
        'name="config"' in detail_view and 'v-if="!isIceberg"' not in detail_view,
}
check("三个页面都按 catalog 格式伸缩（且在 loader 里挡请求，不只是藏界面）",
      all(page_wiring.values()),
      "\n".join(name for name, ok in page_wiring.items() if not ok))

# 换页这一下还有一个只有量出来才看得见的坑：两个子视图本身就是**整页**（自己渲染
# PageHeader 与 .pc-page），若把它们塞进 BrowseView 的 .pc-page 里，padding 会叠加两遍——
# 标题右移 26px、整页下移 24px，于是 Iceberg / Lance 看着比 Paimon 窄一圈。
# 两种写法在源码里都「像正常的样子」，所以钉结构：两个子视图必须在 v-else 的 .pc-page 之前。
browse_shell = '<div v-else class="pc-page pc-browse">'
check("目录浏览：Iceberg / Lance 子视图并到根层，不与 .pc-page 嵌套（padding 只生效一次）",
      0 <= browse_view.find('<IcebergBrowseView v-if="icebergCatalog" />') < browse_view.find(browse_shell)
      and 0 <= browse_view.find('<LanceBrowseView v-else-if="lanceCatalog" />') < browse_view.find(browse_shell)
      and '<div class="pc-page pc-browse">' not in browse_view,
      "BrowseView 应形如「两个子视图 → v-else 的 .pc-page」；任何一层都不能再套 .pc-page")

# --- 12.4.1 「配置」页签的内容（两种格式同一套） ----------------------------
# 这个页签曾经只在 Paimon 侧出现，后来改成「两边都有但内容不同」：Paimon 编辑
# `table-default.*`，Iceberg 只读展示 `/v1/config`。现在两边统一成同一套设计——
# 都能编辑 `table-default.*`（服务端在建表时合并，表级同名优先），Iceberg 再**另附**
# 一份只读的连接配置（defaults / overrides），因为那是连接参数，与表属性不是一回事。
check("两种格式的配置页都编辑 table-default.*（同一套设计）",
      "表默认参数（table-default.*）" in detail_view
      and "isIceberg ? 'Iceberg' : 'Paimon'" in detail_view,
      "配置页应在两种格式下给出同一个默认参数编辑器，标题按格式换名")

check("Iceberg catalog 的配置页另附 /v1/config 的 defaults 与 overrides（只读）",
      "客户端连接配置" in detail_view
      and "configDefaults" in detail_view
      and "configOverrides" in detail_view,
      "Iceberg 侧应保留 defaults / overrides 的只读展示：那是连接参数，不是表属性")

# 「其它属性」曾经在 Paimon 配置页重复列一遍（全量替换时要回填的那些键）：
# 概览页的「属性」与 JSON 块已经完整展示同一份数据，这一列既占地方又容易过期。
check("Paimon 配置页不再重复展示「其它属性」（概览页已有完整 properties）",
      "其它属性" not in detail_view and "otherProperties" not in detail_view,
      "其余属性请在概览页展示；配置页只留 table-default.* 的编辑")

# 深链接进来时 catalog 列表可能还没到，格式就无从判断——那时会默认走 Paimon 路径。
# 两页都要先等一次列表（`ensureCatalogs`），否则「直接打开链接」这条路径上是猜的。
check("两页都先确认格式再发请求（深链接进来时不猜）",
      "session.state.catalogsLoaded" in table_view
      and "session.state.catalogsLoaded" in browse_view,
      "TableView 与 BrowseView 都应在第一个请求之前确保 catalog 列表已加载")

# --- 12.5 能力清单以服务端下发的为准 --------------------------------------
# Iceberg 侧的 endpoints 是服务端**下发**给客户端的原文，客户端拿它做等值比较。
# 前端另抄一份会出现「界面显示的能力与实际生效的不一致」——而这一块的全部价值
# 就是排障时不用去读文档。因此详情页必须是「读回来再显示」。
check("catalog 详情页的能力清单读服务端的 /v1/config，而不是前端抄一份",
      "catalogApi.config(catalogName.value)" in detail_view
      and "endpoints" in detail_view
      and "GET /v1/{prefix}/namespaces" not in detail_view,
      "CatalogDetailView 应读 catalogApi.config() 的 endpoints；端点的字面量清单不能写在前端")

check("详情页给出客户端基址与「创建后不可更改」这两条可核对的说明",
      "clientBase" in detail_view and "创建后不可更改" in detail_view,
      "CatalogDetailView 的概览应显示表格式（含不可变说明）与 /v1/{prefix} 基址")

# --- 12.6 「不声明支持」的条数与唯一的来源对齐 ------------------------------
# 这一栏只能写在前端：服务端不会下发「我不支持什么」，没有就是没有。
# 于是界面上那个数字成了唯一会随实现漂移的地方——每多实现一个端点，它就该少一条。
# 因此把它与 `verify-iceberg-endpoints.py` 里那份**字面量**清单的条数比一遍：
# 那份清单本身已经被「规格 − 声明」双向校验过（见该脚本）。
not_declared_total = re.search(r"NOT_DECLARED_TOTAL\s*=\s*(\d+)", detail_view)
iceberg_script = read(os.path.join(ROOT, "scripts/verify-iceberg-endpoints.py"))
not_implemented_block = iceberg_script.split("NOT_IMPLEMENTED = [", 1)[-1].split("]", 1)[0]
not_implemented = re.findall(r'"([A-Z]+ /v1[^"]+)"', not_implemented_block)
check("详情页「不声明支持」的条数与 verify-iceberg-endpoints.py 的 NOT_IMPLEMENTED 一致"
      f"（{len(not_implemented)} 条）",
      not_declared_total is not None and int(not_declared_total.group(1)) == len(not_implemented),
      f"CatalogDetailView 写的是 {not_declared_total.group(1) if not_declared_total else '未找到 NOT_DECLARED_TOTAL'}，"
      f"verify-iceberg-endpoints.py 登记了 {len(not_implemented)} 条")

# --- 12.6.1 Lance：台账数字要对得上，且不许发 /v1/config --------------------
# Lance 这一面与前两面的三处不同都落在这一页上，三处错了都不报错：
#  · 它**没有** `/v1/config`（规范里就没这一步），发了只会拿到 404，而 404 会以
#    「读不到（…）」出现在概览上——看起来像服务端坏了；
#  · 基址不是 `/v1/{prefix}`，写错了人拿它去连会 404，而页面上看不出哪儿不对；
#  · 「能力清单」对它是**我们实现了多少**（服务端不下发任何清单），那三个数字
#    （端点 / operation / 恒 406）只能与 `verify-lance-endpoints.py` 的台账对账——
#    这一页是唯一把它们摆在人眼前的地方，漂了不会报错，只会让人对着过期的数字排障。
lance_script = read(os.path.join(ROOT, "scripts/verify-lance-endpoints.py"))
lance_browse_view = read(LANCE_BROWSE_VIEW)
lance_api = read(LANCE_API)
# 注意：路径里本身就带 `}`（`{id}`），因此只能按「行首的 `}`」切，不能按字符切
implemented_block = lance_script.split("IMPLEMENTED = {", 1)[1].split("\n}", 1)[0]
implemented_endpoints = len(re.findall(r'"(?:GET|POST|PUT|DELETE) /v1', implemented_block))
extra_block = lance_script.split("EXTRA_ENDPOINTS = {", 1)[1].split("\n}", 1)[0]
extra_endpoints = len(re.findall(r'"(?:GET|POST|PUT|DELETE) /v1[^"]+"\s*:', extra_block))
not_implemented_operations = re.search(
    r"NOT_IMPLEMENTED_OPERATIONS = (\d+)", lance_script).group(1)

lance_wiring = {
    "详情页有 Lance 分支（isLance）": "const isLance = computed(" in detail_view,
    "基址换成 /lance/v1/namespace": "'/lance/v1/namespace'" in detail_view,
    "Lance 下不发 /v1/config（守卫在 loader 里）": "if (isLance.value) return null" in detail_view,
    "Lance 下藏掉「存储」页签": 'v-if="!isLance" name="storage"' in detail_view,
    "Lance 下藏掉「配置」页签": 'v-if="!isLance" name="config"' in detail_view,
    "目录浏览：Lance 换成独立组件（不是 Paimon 的列表）": '<LanceBrowseView v-else-if="lanceCatalog" />' in browse_view,
    "目录浏览：Lance 组件用到的端点都在端点表里（列举 / 列表 / 描述 / 建命名空间 / 版本 / 标签）": all(
        name in lance_api
        for name in ('lanceListNamespaces', 'lanceListTables', 'lanceDescribeTable',
                     'lanceCreateNamespace'))
        and 'lanceApi.' in lance_browse_view,
    # 写动作**只有建命名空间**一处：表侧的 declare / register / deregister / rename / drop
    # 一条都不给（没有建表的写入路径）。因此这里同时钉两件事——有 notifySuccess（建完要回话），
    # 以及没有 confirmDanger（那是删除类动作的确认框，页面上不该出现）。
    "目录浏览：Lance 的写动作只有建命名空间（有 notifySuccess、没有 confirmDanger）":
        'notifySuccess' in lance_browse_view and 'confirmDanger' not in lance_browse_view,
    "目录浏览：describe 带 check_declared（否则「有没有数据集」恒为未探测）":
        'check_declared: true' in lance_api,
    "新建表单给出 Lance 的提示（与 Iceberg 那条分开）": "isLanceCatalog(form.catalogFormat)" in catalog_form_view,
    "表详情：lance-table 藏掉「数据策略」": 'v-if="!isLanceTable" label="数据策略"' in table_view,
}
check("Lance catalog 的三个页面都按格式收敛（基址、发现请求、两个页签、浏览入口）",
      all(lance_wiring.values()),
      "\n".join(name for name, ok in lance_wiring.items() if not ok))

# 端点表是「页面能做什么」的上界：写端点一个没登记，页面上出现写按钮也发不出请求。
# 反过来，有人日后把 declare 加进 endpoints.js 并接上按钮，这一条会先响。
# 允许的写端点**只有 CreateNamespace**——命名空间是纯元数据登记，服务端真的实现了；
# 表侧的 declare / register / deregister / rename / drop 都不该出现（没有建表路径）。
lance_write_endpoints = re.findall(
    r"lance(?:Declare|Register|Deregister|Rename|Create|Drop)\w*:", endpoints_source)
check("端点表里 Lance 的写端点只有 create（建命名空间），表侧一个都没有",
      lance_write_endpoints == ["lanceCreateNamespace:"],
      "、".join(lance_write_endpoints) or "一条写端点都没有")

# 名称白名单必须与 id 段白名单同一个集合，且**不含 `$`**：`$` 是 id 的分隔符，
# 放进名字等于在名字里开了一层，客户端拿到的 id 与用户填的名字不是一回事。
# 松了（放过 `$` 或中文）的表现是提交时才吃 400；紧了（挡掉 `.`）会拒绝服务端本来接受的
# 名字（`v1.2`）——两者都不会在编译或类型检查时报错。
check("建命名空间的名字校验与服务端 id 段白名单一致，且挡住 $",
      "export const LANCE_NAME_PATTERN = /^[A-Za-z0-9_.-]+$/" in lance_api
      and "LANCE_NAME_PATTERN.test(name)" in lance_browse_view,
      "api/lance.js 里应有不含 $ 的 LANCE_NAME_PATTERN，LanceBrowseView 提交前用它校验")

# --- 12.6.2 Lance 表详情页 --------------------------------------------------
# 这一页是三个详情页里唯一「按 id 拼接串取数」的那个，因此最容易漂的不是某个字段，
# 而是**同一串 id 被三处各自拼**。四件事错了都不报错：
#  · 路由名对不上 → 浏览页点表名静默不动（router.push 到不存在的 name 只打一条 warning）；
#  · id 各自拼 → 命名空间那一段用了叶子名还是整串，只有请求发出去才知道，而 404 会被
#    渲染成「这张表不存在」，表明明在列表里；
#  · 存储优化面板不传 format → 面板按 Paimon 的键名渲染，Lance 表上每一项都点不动；
#  · 原生 Lance 的策略列依赖详细 manifest，数据预览须按名称解析受权表 ID。
LANCE_TABLE_VIEW = os.path.join(CONSOLE_DIR, "src/views/LanceTableView.vue")
ROUTER_SOURCE = read(os.path.join(CONSOLE_DIR, "src/router/index.js"))
lance_table_view = read(LANCE_TABLE_VIEW)
lance_table_wiring = {
    "浏览页跳的是它，且路由里真有这个名字（路由名写错只会静默不动）":
        "name: 'lanceTable'" in ROUTER_SOURCE and "name: 'lanceTable'" in lance_browse_view,
    "整串 id 只拼一处（lanceId(prefix, namespace, 表名)，别处一律读 fullId）":
        re.search(r"lanceId\(prefix\.value, namespace\.value, table", lance_table_view) is not None
        and lance_table_view.count("lanceId(") == 1,
    "存储优化面板显式传 format=\"LANCE\"（缺省会落回 Paimon 的键名）":
        'format="LANCE"' in lance_table_view,
    "Lance 按表 ID 预览，策略编辑使用 manifest 的顶层字段":
        'label="数据预览"' in lance_table_view
        and 'previewApi.lookupTable(prefix.value, namespace.value, table.value)' in lance_table_view
        and '<TablePreviewPanel' in lance_table_view and ':table-id="preview.id"' in lance_table_view
        and 'label="数据策略"' in lance_table_view
        and '<TablePolicyPanel' in lance_table_view and 'schema?.fields' in lance_table_view
        and ':columns="governanceColumns"' in lance_table_view,
}
check("Lance 表详情页自成一个页面（路由 / id 拼接 / 优化面板格式 / 预览与策略）",
      all(lance_table_wiring.values()),
      "\n".join(name for name, ok in lance_table_wiring.items() if not ok))

endpoints_front = re.search(r"const LANCE_ENDPOINTS = (\d+)", detail_view)
operations_front = re.search(r"const LANCE_OPERATIONS = (\d+)", detail_view)
pending_front = re.search(r"const LANCE_NOT_IMPLEMENTED = (\d+)", detail_view)
groups_block = detail_view.split("const LANCE_GROUPS = [", 1)[-1].split("]", 1)[0]
group_counts = [int(n) for n in re.findall(r"（(\d+)）", groups_block)]

ledger_wiring = {
    f"端点条数（前端 {endpoints_front.group(1) if endpoints_front else '?'} / 台账 {implemented_endpoints}）":
        endpoints_front is not None and int(endpoints_front.group(1)) == implemented_endpoints,
    f"operation 条数（前端 {operations_front.group(1) if operations_front else '?'} / 台账 "
    f"{implemented_endpoints - extra_endpoints}）":
        operations_front is not None
        and int(operations_front.group(1)) == implemented_endpoints - extra_endpoints,
    f"恒 406 的条数（前端 {pending_front.group(1) if pending_front else '?'} / 台账 "
    f"{not_implemented_operations}）":
        pending_front is not None and int(pending_front.group(1)) == int(not_implemented_operations),
    f"分组条数之和 == 端点数（{group_counts} → {sum(group_counts)}）":
        bool(group_counts) and sum(group_counts) == implemented_endpoints,
}
check("详情页的 Lance 台账与 verify-lance-endpoints.py 一致（端点 / operation / 恒 406 / 分组和）",
      all(ledger_wiring.values()),
      "\n".join(name for name, ok in ledger_wiring.items() if not ok))

# --- 12.7 权限页：候选来源按格式分派 --------------------------------------
# 「权限管理」页的中间那一层在两种格式里名字与来源都不同：Paimon 是扁平库名
# （`databases/**`），Iceberg 是多级 namespace（`namespaces/**`，且端点只回直接子级，
# 要按层递归）。选错来源的表现是**空下拉**或一串 404——而授权本身照旧提交得进去
# （服务端不校验库名是否存在），于是落库的是一条永远匹配不上的权限。
# 这类错编译、类型检查都不会报：`catalogApi.listDatabases` 与 `icebergApi.listNamespaces`
# 在类型上都是「返回一个列表」。
permission_view = read(PERMISSIONS_VIEW)
candidates_source = read(os.path.join(CONSOLE_DIR, "src/api/resourceCandidates.js"))
permission_wiring = {
    "三种格式共用候选查询并支持列选择":
        all(token in permission_view for token in ("databaseNames(", "tableNames(", "columnFields(", "columnNames:"))
        and all(token in candidates_source for token in ("collectLancePages(", "lanceApi.listNamespaces(", "lanceApi.listTables(", "lanceApi.describeTable(")),
    "格式判断走统一的归属函数":
        "isIcebergCatalog(session.catalogByName(catalogName.value))" in permission_view,
    "Iceberg：namespace 候选按层递归取（listAllNamespaces）":
        "listAllNamespaces(" in candidates_source,
    "Iceberg：表 / 视图候选走 icebergApi，并按 identifiers 取":
        "icebergApi.listTables(" in candidates_source
        and "icebergApi.listViews(" in permission_view
        and "identifiers" in permission_view,
    "Paimon：仍走 databases 与 tables / views":
        "catalogApi.listDatabases(" in candidates_source,
    "文案随格式切换（Namespace / Database）":
        "'Namespace'" in permission_view and "scopeTerm" in permission_view,
    "先确认格式再取候选（深链接进来时不猜）":
        "ensureCatalogs" in permission_view,
}
check("权限页按 catalog 格式取候选（Iceberg 走 namespaces/**，Paimon 走 databases/**）",
      all(permission_wiring.values()),
      "\n".join(name for name, ok in permission_wiring.items() if not ok))

# ------------------------------------------------------------------ 13. Iceberg 目录浏览

print()
print("13. Iceberg 目录浏览（namespace / table / view 走 Iceberg 契约）")

# 起因：控制台原先对 Iceberg catalog 是「整页说明、不发请求」。现在这一页真的
# 能读了，于是多出一类新的静默错误——**用 Paimon 的形状去读 Iceberg**：
#
#   · 路径对上但参数名错（`maxResults` 而不是 `pageSize`）→ 服务端不报错，
#     只是按默认页大小回一页，列表看起来「就是只有 50 条」；
#   · namespace 段用点号拼 → 层级名含点时被切错，也是不报错；
#   · 表列表想显示 location / 时间 → 只能逐表 load，N 次请求换一屏数据，
#     而 `identifiers` 里本来就没有这些字段。
#
# 这一组只钉「契约形状」，不钉像素。
iceberg_api = read(os.path.join(CONSOLE_DIR, "src/api/iceberg.js"))
iceberg_browse = read(os.path.join(CONSOLE_DIR, "src/views/IcebergBrowseView.vue"))

# 第 1 组比的是「并集」，一条 Iceberg 端点若碰巧与 Paimon 同路径也可能过关
# （rename 就是同路径的那一条）。这里只取 iceberg* 端点，逐条对 Iceberg 规格。
iceberg_entry = re.compile(
    r"^\s*(iceberg\w+):\s*\{\s*method:\s*'([A-Z]+)',\s*path:\s*'([^']+)'\s*\},?\s*$", re.M)
iceberg_endpoints = {m.group(1): (m.group(2), m.group(3)) for m in iceberg_entry.finditer(endpoints_source)}
iceberg_spec_routes = {
    (method.upper(), path)
    for path, operations in iceberg_paths.items()
    for method in operations
}
not_in_iceberg_spec = sorted(
    name for name, route in iceberg_endpoints.items() if route not in iceberg_spec_routes)

check(f"endpoints.js 里 {len(iceberg_endpoints)} 条 iceberg* 端点都能在 Iceberg 规格中找到",
      iceberg_endpoints and not not_in_iceberg_spec,
      "\n".join(f"{name} → {iceberg_endpoints[name][0]} {iceberg_endpoints[name][1]}"
                for name in not_in_iceberg_spec))

check("Iceberg 浏览页只调 icebergApi（不混用 Paimon 的 catalogApi）",
      "icebergApi" in iceberg_browse and "catalogApi" not in iceberg_browse,
      "IcebergBrowseView 里出现了 catalogApi 的引用，两套契约会串")

# 一条断言钉住「路径分隔符」：0x1F 是服务端的存储口径，点号只是显示口径。
check("namespace 路径段用 0x1F 拼，不是点号",
      "NAMESPACE_SEPARATOR = '\\u001F'" in iceberg_api
      and "join(NAMESPACE_SEPARATOR)" in iceberg_api
      and "namespaceLabel" in iceberg_api,
      "api/iceberg.js 应导出 NAMESPACE_SEPARATOR（\\u001F）与 namespacePath/namespaceLabel 两个方向的转换")

# 分页参数名是这一组最容易错、又最不会报错的一条。
# 判据看的是**查询键**（`maxResults:`），不是这个词出现过没有：注释里提一句
# 「Paimon 面叫 maxResults」是在解释差异，那正是该留下的东西。
check("列表请求用 Iceberg 的 pageSize（不是 Paimon 的 maxResults）",
      "pageSize" in iceberg_api and "maxResults:" not in iceberg_api
      and "next-page-token" in iceberg_api,
      "api/iceberg.js 里出现了 maxResults 这个查询键，那是 Paimon 面的参数名")

# 表列表只拿得到 identifiers：控制台不能假装列表里有 location / 时间。
# loadTable 属于表详情页（IcebergTableView），浏览页里出现它就是又在逐表拼列。
iceberg_table_view = read(os.path.join(CONSOLE_DIR, "src/views/IcebergTableView.vue"))
check("表、视图、函数列表都按 identifiers 取，逐表 load 只发生在表详情页",
      "payload?.identifiers" in iceberg_browse
      and all(f"icebergApi.list{name}(" in iceberg_browse
              for name in ("Tables", "Views", "Functions"))
      and "icebergApi.loadTable" not in iceberg_browse
      and "icebergApi.loadTable" in iceberg_table_view,
      "三个列表都应以 identifiers 为字段；loadTable 应只在 IcebergTableView 里按需调用")

# 建表报文是 Iceberg 形状：schema-id / required / source-id / field-id。
# 这四项任何一项写成 Paimon 的样子，服务端会用 SchemaParser 报一句难懂的错。
check("Iceberg 建表体是 Iceberg 形状（schema-id / required / partition-spec / source-id）",
      all(token in iceberg_browse for token in ("'schema-id'", "required:", "'partition-spec'", "'source-id'", "'field-id'")),
      "IcebergBrowseView 的建表表单应拼出 Iceberg 的 schema 与 partition-spec，而不是 Paimon 的 fields/partitionKeys")

check("Iceberg 浏览页不出现 Paimon 的路径与参数（/databases）",
      "/databases" not in iceberg_browse and "/databases" not in iceberg_api,
      "Iceberg 侧的路径是 /namespaces/**")

# 删命名空间的入口已按需求移除（2026-10-20）：Iceberg 的 drop namespace 不是级联
# 删除（非空回 409），误触成本高；管理动作收敛到「新建命名空间」。API 层的
# dropNamespace 保留——服务端端点还在，API 层照旧镜像它。
check("Iceberg 浏览页不再提供删除命名空间的入口",
      "删除命名空间" not in iceberg_browse and "confirmDropNamespace" not in iceberg_browse,
      "按钮已按需求移除，别把它加回来；确要恢复时先改这条断言与文档")

# 两个浏览页共用一套骨架样式：搬回某个组件的 scoped 里，另一页会塌。
index_css = read(os.path.join(CONSOLE_DIR, "src/styles/index.css"))
check("左列表 + 右面板的骨架样式在全局，两个浏览页共用一份",
      ".pc-browse-body" in index_css and ".pc-db-item" in index_css
      and ".pc-browse-body" not in read(BROWSE_VIEW).split("<style")[1],
      "styles/index.css 应有 .pc-browse-body；BrowseView 的 scoped 里不该再有一份")

# --- 13.2 Iceberg 表详情页 ---------------------------------------------------
# 起因：表详情从「整页说明、不发请求」升级为真实可读的独立页（IcebergTableView）。
# 它与 Paimon 版 TableView 平行，最容易犯的错还是「用 Paimon 的形状去读 Iceberg」，
# 外加两条它特有的：
#
#   · 文件列表去调 Paimon 的 tableId 端点 —— LoadTableResult 里没有内部 id，
#     那个端点也只认 Paimon 表元数据的 path，正确做法是 catalog 级端点
#     （根 = warehouse）+ metadata.location 减去 warehouse 前缀；
#   · 存储优化页签自己调优化端点、或忘了传 format —— 面板按 format 取参数集
#     （Iceberg 的 retain-last vs Paimon 的 retain-min），漏传的表现是表单显示
#     Paimon 的参数、保存时 400，而不是编译错误。
router_source = read(ROUTER)

check("Iceberg 表详情页有独立路由（icebergTable），与 Paimon 版平行",
      "'icebergTable'" in router_source and "IcebergTableView" in router_source,
      "router/index.js 应声明 /iceberg-tables/... 路由并指向 IcebergTableView")

check("Iceberg 表详情页只调 icebergApi（不混用 Paimon 的 catalogApi）",
      "icebergApi" in iceberg_table_view and "catalogApi" not in iceberg_table_view,
      "IcebergTableView 里出现了 catalogApi 的引用，两套契约会串")

check("Iceberg 表详情页不出现 Paimon 的路径（/databases）",
      "/databases" not in iceberg_table_view,
      "Iceberg 侧的路径是 /namespaces/**")

check("表详情的文件列表走 catalog 级文件端点（根 = warehouse），不用 Paimon 的 tableId 端点",
      "listCatalogFiles" in iceberg_table_view and "listTableFiles" not in iceberg_table_view,
      "LoadTableResult 里没有内部 id；文件浏览应由 metadata.location 减去 warehouse 前缀后调 listCatalogFiles")

check("快照读 metadata.snapshots，并处理 current-snapshot-id=-1 的无快照哨兵",
      "'current-snapshot-id'" in iceberg_table_view and "> 0" in iceberg_table_view
      and "无快照" in iceberg_table_view,
      "建表后还没提交时 current-snapshot-id 是 -1，照原样显示会让人去找编号 -1 的快照")

check("存储优化页签挂的是共用面板，并显式传入 ICEBERG（取 Iceberg 那套参数集）",
      "TableOptimizationPanel" in iceberg_table_view
      and 'format="ICEBERG"' in iceberg_table_view
      # 面板按 props 自己拼请求，页签不该自己再调一次策略/执行端点——那会变成
      # 两份「什么时候加载、加载哪个」的逻辑，且第二份迟早漏掉 format
      and "tableOptimizationPolicy" not in iceberg_table_view
      and "runTableOptimization" not in iceberg_table_view,
      "Iceberg 表详情的「存储优化」应复用 TableOptimizationPanel 并传 format=\"ICEBERG\"；"
      "参数键与执行语句由 format 分派，页签自己调端点会绕过这条分派")

check("建表表单的 format-version 提供 1 / 2 / 3 三个选项",
      all(f'value="{version}"' in iceberg_browse for version in ("1", "2", "3")),
      "iceberg-core 1.11 支持 v3（实测 properties['format-version']='3' 落出 format-version: 3），"
      "表单只给 1 / 2 是过时的")

# ------------------------------------------------------------------ 14. 存储字段分层

print()
print("14. 存储字段分层（基本 / 高级两张表，折叠不改提交内容）")

# 起因：S3 有 12 个字段，其中 10 个是「绝大多数人不用填」的（跨账户角色、STS、KMS）。
# 把它们收进「存储高级参数」折叠区，看起来只是模板上的事，实际有两个静默风险：
#
#   ① 拆表时漏掉一个字段 —— 不报错，只是那个字段从此保存不进去。用户会以为
#      「服务端不认 roleArn 了」而去查 IAM，而真实原因是在前端被丢了。
#   ② 顺手让折叠状态参与提交 —— 展开看一眼再收起来，报文里就多了几个 false。
#      这种差异只有 diff 报文才看得见，所以这里把「build() 不读折叠状态」变成断言。
#
# 判据尽量对着**服务端 record**，而不是在前端再抄一份字段名单：
# 抄了就会漂移，而漂移的表现是「两边都错得一致」，校验静默通过。
field_source = read(STORAGE_CONFIG_FIELDS)


def vue_string_list(const_name):
    """取 `const NAME = ['a', 'b']` 这类字面量的字符串项。"""
    found = re.search(rf"{const_name} = \[([^\]]*)\]", field_source)
    return re.findall(r"'([^']+)'", found.group(1)) if found else []


def vue_field_table(const_name):
    """取「存储类型 -> 字段 key 列表」的表。

    不引入 JS 解析器：这两张表是纯字面量、形状固定（`TYPE: [ { key: 'x' }, ... ]`），
    正则足够；万一它被改成别的形状（例如按类型拼装），这里会解析成空表，
    校验随即失败——那正是该人工看一遍的时候。
    """
    block = re.search(rf"const {const_name} = \{{(.*?)\n\}}\n", field_source, re.S)
    if not block:
        return None
    table = {}
    for entry in re.finditer(r"\n  (\w+): \[(.*?)\]", block.group(1), re.S):
        table[entry.group(1)] = re.findall(r"key: '([^']+)'", entry.group(2))
    return table


basic_table = vue_field_table("BASIC_FIELDS")
advanced_table = vue_field_table("ADVANCED_FIELDS")

# 共有字段与静态凭据不走这两张表（它们由模板单独渲染、由 build() 单独处理），
# 因此比对时要从服务端 record 里减掉——这两个名单同样从前端读，不另抄。
shared_keys = set(vue_string_list("COMMON_KEYS"))
credential_keys = set(vue_string_list("STATIC_CREDENTIAL_KEYS"))

# 表单**故意不渲染**、由 `build()` 主动删掉的字段（不是漏了）：`storageName` 指向的
# 「具名存储」配置组已随 v3 删除，字段只剩 DTO 上的标签含义，留输入框会让人以为
# 「填了它就能不填密钥」。写成一个显式名单而不是塞进 COMMON_KEYS——后者表示
# 「由模板单独渲染」，混进来会让下一个人以为表单里真有个输入框。
DROPPED_KEYS = {"storageName"}


def dto_form_fields(wire):
    """服务端 record 里「该由这两张表渲染」的字段；找不到对应 record 时返回 None。"""
    shape = shapes.get(by_type.get(wire, ""))
    if shape is None:
        return None
    return set(parameter_names(shape[0])) - shared_keys - credential_keys - DROPPED_KEYS


# --- 13.1 拆分不丢字段、也不多出服务端没有的字段 -----------------------------
union_issues = []
for wire in sorted(set(basic_table or {}) | set(advanced_table or {})):
    expected = dto_form_fields(wire)
    if expected is None:
        union_issues.append(f"{wire}: StorageDtos.java 里找不到对应的 record")
        continue
    actual = (set((basic_table or {}).get(wire, []))
              | set((advanced_table or {}).get(wire, [])))
    if actual != expected:
        union_issues.append(
            f"{wire}: 少了 {sorted(expected - actual) or '无'}，"
            f"多了 {sorted(actual - expected) or '无'}")

check("两张字段表合并后覆盖服务端 record 的全部专属字段（不丢、不多）",
      basic_table is not None and advanced_table is not None and not union_issues,
      "\n".join(union_issues) or "未解析出 BASIC_FIELDS / ADVANCED_FIELDS")

# --- 13.2 两张表之间不重叠 ---------------------------------------------------
# 重叠的表现是同一个键渲染两次：两个控件的 v-model 指向同一处，
# 改一个另一个跟着变，看起来像「输入框卡住了」。
overlaps = []
for wire in (basic_table or {}):
    both = set(basic_table.get(wire, [])) & set((advanced_table or {}).get(wire, []))
    if both:
        overlaps.append(f"{wire}: {sorted(both)}")

check("同一类型下基本表与高级表不重叠（重叠会让同一个键渲染两次）",
      basic_table is not None and advanced_table is not None and not overlaps,
      "\n".join(overlaps) or "未解析出 BASIC_FIELDS / ADVANCED_FIELDS")

# --- 13.3 build() 不读折叠状态 -----------------------------------------------
# 这是本组最该存在的一条：折叠是纯视觉改动，最常见的事故是顺手在提交逻辑里
# 也加一层「收起就不提交」。一旦加了，表现是**静默改坏配置**而不是报错。
# 同时要求它仍读合并后的 `fields.value`——若改成硬编码列表，13.1 也就形同虚设了。
build_match = re.search(r"function build\(\) \{(.*?)\n\}", field_source, re.S)
build_body = build_match.group(1) if build_match else ""
leaked = [token for token in ("advancedOpen", "advancedFields", "filledAdvanced")
          if token in build_body]
if not build_body:
    build_detail = "未找到 build() 函数体（改名了？本组的所有判据都依赖它）"
elif leaked:
    build_detail = (f"build() 里出现 {leaked}：折叠状态不得参与提交内容，"
                    "否则「展开看一眼再收起」会改变报文")
elif "fields.value" not in build_body:
    build_detail = "build() 不再读合并后的 fields.value，可能改成了硬编码字段列表"
else:
    build_detail = ""

check("build() 不读取折叠状态、仍读合并后的字段视图",
      bool(build_body) and not leaked and "fields.value" in build_body,
      build_detail)

# --- 13.4 FILE 没有高级字段、折叠区按「有没有」决定是否出现 -------------------
# 判据写成 advancedFields.length 而不是「类型 === 'S3'」：后者在服务端给
# 某个类型加字段时会静默漏掉，而那正是最不容易被发现的一类遗漏。
check("FILE 没有高级字段（折叠区整块不出现）",
      advanced_table is not None and advanced_table.get("FILE") == [],
      f"ADVANCED_FIELDS.FILE = {advanced_table.get('FILE') if advanced_table else '未解析'}")

check("折叠区按「当前类型有没有高级字段」出现，而不是硬编码成某个类型",
      'v-if="advancedFields.length"' in field_source,
      '模板里应写 v-if="advancedFields.length"')

# --- 13.5 默认收起，且收起态说得出「可以不管它」 ------------------------------
# 「默认收起」是需求本身；而「全部留空即用服务端默认值」这句话是折叠能被信任的
# 前提——没有它，用户会以为收起区里有必填项而被迫展开，折叠就白做了。
check("折叠区默认收起（初始值 false，不由是否有值反推）",
      bool(re.search(r"advancedOpen = ref\(false\)", field_source)),
      "StorageConfigFields 里应写 advancedOpen = ref(false)")

check("收起态给出计数徽标与「可以不管它」的说明",
      "advancedBadge" in field_source and "全部留空即用服务端默认值" in field_source,
      "折叠头需要 计数（advancedBadge）+ 一句「全部留空即用服务端默认值」")

# ------------------------------------------------------------------ 15. 事件页契约

print()
print("15. 事件页（远程分页 + 清单覆盖服务端枚举）")

# 起因：事件页从「游标增量」改成「远程分页」之后，最容易退化的两件事是
# 「页码没下推」（每次翻页都回同一批，界面表现为点了下一页内容没变）和
# 「类型筛选回到本地」（本地只筛得到当页，筛出空页并不等于窗口里没有）。
# 事件类型清单与目标类型显示名同样对着**服务端枚举/常量**比对：前端另抄一份
# 名单，服务端加类型时的表现是新事件显示成 wire 原文——静默，且只有真发生
# 那种事件才看得见。

events_view = read(os.path.join(CONSOLE_DIR, "src/views/EventsView.vue"))
event_type_source = read(os.path.join(CORE_JAVA, "event/CatalogEventType.java"))
event_category_source = read(os.path.join(CORE_JAVA, "event/CatalogEventCategory.java"))
catalog_event_source = read(os.path.join(CORE_JAVA, "event/CatalogEvent.java"))

check("endpoints.js 登记了 listEvents 且路径与端点一致",
      endpoints.get("listEvents") == ("GET", "/api/console/v1/events"),
      f"实际是 {endpoints.get('listEvents')}")

check("EventsView 走远程分页（页码下推、total 取自响应）",
      "listEvents" in events_view and "useRemotePaging" in events_view
      and "payload.page?.total" in events_view,
      "增量游标只能往前看；页码模式才能往回翻历史，总数也才有出处")

check("事件类型筛选也下推服务端（换类型回到第一页重取）",
      "type: filter.type" in events_view and "reload()" in events_view,
      "类型只在前端筛时只筛得到当页；筛出空页会被读成「窗口里没有这种事件」")

# 枚举里的 wire 值写在构造参数第二位上：`X(CatalogEventCategory.TABLE, "table.created")`，
# 个别常量换行书写，所以匹配要允许空白跨越换行
wire_types = re.findall(r'CatalogEventCategory\.[A-Z_]+,\s*"([a-z._]+)"', event_type_source)
check("事件类型清单覆盖 CatalogEventType 的全部 wire 值",
      bool(wire_types) and all(wire in events_view for wire in wire_types),
      "前端 TYPES 少了服务端新增的类型时，那种事件会显示成 wire 原文")

# 类别是监听器订阅的粒度，也是事件页的筛选项：前端少一个类别 = 那个筛选项永远筛不出东西
categories = re.findall(r"^ {4}([A-Z][A-Z_]{2,})\s*,?\s*$", event_category_source, re.M)
check("事件类别清单覆盖 CatalogEventCategory 的全部取值",
      bool(categories) and all(f"'{category}'" in events_view for category in categories),
      "前端 CATEGORIES 少了服务端新增的类别时，该类事件只能靠类型筛")

check("类别筛选走服务端参数（category 随页码一起发出）",
      "category: filter.category" in events_view,
      "类别是服务端过滤条件；只在前端筛会让「换类别」仍沿用旧游标的整页数据")

check("目标类型显示名覆盖 CatalogEvent 的全部 TARGET_* 常量",
      all(f"'{value}'" in events_view
          for value in re.findall(r'TARGET_\w+ = "(\w+)"', catalog_event_source)),
      "前端 TARGET_LABELS 漏了常量时，那一类目标会显示成原文")

check("事件页有独立路由（/events，进侧边菜单）",
      "'/events'" in router_source and "EventsView" in router_source,
      "router/index.js 应声明 /events 路由并指向 EventsView")

# ------------------------------------------------------------------ 16. 提示图标

print()
print("16. 提示图标（鼠标移上去就显示，不延迟、不用点）")

# 问号图标是 14px 的小东西，用户能给它的注意力就是「移过去扫一眼」。
# 两个坑都真实发生过：
#   1. `show-after=100` 的延迟——快速划过时什么都没出现，观感就是「移到图标上没反应」；
#   2. 图标本身只有 14px，鼠标偏一两像素就落在容器上，而点击时整块区域都算命中，
#      于是表现成「移上去没动静、点一下才弹」。
# 前者在模板里断言（trigger 显式 hover + show-after 为 0），后者在样式里断言
# （图标带 padding，把可悬停范围撑到 20px）。
tip_note_source = read(os.path.join(CONSOLE_DIR, "src/components/TipNote.vue"))
field_label_source = read(os.path.join(CONSOLE_DIR, "src/components/FieldLabel.vue"))
console_styles = read(os.path.join(CONSOLE_DIR, "src/styles/index.css"))

hover_broken = [
    name for name, source in (("TipNote", tip_note_source), ("FieldLabel", field_label_source))
    if 'trigger="hover"' not in source or ':show-after="0"' not in source
]
check(f"两个提示组件都是悬停即显示（trigger=\"hover\" + show-after 0）",
      not hover_broken,
      "以下组件仍带显示延迟、或不是悬停触发: " + "、".join(hover_broken))

check("问号图标的命中区比图标本身大（鼠标差一两个像素也要能触发）",
      re.search(r"\.pc-field-label-icon\s*\{[^}]*?padding:", console_styles) is not None,
      "styles/index.css 里 .pc-tip-icon / .pc-field-label-icon 应带 padding，"
      "把 14px 图标的可悬停范围撑大一圈")

# --- 16.1 提示性告警的正文收进问号（components/TipAlert.vue） ----------------
# el-alert 的「一句结论 + 一段解释」一页里多了之后，解释把数据挤到折叠线以下。
# TipAlert 把解释收进标题旁的问号；这一组钉住它的边界，因为这些错法全都不报错：
# 错误也被收进气泡（出事要多点一下才知道）、气泡里塞按钮（点不到，动作等于丢了）、
# 调用点没写标题（只剩一个问号，什么信息都没有）。
TIP_ALERT_SOURCE = read(os.path.join(CONSOLE_DIR, "src/components/TipAlert.vue"))
check("TipAlert 复用 TipNote（图标与气泡全站只有一套交互，不另写 el-tooltip）",
      "TipNote" in TIP_ALERT_SOURCE and "<el-tooltip" not in TIP_ALERT_SOURCE,
      "提示图标分开两套实现，迟早一种悬停即显、一种要点一下")


def tip_alert_blocks(source):
    """取 `<TipAlert ...>...</TipAlert>`（或自闭合）块；粗解析够用，块里没有嵌套同名标签。"""
    blocks = []
    for match in re.finditer(r"<TipAlert\b", source):
        gt = source.find(">", match.start())
        if source[gt - 1] == "/":
            blocks.append(source[match.start():gt + 1])
        else:
            close = source.find("</TipAlert>", gt)
            blocks.append(source[match.start():close + len("</TipAlert>")])
    return blocks


untitled = []
wrong_type = []
interactive = []
tip_alert_files = []
for base, _, names in os.walk(os.path.join(CONSOLE_DIR, "src")):
    for name in names:
        if not name.endswith(".vue") or name == "TipAlert.vue":
            continue
        path = os.path.join(base, name)
        source = read(path)
        if "<TipAlert" not in source:
            continue
        tip_alert_files.append(os.path.relpath(path, CONSOLE_DIR))
        for block in tip_alert_blocks(source):
            if "#title" not in block and re.search(r":?title=\"", block) is None:
                untitled.append((os.path.relpath(path, CONSOLE_DIR), block[:60]))
            if 'type="error"' in block or ":type=" in block:
                wrong_type.append(os.path.relpath(path, CONSOLE_DIR))
            if any(marker in block for marker in ("<el-button", "<CopyText", "pc-tools-row")):
                interactive.append(os.path.relpath(path, CONSOLE_DIR))

check(f"提示性告警已接入 TipAlert（{len(tip_alert_files)} 个文件）",
      len(tip_alert_files) >= 10,
      "TipAlert 一个调用点都没有：说明这次收进问号的约定没有落地")
check("每个 TipAlert 都带标题（问号挂在标题旁，没标题就只剩一个点了没反应的图标）",
      not untitled, "以下调用点没有 #title / title：" + "、".join(f"{f}" for f, _ in untitled))
check("TipAlert 只用于 info / warning，且 type 是字面量（错误类正文必须直显）",
      not wrong_type, "以下文件把错误或动态类型接进了 TipAlert：" + "、".join(sorted(set(wrong_type))))
check("带按钮/复制控件的提示条不收进气泡（气泡里点不到，动作等于丢了）",
      not interactive, "以下文件的 TipAlert 块里有交互控件：" + "、".join(sorted(set(interactive))))

# ------------------------------------------------------------------ 17. 目录浏览的入口

print()
print("17. 目录浏览的入口（工具条常驻、页头不重复、Iceberg 视图可建）")

# 起因：`ResourceState` 命中空态时只渲染 `el-empty`，**默认插槽整个不渲染**。
# 三类对象的工具条原先都写在插槽里，于是「这个库还是空的」这一刻，
# 「新建视图 / 新建函数」按钮跟着表格一起消失了——而那正是最需要它的时刻。
# 表页签当时没暴露，是因为页头另有一颗「新建表」；代价是同一个动作两个入口，
# 而 Iceberg 页连这点运气都没有：页头的按钮与工具条里的重复，空态时仍然只剩页头那颗。
# 三条断言都是「字符串位置」级别的，能拦住把工具条挪回插槽、或把按钮塞回页头。
browse_src = read(BROWSE_VIEW)
iceberg_browse_src = read(os.path.join(CONSOLE_DIR, "src/views/IcebergBrowseView.vue"))
endpoints_source = read(os.path.join(CONSOLE_DIR, "src/api/endpoints.js"))
iceberg_view_controller = read(os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-protocol-iceberg",
    "src/main/java/io/github/melin/lakehouse/rest/iceberg/web/IcebergViewController.java"))
tools_rows_broken = []
for label, source in (("BrowseView", browse_src), ("IcebergBrowseView", iceberg_browse_src)):
    positions = [m.start() for m in re.finditer(r'class="pc-tools-row"', source)]
    state_at = source.index("<ResourceState")
    if len(positions) != 3 or any(pos > state_at for pos in positions):
        tools_rows_broken.append(f"{label}: {len(positions)} 处工具条，"
                                 f"其中 {sum(pos > state_at for pos in positions)} 处在 ResourceState 之后")
check("两个浏览页的三条工具条都在 ResourceState 之外（空态下新建入口仍在）",
      not tools_rows_broken,
      "\n".join(tools_rows_broken))


def page_header_block(source):
    start = source.index("<PageHeader")
    return source[start:source.index("</PageHeader>", start)]


semantic_left = "语义视图" in browse_src
header_extra = [label for label, source in (("BrowseView", browse_src),
                                            ("IcebergBrowseView", iceberg_browse_src))
                if "openCreateTable" in page_header_block(source)]
check("目录浏览没有「语义视图」页签，页头也不再重复放「新建表」",
      not semantic_left and not header_extra,
      ("BrowseView 里仍有「语义视图」文案" if semantic_left else "")
      + ("；页头仍带新建表: " + "、".join(header_extra) if header_extra else ""))

# Iceberg 建视图：前端有入口、端点表登记了它、服务端控制器真有那条 POST。
# 三处任何一处缺失，按钮都会变成 404 或静默不发请求——静态检查能提前抓住。
create_view_path = re.search(r'icebergCreateView: \{ method: .POST., path: .([^\']+). \}',
                             endpoints_source)
# 控制器的路径写在两处：类上的 `@RequestMapping("/v1/{prefix}")` 与方法上的
# `@PostMapping("/namespaces/{namespace}/views")`。端点表里的是拼起来的全路径，
# 因此比的是「去掉类前缀之后的那一段」——直接比全路径永远不相等。
class_prefix = re.search(r'@RequestMapping\("([^"]+)"\)', iceberg_view_controller)
create_view_suffix = (
    create_view_path.group(1)[len(class_prefix.group(1)):]
    if create_view_path and class_prefix and create_view_path.group(1).startswith(class_prefix.group(1))
    else None
)
create_view_mapped = bool(create_view_suffix) and (
    f'@PostMapping("{create_view_suffix}")' in iceberg_view_controller)
check("Iceberg 视图页签有创建入口，且端点路径与控制器一致",
      "openCreateView" in iceberg_browse_src and create_view_mapped,
      "缺: " + "、".join([
          item for item, ok in (
              ("IcebergBrowseView 里的新建视图按钮", "openCreateView" in iceberg_browse_src),
              ("endpoints.js 的 icebergCreateView", create_view_path is not None),
              ("IcebergViewController 的 POST 映射", create_view_mapped),
          ) if not ok
      ]))

# ------------------------------------------------------------------ 18. Catalog 详情·存储

# 这一页两种格式读法不同，而「不同」只允许出现在一个文件里（`api/storageHealth.js`）。
# 页面上混进 Paimon 的 `databases/**` 时，Iceberg catalog 下的症状是一串 404——不白屏，
# 很容易漏看。断言分别钉：页签存在且两格式共用组件、数据来源只有那几个端点、
# 平均是加权的、面板本身不碰写接口，以及三个交互的钉子（Paimon 表开关、明细分页、两卡对齐）。
#
# 第 2 条断言比对的是**调用集合**而不是文本包含：源码注释里会出现 `t.files`、`const files`
# 这类词，裸字符串比对既会漏也会误伤（写这一组时实测过）。

print()
print("18. Catalog 详情·存储（两种格式同一套读法，来源与口径钉死）")

CATALOG_DETAIL = os.path.join(CONSOLE_DIR, "src/views/CatalogDetailView.vue")
STORAGE_PANEL = os.path.join(CONSOLE_DIR, "src/components/CatalogStoragePanel.vue")
STORAGE_API = os.path.join(CONSOLE_DIR, "src/api/storageHealth.js")
STORAGE_UTIL = os.path.join(CONSOLE_DIR, "src/utils/storageHealth.js")
SERVICE_JAVA = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java",
    "io/github/melin/lakehouse/rest/service/ManagementCatalogService.java")
REPO_JAVA = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java",
    "io/github/melin/lakehouse/rest/domain/repo/TableSnapshotRepository.java")

catalog_detail_src = read(CATALOG_DETAIL)
storage_panel_src = read(STORAGE_PANEL)
storage_api_src = read(STORAGE_API)
storage_util_src = read(STORAGE_UTIL)

check("详情页有「存储」页签，两种格式传同一个组件（格式只作参数）",
      'name="storage"' in catalog_detail_src
      and "CatalogStoragePanel" in catalog_detail_src
      and "isIceberg ? 'ICEBERG' : 'PAIMON'" in catalog_detail_src,
      "缺: 页签 / 组件引用 / 格式参数之一")

# 数据源是管理面两个聚合端点：汇总（table-stats，SQL 聚合）+ 逐表明细（table-stats/tables，
# 远程分页）。采集文件里不允许再出现协议面的逐表调用——非快照管理的表
# （Format / Object / Lance）尤其不该被问到快照端点。
mgmt_calls = set(re.findall(r'managementApi\.(\w+)', storage_api_src))
check("存储页读数走管理面聚合端点（汇总 + 远程分页明细），不再逐表调 snapshot / loadTable",
      mgmt_calls == {"getCatalogTableStats", "listCatalogTableRows"}
      and "catalogApi" not in storage_api_src and "icebergApi" not in storage_api_src,
      f"managementApi 调用: {sorted(mgmt_calls)}（应为 getCatalogTableStats + listCatalogTableRows）；"
      "采集文件里不得残留 catalogApi / icebergApi 的逐表调用")

# 汇总口径已下沉到服务端 SQL：加权平均在 ManagementCatalogService，
# 小文件判据（表级平均 < 阈值）在聚合 SQL 里——前端只剩行级派生值。
service_src = read(SERVICE_JAVA)
repo_src = read(REPO_JAVA)
check("平均文件大小是加权的、小文件是表级平均判据（口径在服务端聚合里）",
      "(double) size / filesWithSize" in service_src
      and "s.fileSizeInBytes / s.fileCount < :smallThreshold" in repo_src,
      "加权口径被改成了「各表平均值的平均」——1 张 10 万文件的大表会与 1000 张单文件表等权")

check("存储页只读：面板不直接调协议面或管理面（写动作留在表页的「存储优化」）",
      "catalogApi" not in storage_panel_src and "icebergApi" not in storage_panel_src,
      "面板里出现了直接的 API 调用；取数应当只经 api/storageHealth.js")

# 「只统计 Paimon 表」由服务端按 `tableType` 过滤（onlyPaimon 参数）：
# Format / Object / Lance 表没有快照，混进来只会把「有数据的表」的分母撑大。
check("Paimon 侧有「只统计 Paimon 表」开关，onlyPaimon 传给汇总与明细两个端点",
      "只统计 Paimon 表" in storage_panel_src
      and "onlyPaimon: props.format === 'PAIMON' && onlyPaimon.value" in storage_panel_src
      and "onlyPaimon" in storage_api_src,
      "缺: 面板开关 / onlyPaimon 参数传递之一")

# 「有数据的表」的分子是前端算的：服务端 Totals 没有 withData 字段
# （只有 tables / empty / unknown），读不到就渲染成「—」——表明明有数据，
# 卡片却显示「— / 1」。分子 = tables - empty（有快照即有数据）；
# 「可判定」（再减 unknown）只做小文件占比的分母，两个口径不许混用。
check("「有数据的表」分子在前端算（服务端 Totals 没有 withData 字段）",
      "withSnapshot" in storage_panel_src
      and "item.withData" not in storage_panel_src
      and "(item.tables || 0) - (item.empty || 0)" in storage_panel_src,
      "分子读不到字段会渲染成「—」；必须由 tables - empty 算出")

# 表明细是**远程分页**：打开页面默认取全部表的第一页（不要求先选库）；
# 分页 / 关键字 / 排序全部下推 SQL。排序仍用 sortable="custom"——排序键要传给服务端，
# el-table 自带排序在分页下只排当前页。
check("表明细远程分页：默认拉全部表、TablePager 用服务端 total、排序 custom 下推",
      "表明细" in storage_panel_src and "逐表明细" not in storage_panel_src
      and 'v-if="!database"' not in storage_panel_src
      and "fetchDetail()" in storage_panel_src
      and '<TablePager' in storage_panel_src and ':total="detail.total"' in storage_panel_src
      and "fetchDetail" in storage_panel_src and "onPageChange" in storage_panel_src
      and 'sortable="custom"' in storage_panel_src
      and "database" in storage_api_src and "pageSize" in storage_api_src,
      "缺: 默认全表（不得再挂 v-if=!database 的选库门）/ 远程 total / fetchDetail / 自定义排序之一")

check("按库/Top10 两卡在栅格并排且不吃堆叠边距（等高、顶部对齐）",
      ".pc-sto-grid > :deep(.pc-card + .pc-card)" in storage_panel_src
      and "margin-top: 0" in storage_panel_src,
      "缺: 栅格内边距回收规则——右卡会被全局堆叠边距推下 16px，顶部错位")

# ------------------------------------------------------------------ 19. 表格远程分页

print()
print("19. 表格远程分页（页码与过滤下推，页面只持有一页）")

# 起因：这批表格原本都是「服务端一次给一批、浏览器自己切片」。它不抛异常，只是把
# 三句话悄悄说错：界面上的「共 N 条」说的是这一批而不是库里；过滤只筛得到当页；
# 翻到第 N 页时上一步的过滤条件还在、结果却已经换了一批。三种错法都只有拿真实
# 数据核对才看得出来，所以在这里用静态校验把「谁在翻页、往哪里翻」钉住。
PAGING_COMPOSABLES = os.path.join(CONSOLE_DIR, "src/composables/index.js")
TABLE_PAGER = os.path.join(CONSOLE_DIR, "src/components/TablePager.vue")
composables_source = read(PAGING_COMPOSABLES)

check("composables 只导出远程分页，不再导出浏览器切片的通用分页器",
      "export function useRemotePaging" in composables_source
      and "export function useLocalPaging" not in composables_source,
      "useLocalPaging 的产物是「共 N 条 = 这一批的条数」，留着就会被再一次用起来")

# 名单是**显式**的：新加一个列表页却忘了接分页时，什么都不会报错，
# 只是它的总数永远等于这一页的条数。要加列表页就得往这里加一行。
REMOTE_PAGED_VIEWS = {
    "CatalogsView.vue": "catalog 列表",
    "PrincipalRolesView.vue": "主体角色列表",
    "PrincipalsView.vue": "主体列表",
    "PermissionsView.vue": "授权清单（服务端折叠后再切页）",
    "OptimizationJobsView.vue": "优化批次列表",
    "EventsView.vue": "事件流",
    "CatalogDetailView.vue": "catalog 文件列表",
    "TableView.vue": "表文件 / 分区列表",
    "IcebergTableView.vue": "Iceberg 表文件列表",
    "BrowseView.vue": "库 / 表 / 视图 / 函数",
    "IcebergBrowseView.vue": "namespace / 表 / 视图 / 函数",
}
missing_paging = [name for name in REMOTE_PAGED_VIEWS
                  if "useRemotePaging" not in read(os.path.join(CONSOLE_DIR, "src/views", name))]
check(f"{len(REMOTE_PAGED_VIEWS)} 个列表视图都接了 useRemotePaging", not missing_paging,
      f"这些视图还没接：{missing_paging}")

# 分页器只有 TablePager 一个。各写一份 el-pagination 会漂出「这页能选 100、那页
# 最大 50」和「这页显示总数、那页不显示」的差异，而它们本该是同一条口径。
raw_pager_files = []
pager_uses = []
for folder in (os.path.join(CONSOLE_DIR, "src/views"), os.path.join(CONSOLE_DIR, "src/components")):
    for name in sorted(os.listdir(folder)):
        if not name.endswith(".vue") or name == "TablePager.vue":
            continue
        source = read(os.path.join(folder, name))
        if "<el-pagination" in source:
            raw_pager_files.append(name)
        for block in re.findall(r"<TablePager\b([^>]*?)/>", source, re.S):
            pager_uses.append((name, block))
check("分页器统一走 TablePager（没有页面自己拼 el-pagination）", not raw_pager_files,
      f"这些文件里还有裸 el-pagination：{raw_pager_files}")

# 存储页的明细曾经在浏览器里把页号编成 pageToken（`base64url("offset:N")`），
# 那是服务端 `Paging` 的私有编解码。抄一份到前端，等于把 token 格式变成前端契约：
# 服务端换编码，这一页会安静地永远停在第一页（它不报错，只是第 2 页等于第 1 页）。
STORAGE_HEALTH_API = os.path.join(CONSOLE_DIR, "src/api/storageHealth.js")
storage_api_source = read(STORAGE_HEALTH_API)
check("存储明细按页码取数（客户端不再自己编码 pageToken）",
      "offsetToken" not in storage_api_source
      and "pageToken" not in storage_api_source
      and "pageSize" in storage_api_source
      and "payload?.page?.total" in storage_api_source,
      "客户端编码 token 意味着 token 格式成了前端契约；页码应当原样下推")

check(f"{len(pager_uses)} 处 TablePager 用法都带了 total / page / page-size",
      bool(pager_uses) and all(
          prop in block for _, block in pager_uses
          for prop in (":total=", ":page=", ":page-size=")),
      "少一个 prop 就退化成「只能看第一页」或「总数显示 0」，而它不会报错")

# 类名撞车：全局样式里的 `.pc-opt`（catalog 表格式的选择卡）曾经和
# `TableOptimizationPanel` 的根节点同名，于是整整一屏「存储优化」被套上了
# 选择卡的边框、内边距与 pointer 光标，hover 时边框还会变蓝；同一族里的
# `.pc-opt-dot` 更隐蔽——面板拿它当分隔符 `·`，全局却把它画成 9px 圆点。
# 现在选择卡改叫 `pc-pick*`，`pc-opt-*` 前缀归组件私有：全局样式里不该再出现它。
GLOBAL_CSS = os.path.join(CONSOLE_DIR, "src/styles/index.css")
global_css_source = read(GLOBAL_CSS)
leaked = sorted(set(re.findall(r"\.pc-opt[\w-]*", global_css_source)))
check("全局样式不占用组件私有的 pc-opt-* 前缀（缩写撞车会让整块面板变形）",
      not leaked,
      f"index.css 里仍有这些选择器：{leaked}；组件私有的类名请换前缀（选择卡用 pc-pick）")

# 操作列钉在右侧。窄屏下列多必然横向滚，操作列若跟着内容滚，「滚到右边才找得到
# 按钮、滚回来又不见了」；这一条只在真机上滚一遍才看得出来，所以静态钉住。
FIXED_MISSING = []
for folder in (os.path.join(CONSOLE_DIR, "src/views"), os.path.join(CONSOLE_DIR, "src/components")):
    for name in sorted(os.listdir(folder)):
        if not name.endswith(".vue"):
            continue
        source = read(os.path.join(folder, name))
        for block in re.findall(r"<el-table-column[^>]*label=\"操作\"[^>]*>", source):
            if 'fixed="right"' not in block:
                FIXED_MISSING.append(f"{name}: {' '.join(block.split())[:70]}")
check("带行内动作的表格把「操作」列钉在右侧（不随横向滚动跑掉）", not FIXED_MISSING,
      f"这些操作列缺 fixed=\"right\"：{FIXED_MISSING}")

# query 写在顶层会被静默丢掉：`buildPath` 只读 `params.query`，于是请求照样 200、
# 服务端照样全量返回，症状是「表格显示了全部数据」「点下一页内容不变」，而调用方
# 与服务端之间没有人报错。这里逐字节检查调用形状，而不是相信 PHPStorm 的提示。
QUOTES = chr(34) + chr(39) + chr(96)  # 双引号 / 单引号 / 反引号

def top_level_keys(source, start):
    """返回 start 处那个 `{` 对象的顶层键名。"""
    depth = 0
    quote = None
    index = start
    while index < len(source):
        char = source[index]
        if quote:
            if char == "\\":
                index += 2
                continue
            if char == quote:
                quote = None
        elif char in QUOTES:
            quote = char
        elif char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                break
        index += 1
    body = source[start + 1:index]
    keys = []
    depth = 0
    quote = None
    current = ""
    for char in body:
        if quote:
            if char == "\\":
                current += char
                continue
            if char == quote:
                quote = None
            current += char
            continue
        if char in QUOTES:
            quote = char
            current += char
            continue
        if char in "([{":
            depth += 1
        elif char in ")]}":
            depth -= 1
        if depth == 0 and char == ",":
            token = current.strip()
            if token:
                keys.append(token.split(":")[0].strip())
            current = ""
            continue
        current += char
    token = current.strip()
    if token:
        keys.append(token.split(":")[0].strip())
    return [key for key in keys if key]

MISPLACED_QUERY = []
for name in sorted(os.listdir(os.path.join(CONSOLE_DIR, "src/api"))):
    if not name.endswith(".js") or name == "endpoints.js":
        continue
    source = read(os.path.join(CONSOLE_DIR, "src/api", name))
    for match in re.finditer(r"\b(get|post|put|del)\(\s*'(\w+)'\s*,\s*\{", source):
        if "query" in top_level_keys(source, match.end() - 1):
            MISPLACED_QUERY.append(f"{name}:{source[:match.start()].count(chr(10)) + 1} {match.group(2)}")
check("调用 API 时 query 写在 params 里（写在顶层会被静默丢弃）", not MISPLACED_QUERY,
      f"这些调用把 query 放在了顶层：{MISPLACED_QUERY}；正确形状是 {{ params: {{ query }} }}")

# 端点在：每个分页列表端点都要收 page。少了它，前端的翻页请求会被当成「不分页」，
# 结果是每次翻页都回同一批——界面上表现为「点了下一页，内容没变」。
PAGED_CONTROLLERS = [
    (os.path.join(SERVER_JAVA, "web/ManagementCatalogController.java"), "catalog 列表"),
    (os.path.join(SERVER_JAVA, "web/PrincipalController.java"), "主体列表"),
    (os.path.join(SERVER_JAVA, "web/PrincipalRoleController.java"), "主体角色列表"),
    (os.path.join(SERVER_JAVA, "web/PermissionController.java"), "授权清单"),
    (os.path.join(SERVER_JAVA, "web/OptimizationController.java"), "优化批次列表"),
    (os.path.join(SERVER_JAVA, "web/ConsoleEventController.java"), "事件流"),
    (os.path.join(SERVER_JAVA, "web/ConsoleFileController.java"), "文件列表"),
    (os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java"
                        "/io/github/melin/lakehouse/rest/paimon/web/DatabaseController.java"), "库列表"),
    (os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java"
                        "/io/github/melin/lakehouse/rest/paimon/web/TableController.java"), "表列表"),
    (os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java"
                        "/io/github/melin/lakehouse/rest/paimon/web/PartitionController.java"), "分区列表"),
    (os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java"
                        "/io/github/melin/lakehouse/rest/paimon/web/ViewController.java"), "视图列表"),
    (os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/src/main/java"
                        "/io/github/melin/lakehouse/rest/paimon/web/FunctionController.java"), "函数列表"),
]
no_page_param = [label for path, label in PAGED_CONTROLLERS
                 if not re.search(r"Integer\s+page\b", read(path))]
check(f"{len(PAGED_CONTROLLERS)} 个分页端点都接受 page 参数", not no_page_param,
      f"这些端点没接 page：{no_page_param}（翻页请求会被当成不分页）")

check("TablePager 在 total 为 0 时不渲染（空态已经有说明文字）",
      "total > 0" in read(TABLE_PAGER),
      "空页面再挂一条「共 0 条」只会更吵")

# ------------------------------------------------------------------ 20. 数据预览

print()
print("20. 数据预览（分区默认锁最新、采样必须标注、只走一个端点）")

# 起因：预览是控制台里第一个**真的把行数据读出来**的页面，它有几处错法都不会报错，
# 只是把话说错：
#   - 采样了却不标注 → 用户把 8 个文件里的 100 行当成全表结论；
#   - 只显示一个分母 → 「3/12」被读成「3/128」，「分区已经缩小了范围」这个事实消失；
#   - 前端自己算「最新分区」→ 与服务端两处实现迟早不一致，刷新一次分区就变了；
#   - 分区 chip 的 × 被做成「删掉自动条件」→ 用户点了以为看全表，实际仍在某个分区里；
#   - 页签出现在 Format / Object / Lance 表上 → 点进去只能看到一个「不支持」。
# 这一组把上述五条钉在源码上，另外核对两条端点在服务端真的存在（前端加、服务端没实现
# 的表现是页签里一句「加载失败」，没有任何一处能定位到是谁没写）。
PREVIEW_PANEL = os.path.join(CONSOLE_DIR, "src/components/TablePreviewPanel.vue")
PREVIEW_API = os.path.join(CONSOLE_DIR, "src/api/preview.js")
TABLE_VIEW = os.path.join(CONSOLE_DIR, "src/views/TableView.vue")
PREVIEW_CONTROLLER = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/"
          "lakehouse/rest/web/TablePreviewController.java")
panel_source = read(PREVIEW_PANEL)
preview_api_source = read(PREVIEW_API)

check("预览面板只调 previewApi（不拼下载端点、不直连协议面）",
      "previewApi.preview" in panel_source and "previewApi.partitions" in panel_source
      and "/v1/" not in panel_source and "download" not in panel_source,
      "预览要能走到别的读取路径，就会绕过 TABLE 级 SELECT 与采样限额")

check("采样时必须有提示条，且提示里两个分母都在",
      "sampled" in panel_source
      and "scanned.filesRead" in panel_source
      and "scanned.filesInScope" in panel_source
      and "scanned.filesInTable" in panel_source,
      "只写「只读了 K 个文件」等于不说全表多大；三个文件数说的是三件事")

check("底部状态行同时给出 filesInScope 与 filesInTable",
      "{{ scanned.filesRead }}/{{ scanned.filesInScope }}" in panel_source
      and "全表 {{ scanned.filesInTable }}" in panel_source,
      "只剩一个分母就把「3/12（本分区）」说成「3/128（全表）」")

check("分区 chip 带「自动」角标分支，且 × 的含义是「切到全部分区」",
      "partition.auto" in panel_source and "tp-auto" in panel_source
      and "clearPartition" in panel_source
      and "partitionMode.value = 'all'" in panel_source,
      "× 若被写成「删掉这条自动条件」，用户以为在看全表，实际仍在某个分区里")

check("面板不自己算「最新分区」（不在前端排序 / 取 max）",
      "sort(" not in panel_source and "Math.max(" not in panel_source,
      "两处实现迟早不一致，表现是「刷新一次分区变了」")

check("预览页签只对快照托管表渲染（Format / Object / Lance 表不出现）",
      'v-if="isPaimonTable" label="数据预览" name="preview"' in read(TABLE_VIEW),
      "非快照托管表的数据文件不是 parquet 族，显示一个「不支持」不如不显示")

# 五类失败各有各的下一步：403 指向权限、404 指向快照被清理、409 说明表刚提交过、
# 429 是并发上限、504 要给「换小一点的范围」。混成一句「加载失败」时，
# 用户唯一能做的就是刷新，而其中至少三类刷新是没用的。
missing_codes = [code for code in ("400", "403", "404", "409", "429", "504")
                 if f"status === {code}" not in panel_source]
check("错误态覆盖 400/403/404/409/429/504 六类", not missing_codes,
      f"这些状态码没有单独文案：{missing_codes}")

controller_source = read(PREVIEW_CONTROLLER)
check("两条预览端点在服务端都有实现",
      '@PostMapping("/api/console/v1/tables/{tableId}/preview")' in controller_source
      and '@GetMapping("/api/console/v1/tables/{tableId}/partitions")' in controller_source,
      "前端加了端点、服务端没实现时，页签里只有一句「加载失败」")

check("预览端点用 TABLE 级 SELECT 判权，而不是 DESCRIBE",
      "Access.SELECT" in controller_source and "Access.DESCRIBE" not in controller_source,
      "能看元数据不等于能看数据——这两件事在客户心里是分开的")

check("「加载更多」只依赖游标：hasMore 为假时游标必须清空",
      "response.hasMore ? response.cursor : null" in panel_source,
      "留着旧游标再点一次，会在同一段上重复读")

# Iceberg 表详情页比 Paimon 那页多一步：它按名字加载表（LoadTableResult 是 Iceberg
# 规格的形状，没有本服务端 id），而预览按 id 寻址。因此它必须先换 id 再挂面板——
# 但**只换 id，不另写一个面板**：两种格式的预览在界面上必须是同一个东西，
# 否则"某一列在这张表上显示得不一样"会变成一件需要读两个组件才能解释的事。
ICE_VIEW = os.path.join(CONSOLE_DIR, "src/views/IcebergTableView.vue")
ice_source = read(ICE_VIEW)
check("Iceberg 表详情页挂同一个预览面板（先按名字换 id，不另写组件）",
      "TablePreviewPanel" in ice_source
      and "previewApi.lookupTable" in ice_source
      and 'label="数据预览" name="preview"' in ice_source,
      "另写一个面板等于两套渲染规则：同一列在两种表上会显示得不一样")

check("换表或刷新时作废已换到的内部 id",
      ice_source.count("previewTableId.value = null") >= 2,
      "拿旧表的 id 去预览新表，读到的是别人的数据——比报错严重得多")

# lookup 的三个参数是查询串（端点没有路径占位符）。它们曾平铺在 params 顶层被
# buildPath 静默丢掉，Iceberg 表详情页的「数据预览」于是固定回 400
# "Required parameter 'prefix' is not present"——正是 buildPath 那条守卫的起因。
check("lookupTable 的三个查询参数写进 params.query（prefix 不是路径参数）",
      "get('lookupPreviewTable', { params: { query: { prefix, database, table } } })"
      in preview_api_source,
      "平铺在 params 顶层会被静默丢掉，请求变成无参 lookup，服务端回缺 prefix 的 400")

# ------------------------------------------------------------------ 21. 血缘

print()
print("21. 血缘（表详情页的「血缘」页签：图 / 邻接表 / 列映射）")

# 这一个特性横跨「两个详情页 + 七个组件 + 三个纯函数模块 + 一个组合式 + 两个端点」，
# 而它的错法几乎都不报错：图能画出来但是歪的、颜色与图例不一致、刷新一次位置全变、
# 页签挂上了但发两次请求。因此钉的是**结构性的那几条**，不是像素。
LINEAGE_DIR = os.path.join(CONSOLE_DIR, "src/components/lineage")
LINEAGE_PANEL = os.path.join(LINEAGE_DIR, "LineagePanel.vue")
LINEAGE_GRAPH = os.path.join(LINEAGE_DIR, "LineageGraph.vue")
LINEAGE_ADJACENCY = os.path.join(LINEAGE_DIR, "LineageAdjacency.vue")
LINEAGE_COLUMNS = os.path.join(LINEAGE_DIR, "LineageColumnTable.vue")
LINEAGE_LAYOUT_JS = os.path.join(CONSOLE_DIR, "src/utils/lineageLayout.js")
LINEAGE_RENDER_JS = os.path.join(CONSOLE_DIR, "src/utils/lineageRender.js")
LINEAGE_COMPOSABLE_JS = os.path.join(CONSOLE_DIR, "src/composables/lineage.js")
LINEAGE_CONTROLLER = os.path.join(SERVER_JAVA, "web/LineageController.java")
LINEAGE_LISTENER = os.path.join(CORE_JAVA, "event/LineageEdgeCleanupListener.java")
STYLE_INDEX = os.path.join(CONSOLE_DIR, "src/styles/index.css")

lineage_panel_source = read(LINEAGE_PANEL)
graph_source = read(LINEAGE_GRAPH)
layout_source = read(LINEAGE_LAYOUT_JS)
render_source = read(LINEAGE_RENDER_JS)
lineage_composable = read(LINEAGE_COMPOSABLE_JS)
lineage_controller = read(LINEAGE_CONTROLLER)
style_source = read(STYLE_INDEX)
table_detail = read(TABLE_VIEW)

# 同步 import 会让「打开一张表」的成本因为多了一个页签而变高：面板带着 Canvas、
# 布局与两个表格组件（约 35KB gzip 前）。两个详情页都要异步。
async_import = "defineAsyncComponent(() => import('@/components/lineage/LineagePanel.vue'))"
check("两个表详情页都用异步组件挂血缘面板",
      table_detail.count(async_import) == 1 and ice_source.count(async_import) == 1,
      "同步 import 等于让每张表的详情页都为一块多数人不看的图付下载与解析成本")

check("两个详情页都有「血缘」页签，且正文按页签名渲染",
      all('label="血缘" name="lineage"' in src and "tab === 'lineage'" in src
          for src in (table_detail, ice_source)),
      "页签点了没反应，通常是因为正文的条件写的是另一个 name")

# 面板自己查数据（挂载即查一跳），父组件没有可调的 load()；不登记就会在换表时
# 被当成「需要重新加载」而调一次不存在的加载器。
check("血缘页签登记为「自带数据」的页签，父组件不替它发请求",
      re.search(r"SELF_CONTAINED_TABS\s*=\s*new Set\(\[[^\]]*'lineage'", table_detail)
      is not None,
      "面板的数据不是 useResource 的一份，父组件替它发请求只会发两次")

# Canvas 里画不出组件库：图与绘制层一旦 import element-plus，就意味着把布局逻辑
# 写进了一个只能靠 Vue 运行时才能测的组件里。
check("图与绘制层不 import element-plus（渲染层与 UI 库解耦）",
      not re.search(r"""from\s+['"]element-plus['"]""", graph_source + render_source),
      "绘制层要能被 tools/lineage-tests 直接调用——它不该依赖 Vue 运行时")

check("三个格式色只从 CSS 变量读，且变量在全局样式里有定义",
      all(f"--fmt-{name}" in render_source and f"--fmt-{name}" in style_source
          for name in ("paimon", "iceberg", "external")),
      "硬编码色值会让画布与图例、目录页徽标三处渐渐不同色，而没人会去比对")

# 确定性：图的空间记忆靠位置。随机数、时钟、DOM 读数都会让同一份数据画到不同地方。
check("布局是纯函数：不读 DOM、不用 Math.random 与 Date.now",
      not any(token in layout_source
              for token in ("document", "window.", "Math.random", "Date.now")),
      "同一份数据两次布局出不同坐标，用户刷新一次就得重新找表")

check("LOD 阈值只有一处实现（带滞回的那一处）",
      "export function lodFor" in render_source
      and "lodFor" not in layout_source,
      "两处阈值一旦不同，缩放停在临界点上会来回换档——视觉上是闪")

# 拖动单张卡片是用户此刻的意图，不是数据：写回布局就会破坏「同一份输入出同一份坐标」，
# 而且换根之后旧位移会把新图钉在毫无关系的错位上。因此偏移留在组件里、只在画与命中时叠加。
check("拖卡片只叠加视图位移，布局仍只吃数据（偏移不进 layout）",
      "shiftPositions" in graph_source
      and re.search(r"export function shiftPositions\(", layout_source) is not None
      and "dragOrigin.kind === 'card'" in graph_source
      and "offsets.clear()" in graph_source,
      "把拖动结果写回布局，刷新一次位置全变——图的空间记忆就没了")

check("边按「颜色 + 线宽」分组后用 Path2D 批量描边",
      "new Path2D()" in render_source and "ctx.stroke(group.path)" in render_source,
      "1500 条边逐条 stroke 会越过 16ms 的帧预算，拖拽时表现为掉帧")

check("面板只经 lineageApi 取数（不手拼管理面地址）",
      "lineageApi" in lineage_panel_source
      and "/api/management/v1/lineage" not in lineage_panel_source,
      "路径散在组件里之后，服务端改一次路径就要全文搜索")

check("控制台不声明血缘的写入口（上报只给引擎侧）",
      "/api/management/v1/lineage/runs" not in endpoints_source,
      "手工上报等于让人手写一条假的依赖关系")

check("列映射切到「列」视图才发第二次请求（图与邻接表共用同一次响应）",
      "if (next === 'columns') loadColumns()" in lineage_panel_source,
      "三视图各发一次请求时，「切过去看一眼再切回来」要白等两次网络")

check("节点超过 500 自动落邻接表，且留一个「仍要看图」的出口",
      "GRAPH_NODE_LIMIT = 500" in lineage_composable
      and "forceGraph" in lineage_panel_source and "仍要看图" in lineage_panel_source,
      "超大图直接画会卡住主线程；只降级不给出口，等于把功能关掉")

check("邻接表与列映射表用 el-table-v2（虚拟滚动，也是 Canvas 的无障碍替代）",
      "el-table-v2" in read(LINEAGE_ADJACENCY) and "el-table-v2" in read(LINEAGE_COLUMNS),
      "Canvas 对读屏是空白，表格是唯一的可达路径；不分页的表格在 500 行上会卡")

check("抽屉打开时画布让位（按让位后的宽度重排，而不是被压扁）",
      "padding-right: 340px" in lineage_panel_source and "lp-shifted" in lineage_panel_source,
      "被压扁的图比不看更糟：坐标还在，只是挤成一团")

check("血缘的六个端点在服务端都有实现",
      all(mapping in lineage_controller for mapping in (
          '@PostMapping("/runs")', '@GetMapping("/runs")', '@GetMapping("/runs/{runId}")',
          '@GetMapping("/tables")', '@GetMapping("/columns")', '@GetMapping("/column-edges")')),
      "前端加了端点、服务端没实现时，页签里只有一句「加载失败」")

# 边表是状态、run 是事件：表被删时由事件监听器级联删边，否则图上会留下一堆
# 打不开的节点，而且永远清不掉（清理任务只清 run）。
lineage_listener = read(LINEAGE_LISTENER)
check("表被删除时级联清理边表",
      "TABLE_DROPPED" in lineage_listener and "TABLE_UNREGISTERED" in lineage_listener
      and "dropEdges" in lineage_listener,
      "留下的是查不到、点不开、也不会自己消失的节点")

# ------------------------------------------------------------------ 22. 执行集群

print()
print("22. 执行集群（catalog 级；没配 / 停用 / 验证失败时整条链路 fail-closed）")

# 这一组钉的是「多集群」这件事的**形状**，因为它的错法全都不报错：
# 端点挂错层级 → 控制台多出一个不属于任何 catalog 的资源；
# 状态多算一份 → 列表说正常、点进去说待验证；
# 凭据从读接口漏出去 → 页面照常工作，只是明文进了浏览器；
# yml 里留着提交参数 → 与执行集群里的配置两份并存，谁生效说不清（而且写的那份不生效）；
# 缺了 fail-closed → 策略能保存、任务永远不跑，没人会发现。
EXEC_CLUSTER_PREFIX = "/api/management/v1/catalogs/{catalogName}/execution-cluster"
EXEC_ENDPOINT_NAMES = ("getExecutionCluster", "updateExecutionCluster", "deleteExecutionCluster",
                       "parseExecutionClusterKubeconfig", "probeExecutionCluster")

# --- 22.1 五个端点都挂在 catalog 下，没有一级资源 ---------------------------
exec_routes = {name: endpoints.get(name) for name in EXEC_ENDPOINT_NAMES}
wrong_scope = [f"{name}: {route}" for name, route in exec_routes.items()
               if route is None or not route[1].startswith(EXEC_CLUSTER_PREFIX)]
check("执行集群的五个端点都存在，且路径都以 catalog 为父路径（不引入一级资源）",
      not wrong_scope, "\n".join(wrong_scope) or "缺端点")

# --- 22.2 服务端控制器的路由前缀与动词映射 ----------------------------------
EXEC_CONTROLLER = os.path.join(SERVER_JAVA, "web/ExecutionClusterController.java")
exec_controller = read(EXEC_CONTROLLER)
check("控制器类级路由与端点前缀一致",
      f'@RequestMapping("{EXEC_CLUSTER_PREFIX}")' in exec_controller,
      "类级 @RequestMapping 与 endpoints.js 的路径前缀不一致")
missing_verbs = [verb for verb, marker in (
    ("GET", "@GetMapping\n"), ("PUT", "@PutMapping\n"), ("DELETE", "@DeleteMapping\n"),
    ('POST "/kubeconfig/parse"', '@PostMapping("/kubeconfig/parse")'),
    ('POST "/probe"', '@PostMapping("/probe")')) if marker not in exec_controller]
check("控制器的五个动词映射齐全（GET/PUT/DELETE + parse/probe）",
      not missing_verbs, "缺：" + "、".join(missing_verbs))

# --- 22.3 三种集群类型：服务端枚举与前端词表各只有一份 ----------------------
CLUSTER_TYPE_ENUM = os.path.join(SERVER_JAVA, "support/ClusterType.java")
EXEC_CLUSTER_UTIL = os.path.join(CONSOLE_DIR, "src/utils/executionCluster.js")
server_types = set(re.findall(r"^\s{4}([A-Z_]+)\(", read(CLUSTER_TYPE_ENUM), re.M))
front_types = set(re.findall(r"value: '([A-Z_]+)'", read(EXEC_CLUSTER_UTIL)))
check(f"集群类型两处一致（服务端 {len(server_types)} 种，前端 {len(front_types)} 种）",
      server_types == front_types and len(server_types) == 3,
      f"服务端 {sorted(server_types)} / 前端 {sorted(front_types)}")

# --- 22.4 五种状态：前端只翻译，不重算 --------------------------------------
STATUS_ENUM = os.path.join(SERVER_JAVA, "support/ExecutionClusterStatus.java")
server_statuses = set(re.findall(r"^\s{4}([A-Z_]+)[,(]", read(STATUS_ENUM), re.M))
status_util = read(EXEC_CLUSTER_UTIL)
# 只取 CLUSTER_STATUSES 这一个对象字面量里的键：同一个文件里还有 CONTEXT_VERDICTS
# （OK / WARN / UNSUPPORTED / UNAVAILABLE），一并抓进来会让这条断言永远失败
statuses_block = status_util.split("export const CLUSTER_STATUSES = {")[1].split("\n}\n")[0]
front_statuses = set(re.findall(r"^  ([A-Z_]+): \{", statuses_block, re.M))
check(f"执行集群状态两处一致（{len(server_statuses)} 种）",
      server_statuses == front_statuses and len(server_statuses) == 5,
      f"服务端 {sorted(server_statuses)} / 前端 {sorted(front_statuses)}")
# 前端一旦自己比较两个 hash，就会出现「列表说正常、点进去说待验证」——这条断言挡的就是它。
# 判据必须在注释之外找：这个文件的头注释**正在**解释「为什么前端不比较它们」，
# 不先去掉注释就等于把说明当成违规。
def strip_js_comments(source):
    """去掉 // 与 /* */ 注释（保留字符串里的内容与行数）。"""
    without_block = re.sub(r"/\*.*?\*/", "", source, flags=re.S)
    return re.sub(r"(?m)^\s*//.*$", "", without_block)


status_code = strip_js_comments(status_util)
check("前端不重算状态（代码里不出现 configHash / probeConfigHash，判定只在服务端）",
      "probeConfigHash" not in status_code and "configHash" not in status_code,
      "utils/executionCluster.js 的代码里出现了 hash 比较：状态判定必须只在服务端")

# --- 22.5 列表摘要：DTO 带字段，且一次取一页（不是 N+1） --------------------
MANAGEMENT_DTOS = os.path.join(SERVER_JAVA, "dto/ManagementDtos.java")
catalog_dto = read(MANAGEMENT_DTOS)
check("Catalog DTO 带执行集群摘要",
      re.search(r"record Catalog\([^)]*ExecutionClusterDtos\.Summary executionCluster", catalog_dto, re.S) is not None,
      "ManagementDtos.Catalog 没有 executionCluster 组件")
catalog_service = read(MANAGEMENT_CATALOG_SERVICE)
check("catalog 列表一次批量取摘要（一条 IN 查询，不逐行查）",
      "executionClusters.summaries(" in catalog_service
      and "executionClusters.summaryOf(" not in catalog_service.split("public Catalogs list()")[1].split("public ")[0],
      "list() 里用的是逐行的 summaryOf(...)，会退化成 N+1")

# --- 22.6 列表那一列与按钮 ------------------------------------------------
catalogs_view = read(CATALOGS_VIEW)
check("catalog 列表有「执行集群」列，且用 clusterCell 翻译状态",
      'label="执行集群"' in catalogs_view and "clusterCell(" in catalogs_view,
      "列表缺列或没走 utils/executionCluster.js")
check("未配置的行在操作列上是主色按钮（它是待办，不是可选动作）",
      "execCell(row).configured ? '' : 'primary'" in catalogs_view,
      "执行集群按钮没有按「是否已配置」区分样式")

# --- 22.7 凭据只进不出 ----------------------------------------------------
EXEC_DTOS = os.path.join(SERVER_JAVA, "dto/ExecutionClusterDtos.java")
exec_dtos = read(EXEC_DTOS)
read_model = exec_dtos.split("public record ExecutionCluster(")[1].split(") {")[0]
leaked = [field for field in ("String secretAccessKey", "String clientSecret",
                              "String catalogToken", "String kubeconfigSealed")
          if field in read_model]
check("读模型不含任何凭据明文（kubeconfig 只回摘要，秘密只回 has*）",
      not leaked, "读模型里出现了：" + "、".join(leaked))
# 「留空＝保持原样」对四个秘密成立，但**它们没有「清空」这个合法状态**：kubeconfig /
# EKS 凭据 / AKS 凭据是建客户端的必需材料，清掉之后配置连探活都跑不了（服务端 400），
# 语义等于删掉整份配置（那是 DELETE）。所以这里断言两件事：可选的 catalogToken 有
# clearCatalogToken，必需凭据**没有** clearX——后者出现就说明有人加回了一个永远 400 的按钮。
check("可选的 data 面令牌有显式清空开关，必需凭据没有（清掉它等于删配置）",
      "Boolean clearCatalogToken" in exec_dtos and "Boolean clearCredentials" not in exec_dtos,
      "UpdateExecutionClusterRequest 的清空开关与「凭据必需」这条前提不一致")

# --- 22.8 yml 与服务端配置类都只剩节拍 ------------------------------------
APP_YML = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/application.yml")
yml_text = read(APP_YML)
optimization_block = re.search(r"^    optimization:\n(.*?)(?=^ {4}\w)", yml_text, re.S | re.M)
optimization_block = optimization_block.group(1) if optimization_block else ""
removed_keys = [key for key in ("namespace:", "image:", "image-pull-policy:", "api-server:",
                                "service-account:", "token-file:", "ca-file:", "management-url:",
                                "catalog-token:", "max-tables-per-job:", "max-concurrent-jobs:",
                                "job-timeout:", "submitter:") if key in optimization_block]
check("application.yml 的 optimization 段不再有提交参数（只剩三个节拍键）",
      not removed_keys, "仍存在：" + "、".join(removed_keys))

REST_PROPERTIES = os.path.join(CORE_JAVA, "config/RestServerProperties.java")
optimization_class = read(REST_PROPERTIES).split("class Optimization {")[1].split("\n    }")[0]
fields = re.findall(r"private \w+(?:<[^>]+>)? (\w+) =", optimization_class)
check("RestServerProperties.Optimization 与 yml 对齐（只有三个节拍字段）",
      sorted(fields) == ["dispatchInterval", "scanInterval", "schedulerEnabled"],
      f"实际字段：{sorted(fields)}")

# --- 22.9 fail-closed 的落点 ---------------------------------------------
TABLE_OPTIMIZATION_SERVICE = os.path.join(SERVER_JAVA, "service/TableOptimizationService.java")
gate_count = read(TABLE_OPTIMIZATION_SERVICE).count("clusters.assertDispatchable(")
check("保存策略、立即优化与索引建/删三处都 fail-closed（各一次 assertDispatchable）",
      gate_count == 3, f"实际出现 {gate_count} 次")
check("出批侧在造批次之前判「可派发」（不可派发就整组跳过、不动游标）",
      "clusters.dispatchable(" in read(os.path.join(SERVER_JAVA, "service/OptimizationBatchService.java")),
      "OptimizationBatchService 没有判断可派发")

# --- 22.10 提交器只剩 fabric8 一种 ---------------------------------------
SUBMIT_DIR = os.path.join(SERVER_JAVA, "service/submit")
legacy = [name for name in ("KubernetesJobSubmitter.java", "LoggingJobSubmitter.java")
          if os.path.exists(os.path.join(SUBMIT_DIR, name))]
check("旧的两种提交器已删除（提交方式只剩 fabric8）",
      not legacy, "仍存在：" + "、".join(legacy))
check("fabric8 提交器禁用 autoConfigure 回落，并断言 master URL",
      "withAutoConfigure(false)" in read(os.path.join(SERVER_JAVA, "service/exec/ExecutionClientFactory.java"))
      and "verifyMasterUrl" in read(os.path.join(SERVER_JAVA, "service/exec/ExecutionClientFactory.java")),
      "ExecutionClientFactory 缺少「不回落」或「master URL 断言」")

# --- 22.11 建表语句里有这张表 ------------------------------------------
SCHEMA_SQL = os.path.join(ROOT, "sql/schema-mysql.sql")
check("sql/schema-mysql.sql 里有 lakehouse_catalog_execution_cluster",
      "create table lakehouse_catalog_execution_cluster" in read(SCHEMA_SQL).lower(),
      "实体加了但没重新执行 scripts/gen-mysql-ddl.sh")

# --- 22.12 M5：两组批次策略 + 两段 Spark 参数 -----------------------------
#
# 这一小节钉的是 M5 的**三处静默风险**，它们全都不报错：
# ① 两组策略的字段名写错一个字母 → 保存那条路径静默忽略它（@JsonIgnoreProperties 兜住了未知键），
#    界面显示改了、库里还是老值；
# ② 两组策略或 Spark 参数被顺手塞进 `configHash()` → 改一次配额就把状态打回「待验证」，
#    而验收清单里正好有一条要求「只改 maxScanTablesPerJob 不改 probe_status」；
# ③ 白名单在服务端与前端各写一份而内容不一致 → 前端提示「这些键会被丢弃」而服务端照收，
#    或者反过来：前端以为能填的键，保存时被静默丢掉。
EXEC_ENTITY = os.path.join(
    SERVER_JAVA, "domain/entity/CatalogExecutionClusterEntity.java")
exec_entity = read(EXEC_ENTITY)

# ① 实体两处（字段名 + 列名）都要在，且两个 int 列必须带 DEFAULT——
#    存量库上的 `ALTER TABLE ... ADD COLUMN ... NOT NULL` 没有 DEFAULT 会直接跑不通，
#    而这条只在 V2 迁移真的被执行时才暴露。
M5_COLUMNS = {
    "maxScanTablesPerJob": "max_scan_tables_per_job",
    "scanJobTimeoutSeconds": "scan_job_timeout_seconds",
    "optimizationSparkConf": "optimization_spark_conf",
    "scanSparkConf": "scan_spark_conf",
}
missing_fields = [field for field in M5_COLUMNS if f"private int {field} " not in exec_entity
                  and f"private String {field};" not in exec_entity]
missing_columns = [column for column in M5_COLUMNS.values() if f'name = "{column}"' not in exec_entity]
check("M5 的 4 个字段在实体上齐全（两个 int + 两个 text，列名按同一命名法）",
      not missing_fields and not missing_columns,
      "缺字段：" + "、".join(missing_fields) + " 缺列名：" + "、".join(missing_columns))
missing_defaults = [field for field in ("maxScanTablesPerJob", "scanJobTimeoutSeconds")
                    if f"integer default" not in exec_entity]
check("两个 scan 列都是 NOT NULL + DEFAULT（否则存量库加列跑不通）",
      len(missing_defaults) == 0 and all(
          v in exec_entity for v in ("integer default 200", "integer default 3600")),
      "这两个列缺 columnDefinition 里的默认值：加 NOT NULL 列时存量行必须能取到值")

# 并发数只有一处（`maxConcurrentJobs`）：优化批次与扫描作业共用它，
# 实体内不该再出现独立的 `maxConcurrentScans`——列还在就会被读成「各算各的配额」。
# 判据要**排除注释**：解释「为什么删掉这一列」的 Javadoc 里必然会提到这个名字，
# 只判 `@Column` 声明与字段声明（那两处才是真的会生成列的地方）。
exec_code_only = "\n".join(line for line in exec_entity.split("\n")
                           if not line.strip().startswith(("*", "//")))
check("扫描不再有独立并发列（共用 maxConcurrentJobs 一把闸门）",
      "maxConcurrentScans" not in exec_code_only
      and "max_concurrent_scans" not in exec_code_only,
      "实体里仍有 maxConcurrentScans：口径已改为两类任务共用 maxConcurrentJobs")

# DTO 读写两侧都要有这 4 个字段：只加读侧的表现是「保存了但读回来是旧值」。
exec_dtos = read(EXEC_DTOS)
m5_names = ("maxScanTablesPerJob", "scanJobTimeoutSeconds",
            "optimizationSparkConf", "scanSparkConf")
read_model = exec_dtos.split("public record ExecutionCluster(")[1].split(") {")[0]
write_model = exec_dtos.split("public record UpdateExecutionClusterRequest(")[1].split(") {")[0]
check("M5 的 4 个字段在读写两个 record 里都有（读侧 int/String，写侧 Integer/String）",
      all(name in read_model for name in m5_names) and all(name in write_model for name in m5_names),
      "缺读侧：" + "、".join(n for n in m5_names if n not in read_model)
      + " 缺写侧：" + "、".join(n for n in m5_names if n not in write_model))
# 写侧尤其要盯住：只删实体列而留着 DTO 字段，前端提交的 `maxConcurrentScans`
# 会被 `@JsonIgnoreProperties` 静默吞掉——报错没有，值也没落库。
check("DTO 两侧都不再暴露 maxConcurrentScans（否则会被静默忽略）",
      "maxConcurrentScans" not in read_model and "maxConcurrentScans" not in write_model,
      "DTO 里仍有 maxConcurrentScans：前端提交的键会被静默丢弃")

# ② `configHash()` 必须**不含** M5 字段。这条是验收清单里
#    「只改 maxScanTablesPerJob 不改 probe_status」的机械版本。
EXEC_SERVICE = os.path.join(SERVER_JAVA, "service/exec/ExecutionClusterService.java")
exec_service = read(EXEC_SERVICE)
hash_block = exec_service.split("static String configHash(", 1)[1].split("\n    }", 1)[0]
# 先确认真的截到了方法体：标记串被改名时 block 会退化成空串，
# 于是「不含 M5 字段」必然成立——这条断言会从「守住红线」变成「永远通过」。
check("configHash() 能被正确定位（否则下面那条红线是空断言）",
      "entity.getClusterType()" in hash_block and "entity.getCatalogTokenSealed()" in hash_block,
      "截不到 configHash() 的方法体：本节的核心断言会假通过")
leaked_in_hash = [name for name in m5_names if name in hash_block]
check("两组策略与 Spark 参数都不进 config_hash（改配额不该要求重新验证连接）",
      not leaked_in_hash, "configHash() 里出现了：" + "、".join(leaked_in_hash))

# 白名单的键族**逐字**一致：服务端用前缀列表、前端也用前缀列表，两边都从同一份文档抄。
server_prefixes = set(re.findall(r'"(spark\.[\w.]*\.)"', exec_service))
front_prefixes = set(re.findall(r"^  '([\w.]+\.)',", read(EXEC_CLUSTER_UTIL), re.M))
check("Spark 参数白名单前缀两处一致（服务端过滤用，前端只做提示）",
      server_prefixes and server_prefixes == front_prefixes,
      f"服务端 {sorted(server_prefixes)} / 前端 {sorted(front_prefixes)}")

# 白名单生效的落点必须在 `apply()` 里被调用：定义了却不调 = 用户在表单里填什么都会原样落库。
check("写入路径确实过白名单（normalizeSparkConf 被调用两次，两组各一次）",
      exec_service.count("normalizeSparkConf(request.") == 2,
      "Spark 参数落库前没有过滤，或只过滤了一组")

# ③ 抽屉：⑦ 两段、⑤⑥ 两组，且 catalogToken 不在任何一组策略里。
EXEC_DRAWER = os.path.join(CONSOLE_DIR, "src/components/ExecutionClusterDrawer.vue")
drawer = read(EXEC_DRAWER)
for title in ("表优化批次策略", "敏感识别批次策略", "Spark 参数"):
    check(f"抽屉里有「{title}」段", f'title="{title}"' in drawer, "抽屉缺这一段")

# catalogToken 与它所在的那一段之间不能夹着策略段标题：判据是「catalogToken 输入框出现在
# 第一个策略段标题之前」。放错组不会报错，只会让读者以为它只服务扫描。
token_pos = drawer.find('v-model="state.form.catalogToken"')
first_strategy_pos = drawer.find('title="表优化批次策略"')
check("catalogToken 在 ④ 运行位置段（两类任务都用它，不归任何一组策略）",
      0 < token_pos < first_strategy_pos,
      "catalogToken 出现在策略段之后，会被读成「只有那一类任务用」")

# 两段 Spark 参数各自要在**三处**都在：`formOf` 回填、`buildPayload` 提交、模板里的 v-model。
# 只看「字段名出现过」是不够的——漏了 `buildPayload` 那一行，整个文件里这个名字依然到处都是，
# 而表现为「填了保存不进去」（提交报文里没有这个键）。
def section(source, marker, count=1):
    """从 marker 起截一段（默认到下一个顶层函数/块结束），用来按函数分区断言。"""
    body = source.split(marker, 1)
    if len(body) < 2:
        return ""
    return body[1].split("\n}\n", count)[0] if count else body[1]


form_of_block = section(drawer, "function formOf(dto) {")
payload_block = section(drawer, "function buildPayload() {")
# 两个标签页复用同一个编辑器。按任务核对字段，防止两页串用参数。
spark_fields = {"optimization": "optimizationSparkConf", "scan": "scanSparkConf"}
tab_source = re.search(r"const\s+sparkTabs\s*=.*?\[(.*?)\]", drawer, re.S)
tab_fields = re.findall(r"""\bname:\s*['"](\w+)['"][^{}]*?\bfield:\s*['"](\w+)['"]""",
                        tab_source[1] if tab_source else "")
template_block = re.sub(r"<!--.*?-->", "", drawer.split("<template>", 1)[-1], flags=re.S)
spark_pane = re.search(r'<el-tab-pane\b[^>]*\bv-for="tab in sparkTabs"[^>]*>(.*?)</el-tab-pane>',
                       template_block, re.S)
two_conf_ok = (
    sorted(tab_fields) == sorted(spark_fields.items())
    and spark_pane is not None
    and ':name="tab.name"' in spark_pane[0].split(">", 1)[0]
    and re.search(r'<SparkConfEditor\b[^>]*\bv-model="state\.form\[tab\.field\]"', spark_pane[1]) is not None
    and all(re.search(rf"^\s*{name}:\s*dto\.{name}\b", form_of_block, re.M)
            and re.search(rf"^\s*{name}:\s*form\.{name}\b", payload_block, re.M)
            for name in spark_fields.values())
)
check("两段 Spark 参数在回填 / 提交报文 / 模板三处都齐全",
      two_conf_ok,
      "请核对表优化、敏感识别的标签页字段映射、编辑器绑定以及同名字段的回填和提交")

# 两组策略的 5 个数字同样要三处齐全（与上一条同一类错法）。
# 注意是 5 而不是 6：`maxConcurrentJobs` 一项被两类任务共用，
# 扫描那组只有「一批几张表」与「批次超时」。
batch_names = ("maxTablesPerJob", "maxConcurrentJobs", "jobTimeoutSeconds",
               "maxScanTablesPerJob", "scanJobTimeoutSeconds")
batch_ok = all(name in form_of_block and name in payload_block for name in batch_names)
check("两组批次策略的 5 个数字都进回填与提交报文",
      batch_ok,
      "缺：" + "、".join(n for n in batch_names if n not in form_of_block or n not in payload_block))

# 前端默认值必须与服务端实体的 DEFAULT 逐个对上：前端给一个「看起来更合理」的数，
# 就会造出「打开抽屉看到 50、保存一提交变成 20」——而现象是「我什么都没改，值自己变了」。
front_defaults = dict(re.findall(r"^  (\w+): (\d+),$", read(EXEC_CLUSTER_UTIL), re.M))
mismatched = [name for name, value in (("maxScanTablesPerJob", "200"),
                                       ("scanJobTimeoutSeconds", "3600"))
              if front_defaults.get(name) != value or f"integer default {value}" not in exec_entity]
check("前端两组默认值与服务端列 DEFAULT 逐字相同",
      not mismatched, "对不上：" + "、".join(mismatched))
# 前端也不该再有 `maxConcurrentScans`：它没有对应的服务端列，
# 留在工具层就是「表单里有一个保存不进任何地方的输入框」。
check("前端批次默认值里没有 maxConcurrentScans（扫描并发用 maxConcurrentJobs）",
      "maxConcurrentScans" not in front_defaults,
      "前端仍有 maxConcurrentScans：抽屉里会多出一项存不进去的并发数")
# 抽屉里同样不许有：`v-model="state.form.maxConcurrentScans"` 或默认值常量。
# 判据用**代码形态**（绑定 / 赋值 / 键）而不是裸名字——注释里解释「这项为什么没有」时会提到它。
check("抽屉里没有 maxConcurrentScans 的绑定或默认值",
      not re.search(r"(state\.form\.maxConcurrentScans|maxConcurrentScans\s*:)", read(EXEC_DRAWER)),
      "抽屉里仍有 maxConcurrentScans 的输入框或默认值：它没有对应的服务端列，存不进去")

# --- 22.13 V2 增量迁移与基线脚本的双路径 ----------------------------------
#
# M5 加了列，而 V1 基线**一旦被任何库应用过就不能再改**（Flyway 比 checksum，
# 改了会让所有存量库拒启动）。因此结构变更只能走手写的 V2+，而
# `gen-flyway-baseline.py` 必须同时具备两条路径：
# 写路径拒绝（否则下一次有人跑它，V1 会被快照覆盖回「含 V2 列」的样子、
# 与库里的 V1 不再逐字相同）、`--check` 信息性跳过（演进阶段二者本就不再一致）。
MIGRATION_DIRS = (os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/mysql"),
                  os.path.join(ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/resources/db/migration/postgresql"))
for vendor_dir in MIGRATION_DIRS:
    vendor = os.path.basename(vendor_dir)
    versions = sorted(f for f in os.listdir(vendor_dir) if re.match(r"^V\d+__", f)) \
        if os.path.isdir(vendor_dir) else []
    v2 = [f for f in versions if f.startswith("V2__")]
    v2_text = read(os.path.join(vendor_dir, v2[0])) if v2 else ""
    scan_cols = [column for column in ("max_scan_tables_per_job",
                                       "scan_job_timeout_seconds", "optimization_spark_conf",
                                       "scan_spark_conf") if column not in v2_text]
    check(f"{vendor} 有 V2 增量且包含 4 个新列",
          len(v2) == 1 and not scan_cols,
          ("缺 V2" if not v2 else "") + ("缺列：" + "、".join(scan_cols) if scan_cols else ""))
    # 反向断言：迁移里也不该出现独立的扫描并发列（口径是两类任务共用 maxConcurrentJobs）。
    # 同实体那条：文件头有一行 `-- **这里没有 max_concurrent_scans**` 的解释，
    # 因此只判**可执行语句**（`alter table` / `add column`），注释不算。
    v2_sql = "\n".join(line for line in v2_text.split("\n")
                       if not line.strip().startswith("--"))
    check(f"{vendor} 的 V2 里没有 max_concurrent_scans",
          "max_concurrent_scans" not in v2_sql,
          "V2 里仍有 max_concurrent_scans：与「共用一把闸门」的口径冲突")

# 两个 int 列在 V2 里必须带 DEFAULT：`add column ... not null` 而存量库表里已有行，
# 没有 DEFAULT 的那一列会直接让迁移失败（空库上跑永远看不到这个态）。
mysql_v2 = read(os.path.join(MIGRATION_DIRS[0], "V2__add_scan_strategy_and_spark_conf.sql"))
check("V2 的两个 NOT NULL 列都带 DEFAULT（存量库升级才跑得通）",
      all(f"default {value}" in mysql_v2 for value in ("200", "3600")),
      "有 NOT NULL 列没带 DEFAULT：存量库上 ADD COLUMN 会失败")

GEN_BASELINE = os.path.join(ROOT, "scripts/gen-flyway-baseline.py")
baseline_script = read(GEN_BASELINE)
check("基线脚本写路径拒绝、--check 信息性跳过（两条路径都在）",
      "return 2" in baseline_script and "args.check" in baseline_script,
      "缺少双路径之一：要么会把演进后的快照覆盖回 V1，要么 --check 在演进阶段恒失败")

# ------------------------------------------------------------------ 23. 定时刷新

print()
print("23. 定时刷新（Catalog / 优化任务列表；默认开启、5 秒一拍、静默重取）")

# 这一组钉的是「定时刷新」的**静默性**与**唯一实现**，因为它的错法全都不报错：
# 定时器里调了 `reload()` → 表格每 5 秒闪一次遮罩（看起来像一直在加载，其实是坏的）；
# 静默刷新失败时把表格清空 → 有数据的一屏突然变空，像「数据被删了」；
# 后端标签页照常轮询 → 页签开一夜，第二天账单上多几千次查询；
# 离开页面没清定时器 → 换一个页面还在打上一个页面的接口；
# 默认值/档位抄两份 → 两个列表页的默认节拍悄悄不一样。
AUTO_REFRESH_UTIL = os.path.join(CONSOLE_DIR, "src/utils/autoRefresh.js")
AUTO_REFRESH_CONTROL = os.path.join(CONSOLE_DIR, "src/components/AutoRefreshControl.vue")
COMPOSABLES_JS = os.path.join(CONSOLE_DIR, "src/composables/index.js")
OPTIMIZATION_JOBS_VIEW = os.path.join(CONSOLE_DIR, "src/views/OptimizationJobsView.vue")

auto_util = read(AUTO_REFRESH_UTIL)
auto_control = read(AUTO_REFRESH_CONTROL)
composables_js = read(COMPOSABLES_JS)

# --- 23.1 默认值只有一份 ---------------------------------------------------
check("默认「开启 + 5 秒」只在 utils/autoRefresh.js 里定义一次",
      "AUTO_REFRESH_DEFAULT = Object.freeze({ enabled: true, seconds: 5 })" in auto_util
      and "seconds: 5" not in auto_control,
      "控件或视图里另写一份默认值：改一处之后两个列表页的默认节拍就不一样了")

# --- 23.2 档位只有一份，控件按它渲染 --------------------------------------
check("节拍档位只有一份（控件 v-for 渲染 AUTO_REFRESH_INTERVALS，不另抄数字）",
      'v-for="option in AUTO_REFRESH_INTERVALS"' in auto_control
      and "3, 5, 10, 30, 60" not in auto_control,
      "档位抄两处：加一档时下拉里没有它，而手选的节拍可能不在档位里")

# --- 23.3 两个列表页各接一份，偏好键不重名 -------------------------------
for label, view_path in (("CatalogsView", CATALOGS_VIEW),
                         ("OptimizationJobsView", OPTIMIZATION_JOBS_VIEW)):
    view_source = read(view_path)
    check(f"{label} 同时挂了控件与定时器（useAutoRefresh）",
          "AutoRefreshControl" in view_source and "useAutoRefresh(" in view_source,
          "只画了开关没接定时器：打开开关什么都不会发生")
page_keys = re.findall(r"page: '([\w-]+)'", read(CATALOGS_VIEW) + read(OPTIMIZATION_JOBS_VIEW))
check("两个列表页的偏好键不重名（各存一份，开关互不影响）",
      len(page_keys) == 2 and len(set(page_keys)) == 2, f"实际：{page_keys}")

# --- 23.4 每一拍都走静默路径（不出遮罩、不清表格） ------------------------
# 只取 useAutoRefresh(...) 调用的实参块来看：视图别处出现 load/reload 是正常的，
# 要拦的是**定时器那一拍**里出现它们。
for label, view_path in (("CatalogsView", CATALOGS_VIEW),
                         ("OptimizationJobsView", OPTIMIZATION_JOBS_VIEW)):
    tick = re.search(r"useAutoRefresh\(([\s\S]{0,1500}?)\n\}\)", read(view_path))
    body = tick.group(1) if tick else ""
    check(f"{label} 的定时刷新只走 silentLoad（不出现 load()/reload()）",
          "silentLoad" in body and ".load()" not in body and "reload(" not in body,
          "定时器里调用会置 loading 的 load/reload：那一拍会出遮罩，失败时还会清空表格")

check("静默刷新失败时保留上一份数据（清空表格只发生在非静默路径）",
      composables_js.count("rows.value = []") == 1
      and composables_js.count("staleError.value = describeError(cause)") >= 2,
      "静默路径清空 rows：有数据的一屏每 5 秒被清空一次")

check("静默刷新的失败原因有地方显示（控件上的角标，不抢眼但必须在）",
      "staleError" in auto_control and "定时刷新失败" in auto_control,
      "失败后页面看起来一切正常，数据其实停在几分钟前——这是最坏的一种旧数据")

# --- 23.5 后台暂停、在途不叠加、卸载清定时器 ------------------------------
auto_refresh_fn = re.search(r"export function useAutoRefresh\(([\s\S]*?)\n\}", composables_js)
auto_refresh_fn = auto_refresh_fn.group(0) if auto_refresh_fn else ""
check("后台标签页跳过刷新，切回前台补一拍",
      "visibilitychange" in auto_refresh_fn and "shouldTick(" in auto_refresh_fn,
      "页签开着过夜会一直轮询；切回来又要等满一个整拍才更新，而页面看起来是实时的")
check("上一拍没回来不发下一拍",
      "inFlight" in auto_refresh_fn and "shouldTick(" in auto_refresh_fn,
      "慢网络下请求会堆叠，最后一起返回、一起覆盖，页面开始闪")
check("离开页面时清掉定时器",
      "onUnmounted" in auto_refresh_fn and "clearInterval" in auto_refresh_fn,
      "换到别的页面后还在打上一个页面的接口")

# --- 23.6 展开中的批次明细跟着刷 ------------------------------------------
check("优化任务页连展开中的批次明细一起刷，且同样静默",
      "loadItems(id, { silent: true })" in read(OPTIMIZATION_JOBS_VIEW),
      "展开行停在打开那一刻：用户盯着「跑到哪张表」看的正是这一块")

# ------------------------------------------------------------------ 24. 凭据来源

print()
print("24. 凭据来源（六档标签；判定在服务端，控制台只负责翻译）")

# 这一组钉的是**分层**，不是像素：
#
#   · 判定必须在服务端（CatalogCredentialSource）。判据是「DefaultStorageCredentialManager
#     走哪条分支」，要读 lakehouse.rest.storage.* 与 credential.providers——
#     前端拿不到这两份配置。抄一份到 JS 就一定漂移，而漂移的表现是
#     「界面说在签发、实际在转发」，只在出事那天才被发现。
#   · 控制台只把 mode 翻成标签/颜色/一句说明。因此这里反向断言翻译层里
#     **不出现判据本身**（roleArn / stsUnavailable）：出现就说明有人开始在前端算。
#   · 各档的取值必须与服务端的 Mode 枚举逐字对应，否则界面会把一个新取值
#     显示成「—」，而人不会去看它是不是新加的档。
#   · 同一套断言也要罩住**表单预览**（composables/credentialPreview.js）：
#     它离判据字段最近（roleArn 就在同一个组件里），最容易被写成「顺手推断一下」。
credential_util = read(os.path.join(CONSOLE_DIR, "src/utils/credentialSource.js"))
credential_java = read(os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-storage/src/main/java/io/github/melin/"
          "lakehouse/rest/service/CatalogCredentialSource.java"))
credential_detail = read(os.path.join(CONSOLE_DIR, "src/views/CatalogDetailView.vue"))

credential_modes = ("VENDED", "STATIC", "LOCAL", "LEGACY_ENV", "INVALID", "DISABLED", "SUSPENDED")
missing_in_java = [mode for mode in credential_modes
                   if not re.search(rf"^\s*{mode},?\s*$", credential_java, re.M)]
missing_in_js = [mode for mode in credential_modes if f"{mode}: {{" not in credential_util]
check("控制台的七档与后端 CatalogCredentialSource.Mode 一一对应",
      not missing_in_java and not missing_in_js,
      "Java 侧缺：{}；JS 侧缺：{}".format(missing_in_java or "无", missing_in_js or "无"))

# 注释里解释判据（「服务端用 catalog 的 roleArn 现签」）是应该留的——那句话本身
# 就是给人看的说明。要拦的是**读取**这些字段去算，因此剥掉注释后只找属性访问。
credential_util_code = re.sub(r"/\*[\s\S]*?\*/", "", credential_util)
credential_util_code = re.sub(r"//.*", "", credential_util_code)
check("凭据来源只在服务端判定（翻译层不读 roleArn / stsUnavailable / providers）",
      not re.search(r"\.(roleArn|stsUnavailable|providers)\b", credential_util_code),
      "utils/credentialSource.js 里出现了判据字段的读取：说明前端开始自己算来源，"
      "那份逻辑会与 DefaultStorageCredentialManager 漂移")

check("列表页与详情页共用同一份翻译，且列表页的失败不影响表格",
      "credentialSourceCell" in read(CATALOGS_VIEW)
      and "indexCredentialSources" in read(CATALOGS_VIEW)
      and "credentialSourceCell" in credential_detail
      and "credentialSourceError" in read(CATALOGS_VIEW),
      "两个页面各写一份标签/颜色就会「列表说转发、详情说签发」；"
      "判定接口失败时也不该把 catalog 列表带下水")

# 表单里的预览（`composables/credentialPreview.js`）是同一件事的第三个落点。
# 它的诱惑比前两个大：表单里正好有 roleArn / stsUnavailable / 各家那套静态凭据
# （accessKeyId、clientId、serviceAccountJson）这几项，
# 「顺手 if 一下就推断出档位」看起来比发一次请求便宜——而那正是漂移的起点。
# 因此这里对它用与翻译层同一套反向断言：只许发请求，不许读判据、不许自带档位取值。
credential_preview_js = read(os.path.join(CONSOLE_DIR, "src/composables/credentialPreview.js"))
credential_preview_code = re.sub(r"/\*[\s\S]*?\*/", "", credential_preview_js)
credential_preview_code = re.sub(r"//.*", "", credential_preview_code)
check("表单预览只发请求，不自己推断档位（不读判据字段、不出现档位字面量）",
      not re.search(r"\.(roleArn|stsUnavailable|providers)\b", credential_preview_code)
      and not re.search(r"['\"](VENDED|STATIC|LOCAL|LEGACY_ENV|INVALID|DISABLED)['\"]",
                        credential_preview_code),
      "composables/credentialPreview.js 里出现了判据或档位字面量：预览会与列表页各算一遍，"
      "而两处算出来的档位一旦不同，用户会以为自己填错了")

# E11 / E12：**方式表**（`utils/storageAuthMethods.js`）是这一轮新加的辅助模块。
# 它回答「这张卡片能不能选」，而「凭据来源是哪一档」必须由服务端算——
# 档位字面量与判据字段（roleArn / stsUnavailable / providers）一旦出现在这里，
# 就说明有人开始在浏览器里重算一遍，而两份算法迟早不一致（漂移的表现是
# 「界面说在签发、实际在转发」，只在出事那天被发现）。
#
# 注意与上面那条的区别：`utils/credentialSource.js` **必须**含六个档位取值
# （它是翻译表，键就是 wire 上的 mode）；被禁止的是**判据**与**第二份判定**。
auth_methods_js = read(os.path.join(CONSOLE_DIR, "src/utils/storageAuthMethods.js"))
auth_methods_code = re.sub(r"/\*[\s\S]*?\*/", "", auth_methods_js)
auth_methods_code = re.sub(r"//.*", "", auth_methods_code)
check("方式表里不出现档位字面量（档位只由服务端判定）",
      not re.search(r"['\"](VENDED|STATIC|LOCAL|LEGACY_ENV|INVALID|DISABLED)['\"]", auth_methods_code),
      "utils/storageAuthMethods.js 出现了档位取值：方式卡片开始自己报「来源」，"
      "而它与 CatalogCredentialSource 是两份判定")

# `inferMethod` 是这一层唯一允许读字段值的地方：它反推的是「用户现在选的是哪张卡片」，
# 一个纯界面状态（编辑一个配了 roleArn 的 catalog 时卡片要亮在 IAM 角色上）。
# 与「凭据来源是哪一档」是两件事——后者由服务端算，前者连档位的词都不碰。
# 因此先把这个函数的实现切掉，再对剩下的部分断言。
auth_no_infer = re.sub(r"export function inferMethod[\s\S]*?\n\}", "", auth_methods_code)
check("方式表不读判据字段（roleArn / stsUnavailable / providers 只由服务端读）",
      not re.search(r"\.(roleArn|stsUnavailable|providers)\b", auth_no_infer),
      "utils/storageAuthMethods.js 读到了判据字段：可用性只该看服务端下发的 provider 名单，"
      "而「来源是哪一档」完全不该在这一层出现")

# E13：v3 删掉的三种方式（环境身份 / 托管标识 / 应用默认凭据）不得留在界面文案里。
# 按模板属性与字符串匹配，且先剥注释——注释里解释「为什么删掉它们」是应该留的。
form_views = [read(STORAGE_CONFIG_FIELDS), read(os.path.join(
    CONSOLE_DIR, "src/views/CatalogFormView.vue")),
    read(os.path.join(CONSOLE_DIR, "src/utils/storageAuthMethods.js"))]
removed_words = ("环境身份", "托管标识", "应用默认凭据")
found_words = []
for path, text in zip(("components/StorageConfigFields.vue",
                       "views/CatalogFormView.vue",
                       "utils/storageAuthMethods.js"), form_views):
    code = re.sub(r"<!--[\s\S]*?-->", "", text)
    code = re.sub(r"/\*[\s\S]*?\*/", "", code)
    code = re.sub(r"//.*", "", code)
    for word in removed_words:
        if word in code:
            found_words.append(f"{path}: {word}")
check("界面源码里没有「环境身份 / 托管标识 / 应用默认凭据」三种被删掉的方式",
      not found_words,
      "\n".join(found_words) + "\n它们不能预览也不能确定性地下发（catalog 必须能预览），"
      "留着会让用户以为有这条路；注释里解释为什么删是允许的")

check("表单预览的输入是提交体（modelValue），不是表单内部状态",
      "useCredentialPreview(() => props.modelValue)" in read(STORAGE_CONFIG_FIELDS)
      and 'v-if="credentialPreview"' in read(STORAGE_CONFIG_FIELDS),
      "预览要么没接上，要么拿 form 当输入：form 里有 removeCredentials 这类不提交的字段，"
      "预览出来的结论会与真正保存的那份配置不符")

# ------------------------------------------------------------------ 25. 登出

print()
print("25. 登出（SSO 会话要一起结束：只在 IdP 发过票时跳，且必须在清令牌之前算地址）")

OIDC_API = os.path.join(CONSOLE_DIR, "src/api/oidc.js")
AUTH_STORE = os.path.join(CONSOLE_DIR, "src/store/auth.js")
CONSOLE_LAYOUT = os.path.join(CONSOLE_DIR, "src/layouts/ConsoleLayout.vue")
SETTINGS_VIEW = os.path.join(CONSOLE_DIR, "src/views/SettingsView.vue")

oidc_api = read(OIDC_API)
auth_store = read(AUTH_STORE)

# 「退出登录」这条链路上有三个判据，每一个判错都不报错：
#   1. 该不该去 IdP —— 只该在「这张票是 IdP 发的」时候去。放开成无条件跳，
#      用口令登录的人会被送到一个与他无关的 IdP 页面上，而本机令牌已经清掉了；
#   2. 什么算地址 —— 只能来自服务端下发的 endSessionEndpoint。issuer + "/logout"
#      在 Keycloak 上碰巧对，在 Auth0 / Azure 上是另一个路径，拼错就是 404 页面，
#      而那时用户已经没有本机令牌可以回去；
#   3. 什么时候算 —— 必须在清令牌**之前**，因为要读令牌本身（id_token_hint）
#      与它的来源。顺序反了就永远算不出地址，现象是「登出又退回只清本机」，同样不报错。
check("跳转只在「这张票是 IdP 发的」时成立",
      "source !== 'oidc'" in oidc_api,
      "判据没了 → 用口令或静态令牌登录的人也会被送到 IdP：本机令牌已清，人却停在一个"
      "与他无关的登录页上")

check("登出地址取自服务端下发的 endSessionEndpoint，不由 issuer 拼",
      "oidc?.endSessionEndpoint" in oidc_api,
      "地址只来自发现文档：issuer + 某条路径在 Keycloak / Auth0 / Azure 上各不相同，"
      "拼错的表现是 IdP 上一个 404，而那时本机令牌已经清掉了")

# 只在 logout() 的函数体里比先后：整个文件里第一处 credentials.saveToken('')
# 在别的路径上（adopt 失败时不写盘），拿它当基准会得出相反的结论。
logout_body = auth_store.split("async function logout(", 1)[-1]
check("登出地址在清令牌之前算（顺序反了就永远算不出）",
      0 <= logout_body.find("logoutRedirectUrl(state.oidc")
      < logout_body.find("credentials.saveToken('')"),
      "store/auth.js 的 logout() 里 logoutRedirectUrl(...) 必须出现在 saveToken('') 之前："
      "它要读令牌本身（id_token_hint）与来源（这张票是不是 IdP 发的）")

check("两个登出入口都是整页跳转（不是路由跳转）",
      "window.location.assign(redirectUrl)" in read(CONSOLE_LAYOUT)
      and "window.location.assign(redirectUrl)" in read(SETTINGS_VIEW),
      "登出目标是另一个域，vue-router 跳不过去；顶栏与设置页任一入口漏掉，"
      "从那个入口登出的 SSO 会话就结束不了")

# ------------------------------------------------------------------ 26. 引擎接入片段

print()
print("26. 引擎接入片段（可复制那几行里的续期契约）")

# 这一组罩的是 `utils/engineSnippet.js`——**复制出去的东西**。它错了控制台不会报任何错：
# 片段照常显示、照常复制成功，只是粘进引擎之后行为不对，而且往往要跑满一个令牌 TTL
# （默认一小时）才现形。六个检查点各对应一类静默错法：
#
#   1. `token.provider` 默认必须是 `bear`。写成 `oauth2` 而 classpath 上没有本工程的
#      provider jar 时，Paimon 在建 catalog 那一刻就失败，报的是「找不到 factory」。
#   2. Iceberg 两面的 `scope` 必须与服务端 `ClientCredentialsService.SCOPE_ALL` **逐字**
#      相同。这里直接读 Java 常量，不抄第二个副本——抄了就会漂，而漂的表现是
#      「配置永远 400 invalid_scope」，且发生在第一次刷新之后。
#   3. `RENEWAL` 必须分控制面 / 数据面两列。合成一列时「数据票能续」会被读成
#      「主体令牌也能续」，而后者才是长作业真正挂掉的那一条。
#   4. `oauth2.credential` 只能作为注释出现，不能是一行可粘贴的配置。
#   5. 片段里不得出现真实密钥，只有占位符（`<主体令牌>` / `<AK>`）。
#   6. 详情页真的把续期开关接上了，且只为 Paimon 面显示。
snippet_source = read(os.path.join(CONSOLE_DIR, "src/utils/engineSnippet.js"))

# --- 26.1 Paimon 的 token.provider 默认仍是 bear ---------------------------
# 「默认关」是这个开关的全部安全性所在：默认开会让所有还没有 provider jar 的部署
# 在建 catalog 时直接失败。因此这里钉的是「默认值」而不是「有没有 oauth2 这个选项」。
check("Paimon 两面的 token.provider 默认仍是 bear（oauth2 只在显式要求续期时出现）",
      snippet_source.count("{ key: 'token.provider', value: renewable ? 'oauth2' : 'bear' }") == 2,
      "两处（Spark / Flink）都该是 `renewable ? 'oauth2' : 'bear'`")

# --- 26.2 scope 字面量与 Java 常量逐字一致 ---------------------------------
SCOPE_SOURCE = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/"
          "io/github/melin/lakehouse/rest/service/ClientCredentialsService.java")
scope_java = re.search(r'SCOPE_ALL\s*=\s*"([^"]+)"', read(SCOPE_SOURCE))
expected_scope = scope_java.group(1) if scope_java else "<找不到 SCOPE_ALL>"

check(f"服务端 SCOPE_ALL 仍是 {expected_scope}（片段与它的字面量由此对齐）",
      scope_java is not None and ":" in expected_scope,
      "没在 ClientCredentialsService 里读到 SCOPE_ALL")

# 片段里出现的每一个 PRINCIPAL_ROLE:* 字面量都必须等于那个常量：
# 反例是「某处写 PRINCIPAL_ROLE:all 或 PRINCIPAL_ROLE:READ_ONLY」，编译与测试都发现不了
snippet_scopes = set(re.findall(r"PRINCIPAL_ROLE:[A-Za-z_]+", snippet_source))
check(f"片段里的 PRINCIPAL_ROLE:* 只有服务端那一个取值（{expected_scope}）",
      snippet_scopes == {expected_scope},
      f"片段里出现了 {sorted(snippet_scopes)}")

# 两面都要带上它：Iceberg 客户端默认发 `catalog`，缺这一行会等到第一次刷新才报错
scope_occurrences = snippet_source.count("'PRINCIPAL_ROLE:ALL'")
check("Iceberg 两面各有一行 scope（Spark 带前缀、Flink 不带）",
      scope_occurrences >= 2,
      f"只出现 {scope_occurrences} 处")

# --- 26.3 续期能力分两列 ---------------------------------------------------
# 用计数而不是解析对象：这个文件是纯函数模块，`control:` / `data:` 各三次
# （Paimon / Iceberg / Lance），少一次就说明某一面被漏掉了
check("RENEWAL 的三面各有 control 与 data 两列",
      snippet_source.count("\n    control: {") == 3 and snippet_source.count("\n    data: {") == 3,
      f"control {snippet_source.count(chr(10) + '    control: {')} 处、"
      f"data {snippet_source.count(chr(10) + '    data: {')} 处")

# --- 26.4 兜底凭据只以注释形式出现 -----------------------------------------
# `oauth2.credential` 里放的是长期密钥。把它作为可粘贴的配置行放进片段，
# 等于鼓励人把它贴进 --conf（进程列表可见）。允许被提及，不允许成为一行配置
pair_credential = re.search(r"\{ key: 'oauth2\.credential'", snippet_source)
check("oauth2.credential 只出现在注释里，不是可粘贴的配置行",
      pair_credential is None and "oauth2.credential=<clientId>:<clientSecret>" in snippet_source,
      "它要么成了 pair（会被当配置复制出去），要么连注释都没有（读者不知道有这个键）")

# --- 26.5 占位符而不是真实值 -----------------------------------------------
check("手动密钥仍是占位符（<AK> / <SK>）",
      "'<AK>'" in snippet_source and "'<SK>'" in snippet_source,
      "manualSecrets 里的值被换成了看起来像真密钥的东西")

# --- 26.6 详情页把开关接上了 -----------------------------------------------
form_view = read(os.path.join(CONSOLE_DIR, "src/views/CatalogFormView.vue"))
check("CatalogFormView 把 renewable 传给了片段生成器，且开关只为 Paimon 面显示",
      "renewable: renewSwitchable.value && renewToken.value" in form_view
      and "renewSwitchable" in form_view,
      "页面没接上开关，或开关对所有格式都显示（Iceberg 本来就会续，摆开关会误导）")

# ------------------------------------------------------------------ 27. SSO 身份页

print()
print("27. SSO 身份接入与主体供给（受控更新、探活五步、危险的两次确认）")

#   1. 只允许在线修改 OIDC 开关和登录范围，并要求提交版本。
#   2. **必须与服务端同一份的清单**（探活步骤名、判定四档、诊断分类）——对着
#      Java 源与 JS 源各解析一遍再比，而不是写死字面量；
#   3. **两个不可逆动作的确认**（危险映射、空组同步）——断言那个判据来自
#      服务端信号而不是前端自己猜。

SSO_DIAG_SOURCE = os.path.join(CONSOLE_DIR, "src/utils/ssoDiagnostics.js")
IDENTITY_VIEW = os.path.join(CONSOLE_DIR, "src/views/IdentityProviderView.vue")
GROUP_MAPPINGS_VIEW = os.path.join(CONSOLE_DIR, "src/views/GroupMappingsView.vue")
IDENTITY_AUDIT_VIEW = os.path.join(CONSOLE_DIR, "src/views/IdentityAuditView.vue")
AUTH_CALLBACK_VIEW = os.path.join(CONSOLE_DIR, "src/views/AuthCallbackView.vue")
LOGIN_VIEW = os.path.join(CONSOLE_DIR, "src/views/LoginView.vue")
PRINCIPALS_VIEW = os.path.join(CONSOLE_DIR, "src/views/PrincipalsView.vue")
IDENTITY_SERVICE = os.path.join(SERVER_JAVA, "service/IdentityProviderService.java")

sso_diag_source = read(SSO_DIAG_SOURCE)
identity_view = read(IDENTITY_VIEW)
group_mappings_view = read(GROUP_MAPPINGS_VIEW)
identity_audit_view = read(IDENTITY_AUDIT_VIEW)
auth_callback_view = read(AUTH_CALLBACK_VIEW)
login_view = read(LOGIN_VIEW)
principals_view = read(PRINCIPALS_VIEW)
identity_service_source = read(IDENTITY_SERVICE)

# --- 27.1 三条路由都进侧边菜单 ---------------------------------------------
# 不进菜单的身份页等于不存在：管理员要在「OIDC 配置」里查一次登录为什么失败，
# 得先知道有个地址能打开它。下钻页（表详情那类）才不进菜单。
sso_route_views = {
    "/identity": "IdentityProviderView",
    "/group-mappings": "GroupMappingsView",
    "/identity-audit": "IdentityAuditView",
}
missing_route = [path for path, view in sso_route_views.items()
                 if f"path: '{path}'" not in router_source or view not in router_source]
check("三条身份路由都登记并指向对应页面", not missing_route,
      f"router/index.js 缺 {missing_route}")


def route_block(path):
    """取路由声明里某一条的片段（到下一个 `},` 为止）。"""
    start = router_source.index(f"path: '{path}'")
    return router_source[start:router_source.index("},", start)]


unlisted = [path for path in sso_route_views if "nav: true" not in route_block(path)]
check("三条身份路由都进侧边菜单（meta.nav 为真）", not unlisted,
      f"这些路由没有 nav: true，侧边栏里看不到：{unlisted}")

# --- 27.2 在线设置只提交启停、登录范围和并发版本 ---
check("OIDC 设置包含版本和登录范围，不开放信任配置编辑",
      "updateIdentityProvider(body)" in identity_view
      and "revision: config.value.revision" in identity_view
      and not re.search(r'v-model="[^"]*(issuer|clientId|principalClaim|groupClaim)', identity_view),
      "检查 OIDC 设置提交内容和信任配置的只读约束")

# --- 27.3 同一条约束在端点层也成立 -----------------------------------------
# 只有登录开关和范围允许在线写入。
identity_endpoint_prefix = "/api/management/v1/identity-provider"
ALLOWED_IDENTITY_ENDPOINTS = {
    ("GET", identity_endpoint_prefix),
    ("PUT", identity_endpoint_prefix),
    ("GET", identity_endpoint_prefix + "/claim-samples"),
    ("POST", identity_endpoint_prefix + "/probe"),
}
identity_writes = sorted(f"{method} {path}" for (method, path) in endpoints.values()
                         if path.startswith(identity_endpoint_prefix)
                         and (method, path) not in ALLOWED_IDENTITY_ENDPOINTS)
check("OIDC 限定配置写入口与诊断端点", ("PUT", identity_endpoint_prefix) in endpoints.values() and not identity_writes,
      f"多出了这些端点：{identity_writes}")

# --- 27.4 探活五步与服务端逐字对应 -----------------------------------------
# 前端给步骤起了中文名（`discovery` → 「发现文档」）。服务端改名而前端没跟上时，
# 那一行会显示成 wire 原文 `provisioning`——不报错，只是看着像没翻译完；
# 反过来前端多写一步，那个步骤永远不会出现，看起来像「这一步总能过」。
server_steps = set(re.findall(r'new IdentityProviderProbeStep\("([a-z]+)"', identity_service_source))
step_block_match = re.search(r"const STEP_LABELS = \{(.*?)\n\}", identity_view, re.S)
ui_steps = (set(re.findall(r"^\s{2}([a-z]+):", step_block_match.group(1), re.M))
            if step_block_match else set())
check(f"探活步骤的标签覆盖服务端全部 {len(server_steps)} 个步骤",
      bool(server_steps) and ui_steps == server_steps,
      f"服务端 {sorted(server_steps)}，前端 {sorted(ui_steps)}")

# --- 27.5 判定四档 ---------------------------------------------------------
# 少一档的表现：那个取值落到 `verdictLabel` 的兜底分支，界面上出现英文 `SKIPPED`。
# 它不是错误，只是「跳过」这一档在最需要解释的时候（IdP 连不上）露出了原文。
server_verdicts = set(re.findall(r'"(OK|WARN|FAIL|SKIPPED)"', identity_service_source))
verdict_block_match = re.search(r"const VERDICT_LABELS = \{\s*(.*?)\}", identity_view)
ui_verdicts = (set(re.findall(r"([A-Z]+):", verdict_block_match.group(1)))
               if verdict_block_match else set())
check("探活判定四档与页面的中文标签一一对应",
      server_verdicts == {"OK", "WARN", "FAIL", "SKIPPED"} and ui_verdicts == server_verdicts,
      f"服务端 {sorted(server_verdicts)}，前端 {sorted(ui_verdicts)}")

# --- 27.6 claim 样例标明是进程内的 -----------------------------------------
# 样例存在 JVM 内存里，多副本各记各的。不写这一句，运维会把「这台是空的」
# 读成「没人用 SSO 登录过」，然后去查错方向。
check("claim 样例页说明了「存在本进程内存、多副本各记各的」",
      "processLocal" in identity_view and "本进程内存" in identity_view
      and "多副本" in identity_view,
      "页面上没有进程内提示；多副本下「样例为空」会被误读成「没人登录过」")

# --- 27.7 危险映射的二次确认来自服务端信号 ---------------------------------
# 判据要读「这个角色是不是 service-admins 所持有的那一批」，那要查授权关系，
# 前端拿不到。前端自己写一份名单，必然与服务端漂移，而漂移的方向是**少确认**
# 一次——那就等于没有确认。
check("组映射把「映射到管理员角色」的确认建立在服务端的 confirmAdminMapping 上",
      "confirmAdminMapping" in group_mappings_view and "confirmDanger" in group_mappings_view,
      "页面要么没做二次确认，要么自己在 JS 里判断哪个角色算管理员")

# --- 27.8 空组同步：两种后果都要写明，回执要区分「跳过」与「没变化」--------
# 服务端不保存「上次登录时在哪些组」，所以这个动作的入参只能由人给。而「留空」的
# 后果**取决于 sync-mode**：`ON_LOGIN`（默认）下刻意一个都不删、只补默认角色；
# `STRICT` 下才是按「不在任何组」重算。前端拿不到那个判据（要读部署配置），
# 所以这里断言的不是某句文案，而是三件更难糊弄的事：
#   ① 空输入仍要走一次确认（不许静默提交）；
#   ② 文案把两种模式都点到（只写一种就是**说错**，不是说得不全）；
#   ③ 回执认 `skippedReason`（否则「服务端刻意没做」会被说成「跑完了没变化」）。
check("主体页的「按组同步」把空组的两种后果都写明，且按 skippedReason 区分回执",
      "confirmDanger" in principals_view and "function parseGroups" in principals_view
      and "ON_LOGIN" in principals_view and "STRICT" in principals_view
      and "skippedReason" in principals_view,
      "缺其中之一：要么空组会静默提交，要么只写了一种模式的后果（默认模式恰好是"
      "「一个都不删」，写反了会让人以为撤权成功了），要么把「刻意跳过」说成「没有变化」")

# --- 27.9 主体清单：来源过滤下推 + OIDC 主体不给凭据动作 --------------------
# 本地筛只筛得到当页：「筛 OIDC 得到 0 条」会被读成「没人用 SSO」，而他们在第 3 页。
# 而 OIDC 主体本来就没有 clientId 与密钥，给它「轮换」「重置」只会生成一份没人用的凭据。
check("主体清单的来源过滤下推服务端（不全量拉到前端再筛）",
      "source: sourceFilter.value" in principals_view,
      "listPrincipals 没带上 source 参数；本地筛出来的空页会被读成「没有这类主体」")
check("OIDC 主体不显示「轮换 / 重置凭据」两个动作",
      "row.source !== 'OIDC'" in principals_view,
      "IdP 来的主体没有 clientId 与密钥，这两个动作对它没有意义")

# --- 27.9.x 主体列表与新建表单都暴露邮箱字段 --------------------------------
# 主体创建时要能带上 email：列表该有一列「邮箱」，新建表单该有一个 email 输入，
# 且提交的载荷要把邮箱带上去（与后端 Principal.email 字段对齐）。
check("主体列表展示邮箱列、新建表单含邮箱输入，且提交载荷带 email",
      "邮箱" in principals_view and "createDialog.email" in principals_view
      and "email: email || null" in principals_view,
      "新增的 Principal.email 字段没有在前端落地：列表看不到、新建填不进、或提交没带上")

# --- 27.10 登录页与回调页都把失败交给同一张诊断卡 --------------------------
# 两处各写一份提示文案，同一个原因会有两种说法；而失败信息绝大多数时候是给
# 「找管理员的人」看的，说法不一致意味着他照着做会做错。
check("登录页与回调页都用同一个诊断组件（而不是各自写文案）",
      "SsoDiagnosis" in login_view and "SsoDiagnosis" in auth_callback_view
      and 'diagnoseSsoError' in login_view and 'diagnoseSsoError' in auth_callback_view,
      "有一处还在自己拼提示语；同一个原因会在两个页面里说法不同")

# --- 27.11 诊断分类表自洽 --------------------------------------------------
# 规则指向一个不存在的分类时，`diagnoseSsoError` 会在 `SSO_DIAGNOSIS[resolved]`
# 上取到 undefined，然后 `{...undefined}` 得到一张**只有 raw 的卡**——页面不报错，
# 只是结论、为什么、下一步三行全是空白。这类自洽性只能在这里查。
diag_keys = set(re.findall(r"^  ([a-z_]+): \{", sso_diag_source, re.M))
rule_codes = set(re.findall(r"\{ code: '([a-z_]+)'", sso_diag_source))
diag_tones = set(re.findall(r"tone: '([a-z]+)'", sso_diag_source))
check("诊断分类表自洽（规则都有对应分类、语气只有两档、unknown 兜底在）",
      bool(rule_codes) and rule_codes <= diag_keys
      and diag_tones == {"blocked", "retry"} and "unknown" in diag_keys,
      f"规则 {sorted(rule_codes - diag_keys)} 找不到分类；语气 {sorted(diag_tones)}；"
      f"unknown {'在' if 'unknown' in diag_keys else '不在'}")

# --- 27.12 身份审计页把范围映射成服务端过滤参数 ----------------------------
# 与前一组「类别筛选走服务端参数」同源：本地筛只筛得到当页，而这一页的用法是
# 「查一次登录为什么失败」——筛不到就等于那次登录没发生过。
check("身份审计页把四个范围映射成 category/type 下推服务端",
      "category: 'PRINCIPAL'" in identity_audit_view and "type:" in identity_audit_view
      and "listEvents" in identity_audit_view,
      "范围没有下推成查询参数；本地筛出来的空页会被读成「没有这类事件」")

# ------------------------------------------------------------------ 28. Maven 接线

print()
print("28. Maven 接线（`mvn package` 会自己构建前端）")

# 这一组把「前端由 Maven 构建」从一句文档变成机械可查的事实。它要挡的失败模式很特别：
# 删掉一条 execution、把 phase 改错、或者把 node 版本调到 vite 不认的区间，
# **都不会有任何报错**——`mvn package` 照样成功，只是 jar 里没有 /console（或在
# 干净环境里 npm run build 中途失败）。这类「构建链静默降级」正是静态校验该管的。
#
# 只断言「接线形状」，不重跑构建：本脚本的定位是不构建前端、不启动服务端（见头部说明）。
SERVER_POM = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-server/pom.xml")
PARENT_POM = os.path.join(ROOT, "lakehouse-rest-spring-parent/pom.xml")

server_pom = read(SERVER_POM)
parent_pom = read(PARENT_POM)

# --- 28.1 pluginManagement 里钉了版本，且版本是常量不是字面量 ---------------
# 版本写在父 POM 的 pluginManagement、server 模块只引 artifactId：这样「插件哪个版本」
# 只有一个家。若有人把 version 直接写进 server 模块，父 POM 的那条就成了摆设。
check("父 POM 钉了 frontend-maven-plugin 的版本（server 模块不写 version）",
      "frontend-maven-plugin" in parent_pom
      and re.search(r"<artifactId>frontend-maven-plugin</artifactId>\s*\n\s*<version>",
                    parent_pom) is not None
      and re.search(r"<artifactId>frontend-maven-plugin</artifactId>\s*\n\s*<version>",
                    server_pom) is None,
      "版本应在 lakehouse-rest-spring-parent/pom.xml 的 pluginManagement 里；"
      "server 模块只写 artifactId")

# --- 28.2 server 模块真的声明了插件 ------------------------------------------
check("server 模块声明了 frontend-maven-plugin 并引用 node.version",
      "frontend-maven-plugin" in server_pom and "${node.version}" in server_pom,
      "server POM 没有接线前端构建，`mvn package` 不会构建前端")

# --- 28.3 三条 execution 都在、id 与 goal 对得上 ------------------------------
# id 是给人看的（日志里 `frontend:npm (npm-ci)`），goal 才是机械语义。
# 两个 npm goal 靠 id 区分（一个装依赖、一个构建），id 被改掉会让日志读起来错位。
executions = {
    "install-node-and-npm": "install-node-and-npm",
    "npm-ci": "npm",
    "npm-build": "npm",
}
missing = []
for exec_id, goal in executions.items():
    # 每个 <execution> 块里应当同时出现该 id 与对应 goal，且在 generate-resources 阶段
    block = re.search(
        r"<execution>\s*<id>%s</id>(.*?)</execution>" % re.escape(exec_id),
        server_pom, re.S)
    if not block:
        missing.append(f"缺 execution {exec_id}")
        continue
    body = block.group(1)
    if f"<goal>{goal}</goal>" not in body:
        missing.append(f"{exec_id} 的 goal 不是 {goal}")
    if "<phase>generate-resources</phase>" not in body:
        missing.append(f"{exec_id} 不在 generate-resources 阶段")
check("三条 execution（装 node / npm ci / npm run build）都在 generate-resources 阶段",
      not missing,
      "\n".join(missing))

# --- 28.4 绑在 generate-resources 是「先清、再生成、后复制」的前提 -------------
# 单独断言一次阶段值，因为它错了不会报错、只会让 jar 里装着上一轮的页面。
# 更晚的阶段（prepare-package 之类）会让 process-resources 先复制、前端后构建。
check("前端构建的阶段早于 process-resources（先清 → 再生成 → 后复制）",
      "<phase>generate-resources</phase>" in server_pom,
      "三条 execution 应绑 generate-resources；绑到更晚的阶段会让 resources 复制到上一轮的产物")

# --- 28.5 npm 构建用的是 run build，且 npm ci 带 no-audit/no-fund -----------
check("npm 的两条命令是 `ci`（按 lock 还原）与 `run build`（vite 构建）",
      re.search(r"<arguments>\s*ci\s+--no-audit\s+--no-fund\s*</arguments>", server_pom)
      is not None
      and re.search(r"<arguments>\s*run build\s*</arguments>", server_pom) is not None,
      "args 应分别是 `ci --no-audit --no-fund` 与 `run build`")

# --- 28.6 逃生开关 frontend.skip 存在，且默认 false --------------------------
# 默认必须是「构建」：本工程的核心决策是「打包出来能用」不该取决于人记不记得跑脚本。
# 若哪天有人把默认翻成 true，jar 又会静默缺 /console——那正是这次接线要消灭的状态。
skip_default = re.search(
    r"<frontend\.skip>\s*([^<]*?)\s*</frontend\.skip>", parent_pom)
check("frontend.skip 逃生开关存在且默认 false（默认构建）",
      skip_default is not None and skip_default.group(1) == "false"
      and "${frontend.skip}" in server_pom,
      f"frontend.skip 默认值是 "
      f"{skip_default.group(1) if skip_default else '未找到'}；应为 false，"
      "且 server 模块的 <skip> 要引用它")

# --- 28.7 node 版本满足 vite 的 engines，且带 v 前缀 -------------------------
# 两条都是踩过的坑：
#   - 不带 v 前缀时，插件用 `^v(\d+)\..*$` 解析版本，匹配不到 → 在 Apple Silicon 上
#     判定成 x64 → 去下不存在的 darwin-x64 构件 → 404（看起来像网络问题）；
#   - 版本低于 vite 的 engines 下限时，npm run build 当场报错。
node_decl = re.search(r"<node\.version>\s*([^<]*?)\s*</node\.version>", parent_pom)
node_value = node_decl.group(1) if node_decl else ""
node_ok = re.fullmatch(r"v(\d+)\.(\d+)\.(\d+)", node_value) is not None
if node_ok:
    major, minor = int(node_value[1:].split(".")[0]), int(node_value[1:].split(".")[1])
    # vite 的 engines 当前是 `^20.19.0 || >=22.12.0`
    node_ok = (major == 20 and minor >= 19) or (major >= 22 and minor >= 12) or major > 22
check("node.version 带 v 前缀且满足 vite 的 engines（^20.19.0 || >=22.12.0）",
      node_ok,
      f"当前 {node_value or '未声明'}：带 v 前缀（插件按 ^v\\d+ 解析）且"
      "不低于 vite 要求的 20.19 / 22.12")

# --- 28.8 outDir 仍指向服务端静态资源目录 -----------------------------------
# 这是前后端「一次构建产出两半」的接缝：outDir 一旦改回 dist/，Maven 复制到的
# src/main/resources/static/console 就是空的——jar 里没有 /console，且不报错。
vite_source = read(VITE_CONFIG)
out_dir_match = re.search(r"outDir:\s*'([^']+)'", vite_source)
expected_out = os.path.relpath(CONSOLE_ASSETS, CONSOLE_DIR)
check("前端 outDir 仍指向服务端静态资源目录（Maven 复制到的那处）",
      out_dir_match is not None and out_dir_match.group(1) == expected_out,
      f"vite.config.js 的 outDir 是 "
      f"{out_dir_match.group(1) if out_dir_match else '未找到'}，应为 {expected_out}")

# --- 28.9 workingDirectory 指向前端工程 --------------------------------------
check("插件的 workingDirectory 指向前端工程目录",
      "../../lakehouse-rest-console" in server_pom,
      "workingDirectory 应从 server 模块回到仓库根再进 lakehouse-rest-console"
      "（参考配置的 ../web-console 是平级布局，本仓是嵌套布局）")

# ------------------------------------------------------------------ 29. 敏感数据屏

print()
print("29. 敏感数据（分类分级屏 + 表详情的「敏感数据」页签）")

# 这一组的起因与前几组同源：敏感数据这套东西的错法**全都不报错**，只把话说错。
#
#   · 表详情页的逐列状态若以标签为骨架（而不是以 schema 为骨架），
#     **没被识别出来的列会从页面上消失**——读的人看到的是「全部分类完了」，
#     而事实是「大部分没扫过」（设计稿 §13 的「覆盖率是分母问题」）；
#   · 分级若按 `ordinal()` 或字符串比大小，`IMPORTANT` / `CORE` 声明序排在 L1 之后，
#     「表级最高级别」会显示成 L1——两档最严的人工认定被算成最低；
#   · 归属来源若不分优先级，一列同时有人工与自动标签时被读成「自动」，
#     「人工覆盖过」这件事从结论里消失；
#   · `protected` 若把「有标签」也算进去，界面上一句「机密列都已受保护」
#     就把「只是打了标、策略还没接」说成了安全（标签驱动脱敏属 P3）。
#
# 纯函数那一半放在 `tools/sensitivity-tests/`（`npm test` 跑），这里只钉**接线**：
# 三个页面挂了没、深链接认得这个页签没、按格式选路由选对没、以及两份词表
# （级别序数 / 来源优先级）与服务端 Java 是否逐字一致——这些抄错了都不会编译报错。

SENS_UTIL = os.path.join(CONSOLE_DIR, "src/utils/sensitivityTable.js")
SENS_PANEL = os.path.join(CONSOLE_DIR, "src/components/TableSensitivityPanel.vue")
SENS_FINDINGS_VIEW = os.path.join(CONSOLE_DIR, "src/views/SensitivityFindingsView.vue")
SENS_TAGS_VIEW = os.path.join(CONSOLE_DIR, "src/views/SensitivityTagsView.vue")
SENS_TESTS_DIR = os.path.join(CONSOLE_DIR, "tools/sensitivity-tests")
# 这份词表在 `lakehouse-rest-scan-kernel` 里（P4 第二批把它从 core 的 support/ 搬了过去）：
# 内核要同时编进服务端与 Spark 作业两个依赖世界，因此不能留在 core（core 带 Spring）。
# 从仓库根拼而不是从 CORE_JAVA 上跳：内核的**目录**在 spring-parent 下、**父 POM** 是根，
# 靠 `dirname` 数层级容易数错一层。
SCAN_KERNEL_JAVA = os.path.join(
    ROOT, "lakehouse-rest-spring-parent/lakehouse-rest-scan-kernel/src/main/java/io/github/melin/lakehouse/rest/scan")
SENS_ENUMS = os.path.join(SCAN_KERNEL_JAVA, "SensitivityEnums.java")
COLUMN_TAG_SERVICE = os.path.join(SERVER_JAVA, "service/ColumnTagService.java")

sensitivity_util = read(SENS_UTIL)
sensitivity_panel = read(SENS_PANEL)
sens_findings_view = read(SENS_FINDINGS_VIEW)
sens_tags_view = read(SENS_TAGS_VIEW)
sens_enums = read(SENS_ENUMS)
column_tag_service = read(COLUMN_TAG_SERVICE)

# --- 29.1 六条路由都在，三个进菜单、三个是下钻页 ----------------------------
# 后三条不进菜单是刻意的（与 `/catalogs/:catalogName` 同一取舍）：它们是总览的
# 下钻目标，单独列在菜单里会变成「打开就是空表单 / 空列表」的入口。
sens_routes = {
    "/sensitivity": ("sensitivityOverview", True),
    "/sensitivity/tags": ("sensitivityTags", True),
    "/sensitivity/types": ("sensitivityTypes", True),
    "/sensitivity/scan": ("sensitivityScan", False),
    "/sensitivity/findings": ("sensitivityFindings", False),
    "/sensitivity/schedules": ("sensitivitySchedules", False),
}
missing_sens = [path for path, (_, _) in sens_routes.items()
                if f"path: '{path}'" not in router_source]
wrong_view = [f"{path}→{view}" for path, (view, _) in sens_routes.items()
              if view not in router_source]
check("六条敏感数据路由都登记并指向对应页面", not missing_sens and not wrong_view,
      f"缺路由 {missing_sens}；缺组件名 {wrong_view}")

# 菜单可见性单独断言一次：下钻页多一个「nav: true」不会报错，只会让侧边栏多出
# 一个点进去不知道该干什么的条目。
sens_nav_mismatch = [path for path, (_, nav) in sens_routes.items()
                     if ("nav: true" in route_block(path)) != nav]
check("菜单可见性与设计一致（总览 / 标签 / 类型进菜单，三个下钻页不进）",
      not sens_nav_mismatch,
      f"菜单可见性不符：{sens_nav_mismatch}")

# --- 29.2 两个表详情页都挂了「敏感数据」，且挂的是同一块面板 ---------------
# 另写一个面板等于两套渲染规则：同一列在 Paimon 表与 Iceberg 表上会显示得不一样，
# 而「为什么不一样」需要读两个组件才解释得清（与数据预览那条判据同一取舍）。
tab_declared = {}
panel_mounted = {}
for label, view_source in (("TableView", table_view), ("IcebergTableView", ice_source)):
    tab_declared[label] = bool(re.search(r'label="敏感数据"\s+name="sensitivity"', view_source))
    panel_mounted[label] = "TableSensitivityPanel" in view_source
check("两个表详情页都声明了「敏感数据」页签并挂同一块面板",
      all(tab_declared.values()) and all(panel_mounted.values()),
      f"页签 {tab_declared}；面板 {panel_mounted}")

# --- 29.3 两个页签都是「切到即 load」 ---------------------------------------
# 面板切走即销毁、切回是全新实例，因此不能进 `loadedTabs` 的「只拉一次」判定。
# 写错的症状是**切回来一片空白**，且不报任何错（Element Plus 同步抛事件那一坑）。
stale_guard = {}
for label, view_source in (("TableView", table_view), ("IcebergTableView", ice_source)):
    stale_guard[label] = re.search(
        r"if \(name === 'sensitivity'\) \{ loadSensitivity\(\); return \}", view_source) is not None
check("两个页签都走「切到即 load」（不进 loadedTabs 的只拉一次判定）",
      all(stale_guard.values()),
      f"缺少这条分支的页面：{[k for k, v in stale_guard.items() if not v]}"
      "（缺了它切回页签会永远空白，且不报错）")

# --- 29.4 原生 Lance 读最新 manifest，缺少列定义时不显示空的治理面板。
check("Lance 以 manifest 列清单加载敏感数据，Iceberg 复用策略面板",
      'label="敏感数据"' in lance_table_view and '<TableSensitivityPanel' in lance_table_view
      and 'v-if="!governanceColumns.length"' in lance_table_view
      and 'watch(sensitivityPanel, panel => panel?.load())' in lance_table_view
      and '<TablePolicyPanel' in ice_source and ':columns="sensitivityColumns"' in ice_source
      and all('<TableQualityPanel' in view for view in (ice_source, lance_table_view)),
      "检查 Lance 的缺失 schema 提示与按需加载，以及 Iceberg 的策略编辑器")

# --- 29.5 待审队列的「列引用」按 catalog 格式选表详情路由 -------------------
# 一张 Iceberg 表的库表名喂进 Paimon 的详情页只会得到 404，而界面上表现为
# 「这条 finding 的链接坏了」，看不出是路由选错了。格式只存在于 catalog 列表里，
# 因此这一页还必须自己去 loadCatalogs。
route_helper = read(os.path.join(CONSOLE_DIR, "src/utils/catalogFormat.js"))
check("待审队列和策略总览按 catalog 格式选表详情路由，且拿不到格式时不画链接",
      all(name in route_helper for name in ("'table'", "'icebergTable'", "'lanceTable'"))
      and "governanceTableRoute(" in sens_findings_view and "loadCatalogs" in sens_findings_view
      and "governanceTableRoute(" in read(os.path.join(CONSOLE_DIR, "src/views/PoliciesView.vue"))
      and "if (!catalog) return null" in route_helper,
      "检查治理页的三格式路由和缺失目录处理")

# --- 29.6 标签清单屏接住面板按钮带过来的两个参数 ----------------------------
# 表详情页的「手工新增标签」带 `?catalog=` + `?table=` 跳过来。不接的话，
# 全局选中项若已被切到别的 catalog，读的人看到的会是**另一个 catalog 的标签**
# 而以为是这张表的——数字与内容都对，只是不是问的那张表。
check("标签清单屏接住 ?catalog= 与 ?table=（面板跳过来时预填）",
      "useRoute()" in sens_tags_view and "query.catalog" in sens_tags_view
      and "query.table" in sens_tags_view,
      "没有读查询参数：深链接过来会落在全局选中项上，看到的是另一个 catalog 的标签")

# --- 29.7 级别序数与服务端 rank() 逐字一致 ---------------------------------
# 这是本组的核心一条：`IMPORTANT` / `CORE` 的声明序在 L1 之后，但严重度最高。
# 前端抄错（或"顺手"按 ordinal 比）的表现是「表级最高级别 = L1」——最严的两档
# 被算成最低，而页面上没有任何异常。
level_enum = sens_enums.split("public enum SensitivityLevel {")[1].split("public static Optional")[0]
java_level_ranks = {name: int(rank) for name, rank in
                    re.findall(r"^\s*([A-Z]\w*)\((\d+)\)", level_enum, re.M)}
rank_block = sensitivity_util.split("export const LEVEL_RANK = {")[1].split("}")[0]
js_level_ranks = {name: int(rank) for name, rank in
                  re.findall(r"^\s*([A-Z]\w*):\s*(\d+),", rank_block, re.M)}
check("前端 LEVEL_RANK 与 Java SensitivityLevel.rank() 逐字一致",
      java_level_ranks and js_level_ranks == java_level_ranks,
      f"Java {java_level_ranks} vs 前端 {js_level_ranks}"
      "（IMPORTANT/CORE 必须大于 L4——按声明序比会把最严的两档算成最低）")

# --- 29.8 人工两档的名单两侧一致 -------------------------------------------
# 这两档只能人工打，自动识别不产它们。前端若把 L4 也列进来，
# 界面会把「自动命中的最高级」说成「人工认定」。
java_manual_only = sorted(re.findall(r"SensitivityLevel\.([A-Z]\w*)",
                                     sens_enums.split("MANUAL_ONLY_LEVELS =")[1].split(";")[0]))
js_manual_only = sorted(re.findall(
    r"'([A-Z]\w*)'", sensitivity_util.split("MANUAL_ONLY_LEVELS = [")[1].split("]")[0]))
check("人工认定两档的名单与服务端一致（IMPORTANT / CORE）",
      java_manual_only == js_manual_only == ["CORE", "IMPORTANT"],
      f"Java {java_manual_only} vs 前端 {js_manual_only}")

# --- 29.9 归属来源的优先级两侧同序 -----------------------------------------
# 它表达的是**结论的权威性**，不是敏感度：一列同时有人工与自动标签时应当被读成
# 「这列靠人管着」。顺序反了会把「人工覆盖」从统计里抹掉，而覆盖率照样显示。
java_priority = re.findall(r"TagSource\.([A-Z]+)",
                           column_tag_service.split("SOURCE_PRIORITY =")[1].split(";")[0])
js_priority = re.findall(r"'([A-Z]+)'",
                         sensitivity_util.split("SOURCE_PRIORITY = [")[1].split("]")[0])
check("来源优先级与服务端同序（MANUAL > AUTO > INHERITED）",
      java_priority == js_priority == ["MANUAL", "AUTO", "INHERITED"],
      f"Java {java_priority} vs 前端 {js_priority}")

# --- 29.10 「当前脱敏」只认显式策略 ----------------------------------------
# 「有标签」不等于「已脱敏」：标签驱动脱敏（设计稿 §8.1）属 P3，P0/P1 没有
# 标签 → 策略的 resolve 展开。把两者画成同一个徽标的后果是——
# 一行「已保护」的绿标落在一条根本没生效的结论上。
check("protected 只认策略里的显式脱敏与整列不可见",
      re.search(r"protected:\s*Boolean\(maskSql\)\s*\|\|\s*isHidden", sensitivity_util)
      is not None,
      "protected 的判据变了：若把「有标签」也算进去，界面会宣称一条没生效的保护")

check("面板不出现标签 → 脱敏的绑定动作，但文案里写明了这一档缺席（属 P3）",
      # 反向断言必须**排除注释与模板说明**：面板的正文里必然要提到「标签绑定 /
      # resolve 展开」——那正是它说清「这一档今天不存在」的方式（与实体那几条
      # 「删掉某列」的反向断言同源）。因此这里只判**代码形态**（动作会以函数名
      # 出现），并**正向**要求那句说明还在：文案被删掉时，读的人会把
      # 「没有这一档」读成「所有标签都已生效」。
      not re.search(r"\b(bindTag|listBindings|resolveBindings|tagBindings)\b",
                    "\n".join(line for line in sensitivity_panel.split("\n")
                              if not line.strip().startswith(("<!--", "*", "//"))))
      and "属 P3" in sensitivity_panel,
      "面板调用了绑定 / 展开动作，或删掉了「这一档属 P3」的说明文案")

# --- 29.11 三份数据源各取各的，且容错分层 ----------------------------------
# tags 是主干（失败即错误态），另两份（待审条数、这张表的策略）各自容错：
# 一个 KPI 或一条策略读不到，不该把「逐列分类状态」整屏打成错误。
check("面板的三份数据源各取各的（标签是主干，findings 与策略各自容错）",
      "listTags" in sensitivity_panel and "listFindings" in sensitivity_panel
      and "policyApi" in sensitivity_panel
      and sensitivity_panel.count(".catch(() => null)") >= 2,
      "缺少容错分支：策略或待审条数读不到时整屏会变成错误态")

# --- 29.12 调度项屏：CRUD 在，三处口径没被绕过 ------------------------------
# 这一屏此前是「生成一行 curl，拿去写进 Airflow / k8s CronJob」的过渡态。自建调度
# 落地后它变成 CRUD，而**两种形态不能并存**：同一件事有两个入口，语义却不同
# （外部 CronJob 每个副本都会发一次；服务端这边靠租约 + `next_run_at` 的 CAS）。
# 反向断言按 29.10 的口径排除注释行：说明文案里必然要提到「过渡态那个 curl」。
SENS_SCHEDULES_VIEW = os.path.join(CONSOLE_DIR, "src/views/SensitivitySchedulesView.vue")
sens_schedules_view = read(SENS_SCHEDULES_VIEW)
schedule_code = "\n".join(
    line for line in sens_schedules_view.split("\n")
    if not line.strip().startswith(("<!--", "*", "//")))
check("调度项屏走五条 CRUD 端点，不再生成一次性 curl（过渡态作废）",
      all(name in schedule_code for name in ("listSchedules", "createSchedule", "getSchedule",
                                             "updateSchedule", "deleteSchedule"))
      and not re.search(r"\b(curlText|copyCurl|scanMethod)\b", schedule_code),
      "缺少 CRUD 调用，或过渡态那段「可复制的一发」又回来了：两种形态并存时"
      "「谁在触发」会有两个答案")

# `PUT` 是整份替换，缺 `scope` / `mode` 时服务端分别落回 `CATALOG` / `METADATA_ONLY`
# （那两处默认值是为 POST 准备的）。只发 `{enabled}` 会把一条表级采样调度项**悄悄**
# 改成 catalog 级元数据档，还回 200——于是「我停用了一下」顺手改了扫描口径。
check("启停回传整份请求体（只发 enabled 会静默改写范围与模式）",
      re.search(r"updateSchedule\(\s*row\.id,\s*bodyOf\(", schedule_code) is not None,
      "启停没有走 bodyOf(row, …)：缺省字段会被服务端按 CATALOG / METADATA_ONLY 落库")

# 改名服务端 400（历史扫描按 schedule_name 存字符串）。界面不该提供这个入口：
# 一个「点了就报错」的输入框，比一个只读的输入框更让人以为是自己填错了。
check("编辑态的名称只读（服务端不支持改名）",
      re.search(r'v-model="dialog\.name"\s*\n\s*:disabled="dialog\.editing"',
                sens_schedules_view) is not None,
      "名称在编辑态可改：保存会拿到 400，而错误看起来像「这个字段填错了」")

# 验收断言「按 cron 触发一次、只触发一次」只能在扫描历史里被看见，
# 而 `triggerType=SCHEDULE` 单独筛出来的是**所有**调度项的历史。
check("调度历史按 scheduleName 收窄（否则「我配的这条跑了吗」答不出来）",
      "scheduleName: historySchedule.value" in schedule_code,
      "历史列表没有带 scheduleName：点某一条的「历史」看到的会是全部调度项的历史")

# --- 29.12 新增的纯函数用例会被 `npm test` 通配纳入 -------------------------
# `npm test` = `node --test "tools/*-tests/*.test.mjs"`。放错目录的用例
# 会**静默不跑**——测试总数看起来少几个，而没人会为「少跑几个」去查。
sens_test_files = (sorted(f for f in os.listdir(SENS_TESTS_DIR) if f.endswith(".test.mjs"))
                   if os.path.isdir(SENS_TESTS_DIR) else [])
check("敏感数据的纯函数用例放在 tools/sensitivity-tests/ 下（会被 npm test 纳入）",
      bool(sens_test_files),
      "目录不存在或没有 *.test.mjs：`node --test \"tools/*-tests/*.test.mjs\"` 不会跑到它")

# ------------------------------------------------------------------ 30. 文档计数

print()
print("30. 文档计数（文档写的「N 组 M 项」必须与脚本实际一致）")

# 这一组是**元校验**，起因是一次真实的漂移：docs/console.md 写「12 组 37 项」、
# README 写「12 组 38 项」，而脚本实际是 38——两个数字都没人核对，因为脚本此前
# 只打印计数、从不断言它。`AGENTS.md` §6 写着「加校验组要顺手把总数写进文档」，
# 但那是靠人记的约定，而人记不住（这次就没记住）。
#
# 期望值由脚本自身推出，不写死常量：组数＝源码里 `print("<n>. ...")` 的条数，
# 项数＝本次 check() 的总次数（含本组这两条）。于是新增/删除校验项时这里不用改，
# 但**文档必须改**——它正是本组要逼出来的那个动作。
#
# 本组的盲区：拦不住「连本组一起删掉」。这一点没有低成本解法，只能靠 review 时
# 注意到文档里的组数少了一组，所以在这里写明，免得下一个人以为它是全覆盖的。
this_source = read(os.path.abspath(__file__))
actual_groups = len(re.findall(r'^print\("\d+\. ', this_source, re.M))
actual_items = checks + 2  # 本组这两条还没跑，先计入总数


def documented_counts(path):
    """取文档里的「N 组 M 项」；没有这种写法时返回 None。"""
    found = re.search(r"(\d+)\s*组\s*(\d+)\s*项", read(path))
    return (int(found.group(1)), int(found.group(2))) if found else None


for label, doc_path in (("docs/console.md", os.path.join(ROOT, "docs/console.md")),
                        ("README.md", os.path.join(ROOT, "README.md"))):
    documented = documented_counts(doc_path)
    check(f"{label} 的组数与项数（应为 {actual_groups} 组 {actual_items} 项）与实际一致",
          documented == (actual_groups, actual_items),
          f"文档里写的是 {documented[0]} 组 {documented[1]} 项" if documented
          else "文档里找不到「N 组 M 项」这样的写法")

# ------------------------------------------------------------------ 汇总

print()
if problems:
    print(f"校验未通过：{len(problems)} / {checks} 项不一致")
    sys.exit(1)
print(f"全部校验通过：{checks} 项")
