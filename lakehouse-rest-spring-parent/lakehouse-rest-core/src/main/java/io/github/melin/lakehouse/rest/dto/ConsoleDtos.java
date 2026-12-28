// SPDX-License-Identifier: Apache-2.0
package io.github.melin.lakehouse.rest.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.melin.lakehouse.rest.dto.StorageDtos.StorageConfigInfo;
import io.github.melin.lakehouse.rest.support.PageMeta;
import java.util.List;
import java.util.Map;

/**
 * 控制台扩展端点（{@code /api/console/v1/**}）的响应与请求模型。
 *
 * <p><b>这些端点不是 Polaris 规格的一部分</b>，是本工程为 Web 控制台加的扩展，
 * 与 {@code OBS} / {@code OSS} 两个扩展存储类型同属一类取舍（见
 * {@code docs/management-api-contract.md}）。目前三类：元数据导出
 * （{@code /meta}，把服务端已经在用的枚举与服务配置导出给前端）、登录
 * （{@code /auth}、{@code /login}、令牌端点）、仓库文件浏览
 * （{@code /catalogs/{name}/files}，见 {@link CatalogFileListing}）。
 *
 * <p>为什么不把这些取值直接写死在控制台里：控制台的表单要靠它们渲染下拉框
 * （存储类型、资源类型、可授予的 access），而资源类型与 access 的对应关系由
 * {@link PermissionDtos.Access#allowedFor(PermissionDtos.ResourceType)} 从官方
 * Access/Resource 对照表还原出来——前端复制一份必然漂移，
 * 而且漂移的表现是「提交后才被服务端拒绝」，排查成本高。这里做成一处的导出。
 *
 * <p>元数据端点只暴露枚举取值与服务端自身的配置，不暴露任何主体、catalog 或凭据信息，
 * 因此不做细粒度授权判定（与 {@code /api/management/v1/**} 一样只过认证拦截器）。
 * 文件浏览器读的是 catalog 的仓库目录，比元数据敏感一层，取舍见
 * {@code RestServerProperties.FileBrowser}。
 */
public final class ConsoleDtos {

    private ConsoleDtos() {
    }

    /** {@code GET /api/console/v1/meta} 的响应。 */
    public record ConsoleMeta(Service service, Enums enums) {
    }

    /**
     * 服务端生效的配置摘要。
     *
     * <p>字段名刻意用驼峰而不是配置里的短横线形式：控制台按 JSON 字段取值，
     * 保留短横线会让前端到处写引号取属性。配置项名以注释形式标出，便于运维对照。
     */
    public record Service(
            /** {@code spring.application.name} */
            String name,
            /** 从 jar 清单读取的构建版本；从类目录运行时为 {@code development} */
            String version,
            /** {@code lakehouse.rest.auth.enabled} */
            boolean authEnabled,
            /** {@code lakehouse.rest.authorization.enabled} */
            boolean authorizationEnabled,
            /** 当前登录主体可使用仓库文件浏览。 */
            boolean warehouseFilesAllowed,
            /** {@code lakehouse.rest.credential-manager.type} */
            String credentialManagerType,
            /** {@code lakehouse.rest.file-io.type} */
            String fileIoType,
            /** {@code lakehouse.rest.default-prefix} */
            String defaultPrefix,
            /** {@code lakehouse.rest.default-warehouse} */
            String defaultWarehouse,
            /**
             * {@code lakehouse.rest.default-catalog-format}：本部署建 catalog 时未指定格式
             * 用哪种。下发它是为了让新建表单**预选**这一项——默认值最终由服务端决定，
             * 前端猜一个（例如恒选第一项）在部署改过默认时会与服务端不一致，
             * 表现为「表单里选的是 Paimon，建出来却是 Iceberg」。
             */
            String defaultCatalogFormat,
            /** {@code lakehouse.rest.auto-create-catalog} */
            boolean autoCreateCatalog,
            /** {@code lakehouse.rest.default-page-size} */
            int defaultPageSize,
            /** {@code lakehouse.rest.max-page-size} */
            int maxPageSize,
            /** {@code lakehouse.rest.path-template} */
            String pathTemplate,
            /** {@code lakehouse.rest.storage-credential-cache.max-entries} */
            long storageCredentialCacheMaxEntries,
            /** {@code lakehouse.rest.credential.ttl-seconds} */
            long credentialTtlSeconds) {
    }

