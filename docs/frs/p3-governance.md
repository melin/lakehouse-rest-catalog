# 业务语义治理与 MCP

在「业务语义」选择业务域，点击「检索与治理」。已有的定义版本与审批见[业务语义首批说明](p3-business.md)。下述管理 API 均相对于 `/api/management/v1/business-domains`。生产部署应启用认证和授权，使用独立主体。

## 来源运维

V18 保存来源事件。管理者在来源运维输入来源标识，或调用 `GET /{domain}/sources/{source}/status` 查看最近成功代次、同步时间和最近 30 条记录。失败记录区分输入错误、代次冲突、授权拒绝和其他失败，旧片段继续可用。不记录原文和底层异常正文。

来源读者由同步时的 readers 决定。默认延续 V17 直接读取语义。首次添加受限读者时，务必在同步请求中同时提供 initialPermits，例如 `"initialPermits":{"bob":{"expires":1893456000000,"actions":["DRILL"]}}`。新读者与限制同时生效，后续同步重试忽略已有读者的初始化配置。域 MANAGE 可调用 `PUT /{domain}/sources/{source}/permissions/{reader}` 为已有读者设置受限权限。expires 是 Unix 毫秒，到期后全部拒绝。示例只允许统计。

```json
{"expires":1893456000000,"actions":["DRILL"]}
```

- READ_TEXT 允许读全文及在有贡献权限时提升片段。授予全文读取后，调用方能自行保存文本。
- 对 `/{domain}/sources/{source}/inspect/{operation}` 发起 POST，SAMPLE 至多返回三行，DRILL 只返回计数和代次，EXPORT 返回当前全部片段并审计。各项需独立授权。管理者没有默认的原文权限。
- 移除 readers 成员后会清除其受限授权，重新添加时需重新核定原文权限。所有来源响应禁止缓存，表来源每次重查 SELECT。外部文档系统的权限变化需要同步读者清单。

## 检索、引用与反馈

V19 按请求和业务域保存检索记录，按问题保存独立工单。FEEDBACK 用于回传和报告，CONTRIBUTE 用于修订，MANAGE 用于工单管理和健康度。域委派入口支持这些权限。

| 请求 | 说明 |
|---|---|
| POST /analytics/search | 提交 domains、query、offset 和 limit。按已生效定义的名称、别名或稳定标识检索。最多 20 个域，每页 1 到 100 项。可传 eventId 复用同页请求，翻页使用新的标识。 |
| POST /{domain}/answers/{requestId} | 提交 citations 数组和可选 rating。数组成员为本页实际返回的 key、number。空数组表示已回答且未引用。评价可选 POSITIVE、NEUTRAL、NEGATIVE。相同回答重试无增量，冲突回传拒绝。 |
| POST /{domain}/issues | 提交 requestId、ref 和 problem。必须匹配当前主体、应用及返回版本。相同主体、应用、域、版本和规范化问题只建一单。 |
| GET /{domain}/issues | 查看有权管理的工单及处理历史。 |
| POST /{domain}/issues/{ticket} | 提交 step 和 reason。ASSIGN 指派 assignee，LINK 关联同一标识更高的已发布 revision，VERIFY 复验当前生效修订，CLOSE 关闭，REOPEN 重开后重新指派。指派记录责任人，不额外授予权限。 |
| POST /analytics/health | 提交 domains，可选 ref 仅适用于单域。返回搜索、命中、回传、引用、比率及评价分布。 |

一次检索以服务端 requestId 为单位。回传率为已回传命中请求数除以命中请求数，引用率为至少引用一项的请求数除以已回传命中请求数。分母为零返回 null。跨域对每个分子、分母按请求去重，评价按域标识排序取首个非空值。当前按可见的全部历史统计，未实现日汇总、时间窗口对比或外部问答覆盖率。

## MCP 客户端

`POST /api/mcp/ontology` 使用无会话 [Streamable HTTP](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports) 的 JSON 响应模式，协商版本 2025-06-18。支持 initialize、ping、tools/list、tools/call 和通知确认。仅面向服务端客户端，有 Origin 的请求拒绝。暂不提供 SSE、资源协议或 OAuth 客户端注册。

1. 服务端设置 `lakehouse.rest.auth.enabled=true` 和 `lakehouse.rest.authorization.enabled=true`。通过密钥管理注入 `ONTOLOGY_MCP_SECRET`，用 `ONTOLOGY_MCP_APPLICATION` 指定独立应用主体。默认关闭，每个部署当前配置一个应用。
2. 分别给用户和应用授予域及表权限。客户端使用用户 Bearer 令牌，另在 `X-Ontology-Key` 发送应用密钥。请通过 TLS 传输，避免将这两个请求头写入日志。不要把应用密钥放入浏览器。
3. `ontology_list_domains` 返回共同可见域和修订号。用 `ontology_search` 取得已发布定义、链接和请求编号。用 `ontology_get_asset_info` 按 domain、key 查看可见绑定。查询不返回知识来源原文、存储配置或凭据。
4. `ontology_create_page` 接收 domain、revision、key、name 和可选 description，仅创建术语初稿。作者、审批人与发布仍按原管理流程处理。应用不能调用发布工具。
5. `ontology_submit_feedback` 接收 domain、requestId，传 key、number 和 problem 提交工单，或传 citations 和可选 rating 回传引用。两种用途分别调用。

## 本地复验

使用 JDK 17。浏览器和 MCP 测试均启动仅监听本机的独立 H2 实例，令牌每次随机生成。测试依赖安装在临时目录，未引入运行时 Node 依赖。

```bash
bash scripts/test-coordination.sh business
mvn -o -pl :lakehouse-rest-server -am -Dfrontend.skip=true -Dsurefire.failIfNoSpecifiedTests=false -Dtest='BusinessMcpTests,BusinessSemanticTests,BusinessAccessTests,*ArchitectureTests,FlywayBaselineTests,*DdlGeneratorTests,MultiFormatGovernanceTests,DataPolicyApiTests' test
(cd lakehouse-rest-console && npm run build && npm test)
mvn -o -pl :lakehouse-rest-server -am -DskipTests -Dfrontend.skip=true package
deps=$(mktemp -d)
npm install --prefix "$deps" --ignore-scripts playwright-core@1.56.1 @modelcontextprotocol/sdk@1.32.3
export NODE_PATH="$deps/node_modules"
CHROME_BIN=/path/to/chrome bash scripts/test-business-console.sh
bash scripts/test-business-console.sh mcp
```

数据库脚本在 MySQL 8 和 PostgreSQL 16 从 V14 逐步升级到 V19，验证每步重复执行、旧数据保留及新增表写入。授权、工单、统计与并发场景使用 H2 或服务层测试，未做生产负载验收。
