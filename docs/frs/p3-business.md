# 业务语义与发布评审

从控制台「治理 → 业务语义」进入。业务域在目录服务中保存定义和版本。Paimon、Iceberg 和 Lance 共用一个工作台，已有 Paimon 语义视图接口保持原样。当前交付包括元数据查询和评审，尚无指标 SQL 生成或计算。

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
- SAVE 创建草稿，修订已有定义时传下一版本号。域内名称和别名保留给原标识。指标支持 COUNT、SUM、AVG、MIN、MAX，除 COUNT 外要求整数、浮点或十进制字段。维度绑定字段。字段类型按治理层类型类别校验。
- SUBMIT 由草稿作者传 key 与当前 number。PUBLISH 和 RETURN 要求独立审批人、当前版本号及非空 reason。ROLLBACK 指定已发布版本，将旧口径恢复为新草稿，重验当前依赖并重新送审。
- start 和 end 为 Unix 毫秒，左闭右开。最早从实际发布时刻生效，后续发布按起点递增，替代无截止版本。显式截止前不允许插入重叠版本。历史查询始终按当前物理权限裁剪。
- 绑定由目录、表、可选字段 ID 组成。每次读取重新检查 SELECT、隐藏和掩码。缺少可靠字段 ID 时禁止按名称推断。已绑定对象消失需要人工修订，无法读取 schema 或未授权的结果直接隐藏。

## 数据与验收

V15 在两个数据库方言新增 lakehouse_business_domain。首版按域在一行中保存授权与版本快照，写入加行锁并检查修订号，读取按请求计算依赖与影响。单域文档上限 60,000 个 UTF-8 字节，包含历史，不自动截断。建议先用于小规模试点。后续扩容需拆分版本存储和索引。没有修改历史 Flyway 脚本。

以 c040340 为基线。JDK 17 定向回归 44 项、控制台测试 165 项、控制台静态检查 266 项通过，Vite 构建成功。迁移测试使用 H2 的两个兼容模式，未在独立 MySQL 或 PostgreSQL 实例执行。三格式表改名和重建复用本地协议测试，字段替换、类型漂移与权限变化另用服务层测试。前端通过构建、工具函数和静态检查，未进行浏览器端到端验收。

```bash
mvn -o -Dfrontend.skip=true -pl :lakehouse-rest-server -am -Dsurefire.failIfNoSpecifiedTests=false -Dtest='*ArchitectureTests,MultiFormatGovernanceTests,DataPolicyApiTests,Business*Tests,FlywayBaselineTests,*DdlGeneratorTests' test
(cd lakehouse-rest-console && npm run build && npm test)
python3 scripts/verify-console.py
python3 scripts/verify-frs.py
OPENSPEC_TELEMETRY=0 openspec validate --specs --strict --no-interactive
```

[需求台账](../../FRS.md) · [逐场景验收](acceptance.md) · [原始计划](backlog-review-plan.md#frs-0147)