    /**
     * 枚举取值与能力开关。
     *
     * <p>{@code storageTypes} 是全部取值，{@code supportedStorageTypes} 是本部署实际可用的子集
     * （由 {@code file-io.type} 决定）。分成两个列表而不是一个带标记的列表：
     * 控制台需要把不可用的取值渲染成禁用项，而不是干脆不显示——
     * 让人看到「有 OBS 这个类型但当前部署没开」，比看不到要好。
     *
     * <p>{@code staticCredentialsEnabled} 同为能力开关：它由
     * {@code lakehouse.rest.storage.credential-secret-key} 是否配置决定，
     * 与 {@code supportedStorageTypes} 正交（存储类型可用，不代表能保存静态凭据）。
     * 放进元数据是为了让控制台**在提交前**就说明「本部署没开这个能力」，
     * 而不是让用户填完 AK/SK 再吃一个 400。
     */
    public record Enums(
            List<String> catalogTypes,
            /**
             * catalog 的**表格式**（{@code PAIMON} / {@code ICEBERG}），与 {@code catalogTypes}
             * 正交：前者是托管模式，这里是协议面。控制台的新建表单据此渲染格式选择，
             * 清单页据此渲染徽标与筛选器。
             */
            List<String> catalogFormats,
            List<String> storageTypes,
            List<String> supportedStorageTypes,
            /** 能否把静态凭据加密落库（{@code lakehouse.rest.storage.credential-secret-key} 已配置）。 */
            boolean staticCredentialsEnabled,
            List<String> credentialManagerTypes,
            List<String> fileIoTypes,
            /**
             * 官方 {@code PermissionResource} 的 8 个资源类型。
             *
             * <p>键名 `grantTypes` 是历史命名（Polaris 时代这里是 catalog / namespace /
             * table / view / policy / semantic-model 六种授权类型的小写值）。
             * 控制台的权限页仍按这个名字读，因此保留键名、只改内容。
             */
            List<String> grantTypes,
            /**
             * 资源类型（{@code grantTypes} 的取值）→ 该层级允许授予的 access。
             *
             * <p>键名同样是历史命名；内容已换成官方 Access/Resource 对照表，
             * 与服务端入参校验用的 {@code Access.allowedFor} 同源。
             */
            Map<String, List<String>> privilegesByGrantType) {
    }

    /**
     * {@code GET /api/console/v1/auth} 的响应：控制台登录页需要知道的一切。
     *
     * <p><b>这个端点不做鉴权</b>，因为它要回答的正是「怎么登录」。把它放在鉴权之后
     * 会形成死循环：登录页要先知道服务端支持哪些认证方式，才谈得上发起登录。
     *
     * <p>它暴露的内容按「对匿名访问者是否敏感」筛过：认证方式本身、令牌端点、
     * OIDC 的公开端点与公开客户端标识——这些在 OIDC 规范里本来就是公开信息
     * （发现文档任何人都能拉）。<b>不含</b>任何 clientSecret、主体清单、
     * catalog 或凭据。携带有效令牌时额外返回「你是谁」，那是给已登录者看自己的。
     *
     * <p><b>控制台为什么不自己判断认证方式。</b>控制台是构建期打包的静态资源，
     * 读不到服务端环境变量；OIDC 的端点又只有服务端能发现（要拉发现文档）。
     * 因此「支持哪些登录方式、端点在哪」只能由服务端在运行时下发。
     * 前端硬编码一份必然漂移，而漂移的表现是「点了登录按钮没反应」。
     *
     * @param authEnabled   服务端是否要求令牌（{@code lakehouse.rest.auth.enabled}），
     *                      也就是<b>数据面</b>（catalog API 与管理 API）是否受保护
     * @param consoleRequired 控制台自身是否要求先登录（{@code lakehouse.rest.auth.console.required}）。
     *                      与 {@code authEnabled} 分开返回，因为控制台需要据此显示一句
     *                      区别很大的话：门禁开着而整体鉴权关着时，数据接口仍然匿名可调，
     *                      这层登录只挡住界面，不是安全边界
     * @param methods       可用的登录方式，取值见 {@link AuthMethod}；顺序即建议的展示顺序。
     *                      <b>只列真的可用的方式</b>：各自按配置判定，关闭或缺配置就不出现。
     *                      因此 {@code consoleRequired=true} 时它仍可能为空——那说明服务端
     *                      要求登录却一个方式都没开，属于配置错误，前端会照实提示
     * @param tokenEndpoint 客户端凭据流程要 POST 的地址（绝对路径，不含主机名）
     * @param oidc          OIDC 方式可用时的连接参数；不可用时为 {@code null}
     * @param session       当前令牌的状态；未携带令牌或令牌无效时 {@code authenticated=false}
     */
    public record ConsoleAuth(
            boolean authEnabled,
            boolean consoleRequired,
            List<String> methods,
            String tokenEndpoint,
            OidcClientConfig oidc,
            CurrentSession session) {
    }

