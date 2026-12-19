# Prometheus 与质量告警

[接入指南](README.md) · [文档首页](../README.md)

分别验收服务指标和业务告警。前者由 Prometheus 抓取，后者由目录服务主动向配置的接收端投递。

## 服务指标

按[监控配置](../../deploy/monitoring/README.md)设置 lakehouse.rest.metrics.enabled=true 与独立 token。样例与应用共用端口。设置 BASE 和由秘密管理系统提供的 METRICS_TOKEN，关闭 shell 跟踪。先发起一次业务请求，部分指标只在首次使用后注册。

~~~bash
curl -sS -o /dev/null -w '%{http_code}\n' "$BASE/actuator/prometheus"
printf 'Authorization: Bearer %s\n' "$METRICS_TOKEN" | \
  curl -fsS -H @- "$BASE/actuator/prometheus" | grep '^lakehouse_'
~~~

启用时匿名请求预期 403。授权后核对 HTTP 秒桶、预览结果和缓存计数。检查抓取地址和应用地址是否一致。独立抓取令牌与目录令牌分开管理。

## 看板和规则

将[看板](../../deploy/monitoring/dashboard.json)导入默认数据源为 Prometheus 的 Grafana。将[规则](../../deploy/monitoring/alerts.yml)加入 rule_files。Prometheus 3.5 的本地检查如下。

~~~bash
cd deploy/monitoring
promtool check rules alerts.yml
promtool test rules alerts-test.yml
~~~

出现无数据先检查 target 和时间窗口，确保已有对应业务请求。模拟验证包括持续错误、延时、恢复和零流量。

## 质量 Webhook

另行设置 lakehouse.rest.event.outbox-enabled、lakehouse.rest.quality.alert.url 和窗口秒数。在隔离环境触发一条规则失败，核对接收方 Idempotency-Key 与投递记录。让接收方首次延迟响应，再检查第二次键是否相同。执行异常和规则失败应分开，无数据不发告警。见[本地验收](../frs/p2-preview-monitoring.md)。

## 核对依据

规范 · [metrics](../../openspec/specs/metrics/spec.md)、[data-quality](../../openspec/specs/data-quality/spec.md)

实现与测试 · [MetricsFilter.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/config/MetricsFilter.java)、[CatalogMetrics.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/CatalogMetrics.java)、[QualityWebhook.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/QualityWebhook.java)、[QualityAlertMetricsTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/web/QualityAlertMetricsTests.java)

[文档索引](README.md) · 下一篇 [故障定位与复验](troubleshooting.md)
