# 业务语义与发布评审

从控制台「治理 → 业务语义」进入。业务域在目录服务中保存定义和版本。Paimon、Iceberg 和 Lance 共用一个工作台，已有 Paimon 语义视图接口保持原样。支付客户数已支持[受治理的指标执行](p3-metric.md)，其他指标仅支持定义与评审。

## 订单域示例

1. 服务管理员创建 `orders` 域并指定负责人。负责人为 Alice 委派 CONTRIBUTE，为 Bob 委派 PUBLISH，为分析师委派 READ。需要管理授权时另授 MANAGE。所有非空委派包含 READ，清空权限可撤销。部署时启用认证和授权，使用独立主体。
2. Alice 建立“成交订单”术语，填写别名、业务规则和依据，送审。Bob 检查口径并填写原因，退回或发布。退回后修订为下一版再送审。发布后分析师可以按名称或别名查找。
3. 先分别发布订单实体和客户实体，在定义内填写目录前缀，读取资产后选择表。关系定义以两个已发布实体的标识为有序依赖，例如 `order, customer`，基数选 MANY_TO_ONE。可选 ONE_TO_ONE。基数由作者声明，服务端不扫描数据证明唯一性。
4. 创建订单金额指标，选择订单表的金额列，粒度填写“每笔订单”，聚合 SUM，时间字段选择支付时间。可选条件 IS_NOT_NULL 仅针对当前列。规则、说明与证据保留为文本，不执行其中的指令。当前没有任意表达式、跨表 SQL 或复杂时间窗口。
5. 在“全部版本与评审”中展开查看变更字段、前一版值、影响对象和审批原因。业务依赖按版本固定，物理血缘按钮单独打开已有血缘面板。原字段改名时按 ID 定位。旧 ID 消失、类型类别不兼容或依赖口径改变时，定义退出生效清单，修订绑定后需重新审批。无权限的资产不展示。

## 管理接口

根路径为 `/api/management/v1/business-domains`。所有写入使用当前认证主体。客户端从最近的域响应取 revision，冲突时重新载入并比较，不自动覆盖。

| 方法与相对路径 | 用途 |
| --- | --- |
| GET 根路径 | 查看当前可见的域、负责人、权限和修订号 |
| POST 根路径 | 创建域，例如 `{"id":"orders","owner":"alice"}` |
| GET /{id}/assets?prefix=demo | 贡献者查询当前可选的表和顶层字段 ID。已发布绑定形成多域归属，服务管理员可查看未归类标记 |
| GET /{id} | 按 query 名称或别名、tableId 或 at 毫秒时间戳检索。未来时间截到现在。返回业务定义、版本、依赖版本 pins、物理来源和影响标识 |
| GET /{id}?history=true | 贡献者或审批人查看可见历史、失效原因范围和字段差异。发布状态与当前生效是两个概念 |
| POST /{id} | 通过 action 区分授权、保存、送审、退回、发布及回滚 |

下面是提交指标草稿的示例。目录和表 ID、字段编号从 assets 返回值取得。域名和定义标识使用小写字母开头的 1 至 64 位标识，允许小写英文、数字、短横线及下划线。

```json
{
  "revision": 8, "action": "SAVE", "key": "paid_amount", "number": 1,
  "definition": {
    "kind": "METRIC", "name": "支付金额", "aliases": ["实付金额"],
    "description": "按支付时间归属", "grain": "每笔订单",
    "binding": {"catalogId":"catalog-id","tableId":"orders-id","fieldId":3},
    "aggregate": "SUM", "timeField": 5, "filter": "IS_NOT_NULL",
    "dependencies": ["order"], "rule": "金额单位为分", "evidence": "财务口径第 3 版"
  }
}
```

- GRANT 传 principal 和 rights，整组替换委派。域权限不会授予 SELECT。平台管理员和负责人拥有全部域权限。
- SAVE 创建草稿，修订已有定义时传下一版本号。域内名称和别名保留给原标识。基础聚合支持 COUNT、SUM、AVG、MIN、MAX，除 COUNT 外要求整数、浮点或十进制字段。支付客户数模板 PAID_CUSTOMERS 要求字符串客户键及支付时间。维度绑定字段。字段类型按治理层类型类别校验。
- SUBMIT 由草稿作者传 key 与当前 number。PUBLISH 和 RETURN 要求独立审批人、当前版本号及非空 reason。ROLLBACK 指定已发布版本，将旧口径恢复为新草稿，重验当前依赖并重新送审。
- start 和 end 为 Unix 毫秒，左闭右开。最早从实际发布时刻生效，后续发布按起点递增，替代无截止版本。显式截止前不允许插入重叠版本。历史查询始终按当前物理权限裁剪。
- 绑定由目录、表、可选字段 ID 组成。每次读取重新检查 SELECT、隐藏和掩码。缺少可靠字段 ID 时禁止按名称推断。已绑定对象消失需要人工修订，无法读取 schema 或未授权的结果直接隐藏。