    /** 登录方式的取值。用字符串而不是 enum：前端按字面量分支，多一个取值不该让旧前端解析失败。 */
    public static final class AuthMethod {

        /**
         * 用户名 + 密码，账号在服务端配置里（{@code lakehouse.rest.auth.console.password}，
         * 默认 {@code admin/admin}）。
         *
         * <p>它排在第一位：不需要运维先去建主体、也不依赖外部身份提供方，
         * 是「装好就能进控制台」的那条路。
         */
        public static final String PASSWORD = "password";

        /** OAuth 2.0 客户端凭据：填主体的 clientId / clientSecret。 */
        public static final String CLIENT_CREDENTIALS = "client-credentials";

        /** OpenID Connect 授权码 + PKCE：跳转到外部身份提供方。 */
        public static final String OIDC = "oidc";

        /**
         * 直接填一个访问令牌。
         *
         * <p>这是给机器与脚本准备的降级入口，不是给人用的正常路径——
         * 要求使用者自己去拿 {@code lakehouse.rest.auth.tokens} 里的值。
         * 它在列表里排最后，正是为了不鼓励这条路。
         *
         * <p><b>只在 {@code lakehouse.rest.auth.tokens} 里登记了令牌时才出现。</b>
         * 它没有独立的 {@code enabled} 开关，「开启」的唯一表现就是配置里有值；
         * 没配就列出来，使用者填什么都会被拒。
         */
        public static final String STATIC_TOKEN = "static-token";

        private AuthMethod() {
        }
    }

    /**
     * {@code POST /api/console/v1/login} 的请求体。
     *
     * <p>用 JSON 而不是表单：这个端点是控制台自己的扩展端点，调用方只有控制台，
     * 不背 OAuth 那套 form-urlencoded 的约定。
     */
    public record PasswordLoginRequest(String username, String password) {
    }

    /**
     * {@code POST /api/console/v1/login} 的成功响应。
     *
     * <p>字段是驼峰（本端点是控制台扩展端点，不是 OAuth 规范端点），
     * 但语义与令牌端点的响应一致：拿到的是一个 Bearer 令牌及其有效期。
     * 另外带上 {@code principal}，让前端在跳转前就能显示「以谁的身份进来了」。
     */
    public record LoginResponse(
            String accessToken,
            String tokenType,
            long expiresInSeconds,
            String principal) {
    }

