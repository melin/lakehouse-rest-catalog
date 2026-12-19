# 预览和数据质量监控

服务端默认关闭指标与告警。下例仅展示需要合入部署环境的设置，令牌和地址从部署环境注入。无需新增数据库表，质量告警使用 V7 投递表。

```yaml
lakehouse:
  rest:
    metrics:
      enabled: true
      token: ${CATALOG_METRICS_TOKEN}
    event:
      outbox-enabled: true
    quality:
      alert:
        url: ${QUALITY_ALERT_URL}
        window-seconds: 300
```

## 抓取与看板

使用应用端口的 GET /actuator/prometheus。只给监控系统配置独立 Bearer 令牌，启用时空令牌会阻止启动。通过 TLS 和网络策略限制抓取来源。不要使用目录用户令牌。关闭时不注册抓取过滤器。本期没有独立管理端口。

```yaml
scrape_configs:
  - job_name: catalog
    scheme: https
    metrics_path: /actuator/prometheus
    authorization:
      credentials_file: /etc/prometheus/secrets/catalog-token
    static_configs:
      - targets: [catalog.example.org]
```

| 指标 | 口径 |
| --- | --- |
| lakehouse_http_seconds | 经过过滤器的请求，按预览、质量及其他操作和成功、拒绝、错误分组。排除抓取自身 |
| lakehouse_repository_seconds | 预览入口按表 ID 查询仓储的耗时，含查无结果 |
| lakehouse_cache_lookups_total | 凭据缓存命中与未命中，过期按未命中计 |
| lakehouse_preview_total | 取得并发槽后的预览读取成功或错误 |
| lakehouse_quality_total | 提交后的质量结果变更，区分 ERROR、FAIL、PASS、NO_DATA。相同回写不重复计数 |

将 [dashboard.json](dashboard.json) 导入使用 Prometheus 默认数据源的 Grafana。将 [alerts.yml](alerts.yml) 加入 Prometheus 的 rule_files。错误率按 HTTP 服务端错误统计。两个告警均使用 5 分钟窗口，连续 2 分钟超阈值触发。耗时桶上界为 0.01、0.05、0.1、1、5 秒及正无穷。修改桶时同步修改延迟规则和测试。

在本目录运行 `promtool test rules alerts-test.yml` 检查触发、恢复和无流量场景。

## 质量告警投递

设置一个 HTTPS 接收地址，HTTP 仅支持本地 127.0.0.1 验收。确保至少一个实例启用 Spring 调度和事件 outbox，集群使用相同的接收地址及窗口。开启 outbox 也会影响已有使用该开关的事件投递。切换接收端之前先核对未投递任务。

执行异常按表产生 EXECUTION_ERROR，执行成功但规则判定失败时按规则产生 RULE_FAILED。通过及无数据不发告警。窗口按运行固定评估时间对齐到 Unix 时间的整数倍，单位为毫秒。基于目录、表、规则、事件类型和窗口起点确定唯一键。请求为 JSON POST，示例如下。

```json
{"catalogId":"c1","tableId":"t1","ruleId":"r1","kind":"RULE_FAILED","windowStart":1800000}
```

接收方按 Idempotency-Key 去重，成功处理返回 2xx。执行异常的 ruleId 为空。请求超时 3 秒。交付语义为至少一次尝试，超时后同键重发。按 lakehouse_side_effect_outbox 中 type 为 QUALITY_ALERT 的记录排查，查看 attempt、next_retry_at、last_error 和 status。重试耗尽为 FAILED，投递成功为 CONFIRMED。已确认记录受原有保留期限制，接收方也需持久化去重键。当前未实现质量恢复通知或多渠道路由。