## 数据与验收

V15 保存域和内联历史。V16 新增 lakehouse_business_version，每次只追加新版本或状态变化。读请求以域修订号为上界，同一版本保留最后状态。旧域首次成功写入时在域行锁内迁移旧快照，与变更一起提交。升级前备份，暂停旧节点写入，全部节点切换新版后再开放写入。拆分后的域文档不兼容旧服务，回退需恢复一致备份。

授权头和每个版本快照分别限制为 60,000 个 UTF-8 字节。历史总量可超过单行限制。读取评审仍需加载域历史，尚未验收大规模查询性能。

## 知识来源

后续扩展见[来源运维、MCP、反馈和健康度](p3-governance.md)。

V17 新增 lakehouse_business_source。接口在业务域根路径下，当前通过管理 API 操作。每个来源的现行片段、读者与历史引用共用 60,000 字节，单行最多 4096 个 Java 字符。只导入明确提交的文本或绑定表的 comment，不抓取 URL，不执行文本。

1. 域 MANAGE 调用 `PUT /orders/sources/guide`，请求示例为 `{"expected":0,"markdown":"支付成功计入成交","readers":["alice"]}`。读取表说明时用 `"table":{"catalogId":"c","tableId":"t"}` 替代 markdown。来源不能更换绑定。更新时提交当前代次和完整读者清单，相同内容与读者不更换代次，清空文本移除所有片段。
2. `GET /orders/sources/guide` 要求域 READ 和来源读者资格。表来源还需实时 SELECT。返回代次、行号、SHA-256、原文及证据状态，权限变化在下次请求生效。Markdown 的授权由域内 readers 控制，无外部文档 ACL 自动同步。
3. 有 CONTRIBUTE 的读者调用 `POST /orders/sources/guide/promotions`，提交域 revision、generation、line、digest、目标 key 和可在域内公开的 name。返回来源、代次、位置、摘要、主体与定义版本。草稿仅自动写入不透明证据编号，审批沿用原流程。重复提交同一片段到同一标识返回已有引用。重新同步改变或移除该行时，来源视图标记 needsReview，正式定义保持原状。

## 复验

- 真实 MySQL 8.0.46、PostgreSQL 16.16 临时容器分别升级 V14 → V15 → V16 → V17。末轮 V15 为 253 / 171 ms，V16 为 155 / 207 ms，计时为 Flyway migrate 调用，空闲小库，不代表生产锁等待。核对 V14 目录记录、V15 域文档、快照唯一性、来源写入和每步重跑。带历史的 V15 文档延迟拆分及超限回滚由 H2 集成测试覆盖。
- Chrome 无头模式使用两个独立浏览器上下文和随机测试令牌，在本地 H2 实例上验证委派、送审、退回、修订、发布、别名查询和历史。别名须等候创建选项后选中。此项不覆盖三格式表绑定 UI。
- JDK 17 定向回归覆盖架构、迁移、DDL、业务定义、知识来源、三格式治理与行列策略。独立数据库测试默认关闭，使用下列 business 模式单独验收。

```bash
mvn -o -Dfrontend.skip=true -pl :lakehouse-rest-server -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest='*ArchitectureTests,MultiFormatGovernanceTests,DataPolicyApiTests,Business*Tests,FlywayBaselineTests,*DdlGeneratorTests' test
bash scripts/test-coordination.sh business
(cd lakehouse-rest-console && npm run build && npm test)
mvn -o -pl :lakehouse-rest-server -am -DskipTests -Dfrontend.skip=true package
# 指向已安装的 playwright-core 1.56.1 所在的 node_modules 和本机 Chrome
NODE_PATH=/path/to/node_modules CHROME_BIN=/path/to/chrome bash scripts/test-business-console.sh
python3 scripts/verify-console.py
python3 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
```

[需求台账](../../FRS.md) · [逐场景验收](acceptance.md) · [原始计划](backlog-review-plan.md#frs-0147)
