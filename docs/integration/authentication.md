# 主体换票与长作业续期

[接入指南](README.md) · [文档首页](../README.md)

人机登录使用控制台配置，自动化使用经授权的主体。先验证目录访问令牌，再独立检查存储票据。

## 主体换票

在启用认证的环境准备 BASE、CLIENT_ID 和受限文件 CLIENT_SECRET_FILE。文件仅包含该主体密钥，不含尾部换行。示例依赖 curl 与 jq，生产服务使用 HTTPS。在关闭命令跟踪的独立 shell 执行。

~~~bash
set +x
TOKEN=$(curl -fsS "$BASE/api/catalog/v1/oauth/tokens" \
  --data-urlencode grant_type=client_credentials \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "client_secret@$CLIENT_SECRET_FILE" | jq -er '.access_token')
test -n "$TOKEN" && printf 'Authorization: Bearer %s\n' "$TOKEN" | \
  curl -fsS -H @- "$BASE/v1/config?warehouse=paimon_catalog"
~~~

仅对已登记、允许当前主体访问的目录执行。后续[REST 示例](rest-api.md)复用当前 shell 的 TOKEN。结束后执行 `unset TOKEN`。禁止把换票响应写进仓库。

## 长作业

| 客户端 | 需要核对的设置 |
| --- | --- |
| Paimon | bear 原样传递令牌。需要续期时安装 provider，选择 oauth2，配置 oauth2.credential、oauth2.token-endpoint 和 oauth2.refresh-window |
| Iceberg | rest.auth.type=oauth2，按主体配置 token 或 credential，未绑定策略时可用 `scope=PRINCIPAL_ROLE:ALL`。受管客户端首次取票须指定[获准角色](../frs/role-scope.md)，并确认引擎能传递所需参数 |
| Spark 管理扩展 | spark.lakehouse.rest.management.credential、spark.lakehouse.rest.management.token-endpoint、spark.lakehouse.rest.management.refresh-window |
| Lance | header.Authorization 直接传递，应用负责更新身份 |

验证时让测试作业跨越首张令牌的有效期，再访问需要远程请求的表。仅重复读取本地缓存不能证明刷新成功。401 先检查有效期和签名配置，403 再检查授权。更多细节见[控制台与 OAuth](../console-auth.md)、[引擎续期设计](../engine-token-refresh-design.md)。

## 核对依据

规范 · [engine-auth](../../openspec/specs/engine-auth/spec.md)、[identity](../../openspec/specs/identity/spec.md)

实现与测试 · [OAuthTokenController.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/web/OAuthTokenController.java)、[EngineTokenSources.java](../../lakehouse-rest-engine-auth/src/main/java/io/github/melin/lakehouse/rest/engine/auth/EngineTokenSources.java)、[AccessTokenService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/AccessTokenService.java)

[文档索引](README.md) · 下一篇 [REST API 与测试目录登记](rest-api.md)