    /**
     * OIDC 公开客户端参数，全部由服务端从发现文档与配置拼出来。
     *
     * <p>{@code clientSecret} 不在这里，也不该有：控制台用的是公开客户端 + PKCE，
     * 浏览器里放不下秘密——任何放进前端构建产物的密钥都等同于公开。
     */
    public record OidcClientConfig(
            /** 身份提供方的 issuer，用于展示与排查（前端不据此做判断）。 */
            String issuer,
            /** 授权端点：浏览器要跳到这里。 */
            String authorizationEndpoint,
            /** 令牌端点：回调页用授权码换令牌。 */
            String tokenEndpoint,
            String clientId,
            /** 必须在 IdP 侧登记过的回调地址。 */
            String redirectUri,
            /**
             * 登出端点（发现文档的 {@code end_session_endpoint}）。
             *
             * <p>{@code null} 表示 IdP 没提供（OIDC 不强制它存在）。下发而不是让前端
             * 拿 issuer 去拼：那个地址同样来自发现文档，拼错了只会得到一个 404 页面，
             * 而这时用户已经清掉本机令牌了，连「回到控制台」都要自己输地址。
             */
            String endSessionEndpoint,
            /**
             * 登出后回到哪里；{@code null} 表示没配，登出时就停在 IdP 自己的页面上。
             *
             * <p>与 {@code redirectUri} 是两个地址，不能互相顶替：IdP 逐字比对登记值。
             */
            String postLogoutRedirectUri,
            String scope) {
    }

    /**
     * 当前令牌的状态。
     *
     * <p>令牌无效时也给一个对象（而非 {@code null}），这样前端不需要为了读
     * 「是否已登录」而处理两种形状。
     */
    public record CurrentSession(
            boolean authenticated,
            /** 主体名；未认证时为 null。 */
            String principal,
            /** 令牌来源，取值 {@code static-token} / {@code console-access-token} / {@code oidc}。 */
            String source,
            /** 令牌失效时刻（毫秒）；静态令牌没有失效时刻，为 null。 */
            Long expiresAtMillis,
            /** 该主体的凭据是否被标记为待轮换，供控制台提醒。未认证时为 false。 */
            boolean credentialRotationRequired,
            /**
             * 主体的展示名；来自 OIDC 令牌的 display-name-claim，取不到时退回
             * {@code preferred_username}。未认证、或非 OIDC 令牌、或令牌里两者皆无时为 null。
             * 前端优先显示它，没有再退回 {@code principal}（通常是 sub 那串 UUID）。
             */
            String displayName) {
    }

    /**
     * {@code POST /api/catalog/v1/oauth/tokens} 的成功响应。
     *
     * <p>字段名是 RFC 6749 第 5.1 节规定的 snake_case，而不是本工程其余 DTO 的驼峰：
     * 这个端点的客户端不只有本控制台——任何按 OAuth 2.0 写的库、
     * 以及 Polaris 官方的 console 都按规范字段名取值。
     * 在这里「与规范一致」比「与工程内其余 DTO 一致」重要。
     */
    public record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresInSeconds,
            @JsonProperty("scope") String scope,
            /**
             * RFC 8693 §2.2.1 要求的「换出来的是什么类型」。
             *
             * <p>只有令牌交换才会有它；客户端凭据流程的响应里<b>不出现这个键</b>
             * （{@code NON_NULL}）。{@code invalid_request} 这条硬要求来自兼容性：
             * 加一个字段对老客户端是透明的，把字段名改掉或让某个字段时有时无地
             * 变成 {@code null} 则不是——按 RFC 6749 写的库会把它当成未知键忽略，
             * 但返回 {@code "issued_token_type": null} 会让手写解析与日志对比更难读。
             */
            @JsonProperty("issued_token_type")
            @JsonInclude(JsonInclude.Include.NON_NULL) String issuedTokenType) {
    }

    /**
     * OAuth 2.0 错误响应（RFC 6749 第 5.2 节）。
     *
     * <p>同样用规范字段名。{@code error} 是机器读的取值，本端点会用到：
     * {@code invalid_request}（缺参数、请求形状不对）、
     * {@code invalid_scope}（scope 取值不支持）、
     * {@code invalid_client}（凭据不符）、
     * {@code invalid_grant}（令牌交换的 {@code subject_token} 无效或已过期）、
     * {@code unsupported_grant_type}（只支持 {@code client_credentials} 与
     * RFC 8693 的 {@code token-exchange}）、
     * {@code temporarily_unavailable}（失败次数超限）。
     * {@code error_description} 是给人读的一句话。
     */
    public record TokenError(
            @JsonProperty("error") String error,
            @JsonProperty("error_description") String errorDescription) {
    }

    /**
     * {@code GET /api/console/v1/catalogs/{catalogName}/files} 的响应：仓库目录的一层内容。
     *
     * <p><b>这是控制台专属的只读扩展，不是 catalog API 的一部分。</b>Paimon 的 REST
     * 协议只描述「库 / 表 / 视图」这层抽象，没有任何端点是看物理目录的；而排查问题
     * 时的第一个问题偏偏是「表目录里到底有什么」——schema 写没写出去、快照文件在不在、
     * 有没有残留的临时文件。这些信息此前只能登机器或配一套对象存储的控制台才能看到。
     * 归在 {@code /api/console/} 下的理由与 {@code /meta} 相同：管理 API 那个命名空间
     * 要和 Polaris 规格一一对应，往里塞规格外端点会让这条不变量需要额外解释。
     *
     * <p><b>响应里带的是相对仓库根的路径</b>（{@code path} 与每个条目的 {@code path}），
     * 而不是绝对路径：绝对路径由服务端按 catalog 的 {@code warehouse} 拼出来，
     * 控制台只需要把它原样回传就能下钻，不需要知道 scheme 与桶名。仓库根本身不在
     * 这些相对路径里，但会以 {@code warehouse} 字段返回一次，供界面显示「这是哪儿」。
     *
     * @param catalog    catalog 的 prefix
     * @param warehouse  catalog 登记的仓库位置（绝对路径，含 scheme）
     * @param path       本次列出的目录，相对仓库根；仓库根为空串
     * @param prefix     本次应用的名称前缀过滤；没过滤时为空串
     * @param entries    条目，目录在前、同类按名称排序
     * @param total      过滤后该目录下的条目总数；超过 {@code maxEntries} 时大于 {@code entries.size()}
     * @param truncated  条目是否被上限截断（截断了就要在界面上说出来，否则「少了一些文件」
     *                   会被误读成「文件不存在」）
     * @param maxEntries 本部署的条目上限（{@code lakehouse.rest.file-browser.max-entries}）
     */
    public record CatalogFileListing(
            String catalog,
            String warehouse,
            String path,
            String prefix,
            List<CatalogFileEntry> entries,
            int total,
            boolean truncated,
            int maxEntries,
            PageMeta page) {
    }

    /**
     * 一个目录条目。
     *
     * <p>{@code size} 对目录是 0（不是「不知道」）：本地与对象存储的目录项本来就没有
     * 长度语义，而把它算成递归大小会需要遍历整棵子树——那是另一个操作，不该藏在列表里。
     * 界面据此对目录显示 {@code -}。
     *
     * @param name             条目名（不含父路径）
     * @param path             相对仓库根的完整路径，可作为下一次请求的 {@code path}
     * @param directory        是否目录；目录可下钻
     * @param size             文件长度（字节）；目录为 0
     * @param modificationTime 最后修改时间（epoch 毫秒）；取不到时为 0
     */
    public record CatalogFileEntry(
            String name,
            String path,
            boolean directory,
            long size,
            long modificationTime) {
    }

    /**
     * 表目录的文件列表（{@code GET /api/console/v1/tables/{tableId}/files}）。
     *
     * <p>与 {@link CatalogFileListing} 的关系：同一套浏览能力，换一个根——那里以
     * catalog 的 {@code warehouse} 为根看整个仓库，这里以某张表的目录为根，只看
     * 它自己的文件。表详情页因此不需要先算「表路径相对仓库根是哪一段」再调
     * catalog 端点（那要把 warehouse 前缀剥离的活儿摊给浏览器，scheme 大小写、
     * 尾斜杠都是坑）；也不需要开着整个仓库的浏览权限才能看一张表。
     *
     * <p>安全边界随之收紧了一档：{@code path} 相对<b>表目录</b>而不是仓库根，
     * {@code ..} 与绝对路径照样被拒，于是这个端点天生够不到表目录之外的任何位置。
     *
     * @param catalog    表所属 catalog 的 prefix
     * @param database   表所属库的名称
     * @param table      表名
     * @param root       表目录的绝对位置（表元数据里的 {@code path}），供界面显示「这是哪儿」
     * @param path       本次列出的目录，相对表目录；表目录本身为空串
     * @param prefix     本次应用的名称前缀过滤；没过滤时为空串
     * @param entries    条目，形状与 {@link CatalogFileEntry} 完全一致（目录在前、同类按名称排序）
     * @param total      过滤后该目录下的条目总数；超过 {@code maxEntries} 时大于 {@code entries.size()}
     * @param truncated  条目是否被上限截断
     * @param maxEntries 本部署的条目上限（{@code lakehouse.rest.file-browser.max-entries}）
     */
    public record TableFileListing(
            String catalog,
            String database,
            String table,
            String root,
            String path,
            String prefix,
            List<CatalogFileEntry> entries,
            int total,
            boolean truncated,
            int maxEntries,
            PageMeta page) {
    }

    /**
     * {@code GET /api/console/v1/events} 的响应：一页目录事件与下一个游标。
     *
     * <p><b>增量契约</b>（{@code docs/event-framework.md} §4）：客户端保存
     * {@code nextCursor}，下一次带着它来，服务端只回比它新的事件；首次不带
     * {@code since} 时回当前最新的一页——事件页要的是「接下来发生了什么」，
     * 不是回放全部历史。
     */
    /**
     * {@code EventPage}。两种翻法并存：
     *
     * <ul>
     *   <li>{@code nextCursor}——增量流（「接下来发生了什么」），一路向前不回头；</li>
     *   <li>{@code page}——控制台表格的远程分页，按时间倒序的第 N 页，带总数。</li>
     * </ul>
     *
     * <p>互斥：给了 {@code page}/{@code pageSize} 就按页码取（倒序，最新在前），
     * 否则按游标取、{@code page} 为 {@code null}。
     */
    public record EventPage(List<Event> events, long nextCursor, boolean hasMore, PageMeta page) {
    }

    /**
     * 一条目录事件。固定列与 {@code lakehouse_audit_event} 表一致；{@code attributes}
     * 是开放属性（按事件类型不同，见 {@code docs/event-framework.md} §1）。
     */
    public record Event(
            long id,
            String eventId,
            String type,
            /** 事件类别（{@code TABLE} / {@code GRANT} …）：由 type 决定，列表页的类别筛选按它走。 */
            String category,
            String catalog,
            String principal,
            String requestId,
            long occurredAt,
            String targetType,
            String target,
            Map<String, Object> attributes) {
    }

    /**
     * {@code GET /api/console/v1/catalog-credential-sources} 的响应：每个 catalog 的凭据从哪来。
     *
     * <p>为什么单开一个端点而不是塞进 catalog 列表：catalog 列表走的是官方管理 API 的形状
     * （{@code Catalog} 是规格 DTO），往里加本工程的字段就等于改造规格响应；
     * 而这件事又必须**批量**拿——列表页一次要标几十行，逐行请求会变成 N+1。
     *
     * <p>{@code credentialProviders} 一起回：它决定「签发」这一档在本部署是否可用，
     * 详情页要据此解释「填了 roleArn 为什么仍显示不下发」。不带这个信息时，
     * 用户只能靠猜或者去翻服务端配置。
     */
    public record CatalogCredentialSources(List<Entry> sources, List<String> credentialProviders) {

        /**
         * 一个 catalog 的判定结果。
         *
         * @param catalog catalog 名（即 prefix）
         * @param mode    {@code VENDED} / {@code STATIC} / {@code LOCAL} / {@code LEGACY_ENV} /
         *                {@code INVALID} / {@code DISABLED}，
         *                与 {@code CatalogCredentialSource.Mode} 一一对应；
         *                取字符串而不是枚举，是为了让「前端不认识的新取值」降级成一行文字，
                 *                而不是整个响应反序列化失败
         * @param detail  走的是哪条分支（目录密钥 / 临时签发 / 环境回退等），
         *                直接显示在界面上
         */
        public record Entry(String catalog, String mode, String detail) {
        }
    }

    /**
     * {@code POST /api/console/v1/catalog-credential-source} 的响应：**一份还没保存的**
     * 存储配置的凭据来源判定。
     *
     * <p>与 {@link CatalogCredentialSources} 同一套判定、同一个 {@code mode} 词表，
     * 区别只在于输入：那里查的是库里已有的 catalog，这里查的是表单此刻的草稿。
     * 分成两个端点而不是给批量那个加一个「草稿」参数，是因为两者的生命周期与可见性规则
     * 完全不同——草稿还没有 catalog 可言，无从谈「这个主体能不能看见它」。
     *
     * <p>草稿按新配置约束判断，列表还会考虑已有角色的兼容规则。
     *
     * @param mode   {@code VENDED} / {@code STATIC} / {@code LOCAL} / {@code LEGACY_ENV} /
     *               {@code INVALID} / {@code DISABLED}，
     *               与 {@code CatalogCredentialSource.Mode} 一一对应；同样用字符串，
     *               理由同 {@link CatalogCredentialSources.Entry}
     * @param detail 走的是哪条分支，直接显示在表单里
     */
    public record CredentialSourcePreview(String mode, String detail) {
    }

    /**
     * {@code POST /api/console/v1/catalog-storage-probe} 的请求：**保存前**用这份草稿真的敲一次存储。
     *
     * <p><b>为什么值得一个会写东西的端点。</b>三条准入线里前两条（服务端读 / 服务端写）
     * 只有真发一次请求才能回答，而配置错误的现象是「保存成功、建表 500」——
     * 两件事之间隔着一次用户操作和一次引擎重试，几乎不可能靠读配置反推。
     *
     * @param storageConfigInfo 与保存时**同一份**草稿（可以带打码值：给了 {@code catalog}
     *                          就按保存路径的规则与库里那份合并）
     * @param catalog           编辑已有 catalog 时传名字；新建时留空
     * @param warehouse         仓库根。草稿里 {@code allowedLocations} 为空时用它兜底
     * @param checkWrite        是否连写入一起验。默认 {@code false}——写档会在对方的桶里
     *                          真的创建一个 0 字节对象，替用户做这件事不礼貌
     */
    public record StorageProbeRequest(StorageConfigInfo storageConfigInfo,
                                      String catalog,
                                      String warehouse,
                                      boolean checkWrite) {
    }

    /**
     * 自检结果：一次可能的判定 + 逐位置的明细。
     *
     * <p>{@code verdict} 取**最坏**的那个（{@code DENIED} > {@code NOT_FOUND} >
     * {@code UNREACHABLE} > {@code CONFIG_ERROR} > {@code UNSUPPORTED} > {@code OK}）：
     * 多位置时常见的形态是「第一个通、第二个不通」，取平均或取第一个都会把坏消息藏起来。
     *
     * <p><b>{@code CONFIG_ERROR} 与 {@code UNSUPPORTED} 是两件事</b>：前者是我们自己没装配起
     * 凭据（取票 / 解密 / 合并配置失败，**根本没碰到存储**），后者是本部署没有这种 scheme 的
     * FileIO。合成一档时，「编辑态发来一份打码配置」会被报成「这个存储不支持探测」，
     * 而该查的东西完全在另一边。
     *
     * <p>{@code serverWritable} 在没勾写档时是 {@code null} 而不是 {@code false}：
     * 「没验」与「验了不行」差着一整次排查。
     *
     * @param probeKey 写档用的 key（0 字节对象）。删失败时把它回给用户去清，
     *                 静默残留不可接受
     * @param cleanup  写档的对象是否删掉了；没勾写档时为 {@code null}
     * @param hint     一句话说清「下一步该查什么」，不含任何云侧原文
     */
    public record StorageProbeResult(String verdict,
                                     boolean serverReadable,
                                     Boolean serverWritable,
                                     List<StorageProbeCheck> checks,
                                     String probeKey,
                                     Boolean cleanup,
                                     String hint) {
    }

    /**
     * 单个位置的探测结果。
     *
     * @param detail 归类后的说明（{@code HEAD 200} / {@code 403 AccessDenied} …），
     *               **不是**云侧的错误原文：原文常带 endpoint、账号 ID、内网域名
     */
    public record StorageProbeCheck(String location, String verdict, String detail) {
    }
}
