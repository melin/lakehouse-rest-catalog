# 行过滤与列脱敏 Specification

## Purpose

约束服务端策略解析和启用扩展的 Spark 查询。引擎实际覆盖范围按连接器验证。分别检查表达式保存、显式规则和标签优先级，以及策略谓词与用户查询条件读取的列值。

## Requirements

### Requirement: 表达式与版本

系统 SHALL 在持久化前校验策略表达式。

#### Scenario: 提交非法表达式

- **WHEN** 提交非法表达式
- **THEN** 拒绝写入且不产生新策略版本。

### Requirement: 标签脱敏决策

系统 SHALL 允许列标签单独触发脱敏，并优先执行显式列规则。

#### Scenario: 同一列命中标签模板和显式脱敏

- **WHEN** 同一列命中标签模板和显式脱敏
- **THEN** 返回显式规则，并在冲突信息中列出被排除的绑定。

#### Scenario: 隐藏列命中标签脱敏

- **WHEN** 隐藏列命中标签脱敏
- **THEN** 列继续隐藏，不添加标签脱敏输出。

### Requirement: Spark 求值顺序

系统 SHALL 用原值计算策略行过滤，用脱敏值计算用户对受保护列的条件。

#### Scenario: 用户过滤一个已脱敏的列

- **WHEN** 用户过滤一个已脱敏的列
- **THEN** 查询按脱敏后的值匹配，策略本身仍可读取该列原值。

### Requirement: 按格式校验策略并跟随表身份

系统 SHALL 在发布策略时识别 Paimon、Iceberg 和原生 Lance 的顶层列及非空约束，并在表跨库改名时迁移策略。

#### Scenario: 用户对 Iceberg required 列或 Lance 非空列配置置空脱敏

- **WHEN** 用户对 Iceberg required 列或 Lance 非空列配置置空脱敏
- **THEN** 拒绝发布，已发布的合法策略在跨库改名后仍可按新名称读取，删除或注销后同名新表不继承该策略。

### Requirement: Spark 目录别名与受保护表取票

系统 SHALL 在受管 Spark 会话中按 Paimon REST 和 Iceberg REST 的 warehouse、Lance REST 的 parent 识别服务端目录，并阻止受保护表的原始凭据下发。

#### Scenario: 同一张表通过两个本地目录名读取

- **WHEN** 普通用户分别通过原名与别名查询受保护表
- **THEN** 两次查询执行相同的行过滤、列脱敏和隐藏列规则，改写目录标识或撤销 SELECT 后的新查询失败。

#### Scenario: 取票成功后管理员发布策略

- **WHEN** 相同身份再次请求该表的存储凭据
- **THEN** Iceberg 委派加载和 Lance 普通描述均不携带凭据，Iceberg 凭据刷新和 Lance 显式取票返回 403。

### Requirement: 策略主体与条件解析

系统 SHALL 根据用户、角色及表达式类型解析有效策略。

#### Scenario: 按用户与角色解析策略并应用不匹配类型的掩码

- **WHEN** 按用户与角色解析策略并应用不匹配类型的掩码
- **THEN** 展开主体条件并核对适用范围，非法表达式或不兼容类型不能放行。

### Requirement: 隐藏列与访问路径

系统 SHALL 在启用策略的 Spark 读取路径上限制隐藏列可见性。

#### Scenario: 启用 Spark 策略后查询含隐藏列的表

- **WHEN** 启用 Spark 策略后查询含隐藏列的表
- **THEN** 普通主体星号投影裁掉隐藏列，豁免主体保留原列。

#### Scenario: 逐连接器对过滤、连接、聚合和视图中的显式隐藏列引用复验

- **WHEN** 逐连接器对过滤、连接、聚合和视图中的显式隐藏列引用复验
- **THEN** 隐藏列不能经受支持的查询路径显式引用。

### Requirement: 标签绑定管理

系统 SHALL 按明确的优先级解析标签与显式掩码。

#### Scenario: 多个范围的标签脱敏规则与显式规则同时命中

- **WHEN** 多个范围的标签脱敏规则与显式规则同时命中
- **THEN** 校验模板，显式规则优先，同类选择更具体范围，删除绑定后按剩余规则解析。

### Requirement: 属性驱动策略分发

系统 SHALL 仅使用服务端主体属性和稳定表 ID 对应的资产要求。影子规则仅参与管理员试算，执行规则拒绝优先，行取交集，隐藏列取并集，冲突无法处理时拒绝。

#### Scenario: 影子试算和撤权

- **WHEN** 管理员对 Paimon 试算后启用两条属性规则，随后移除主体属性
- **THEN** 影子规则不改变预览，未授权试算被拒绝。启用后行过滤取交集且列去重，撤权后拒绝解析。

#### Scenario: 跨格式属性与凭据保护

- **WHEN** Iceberg 或 Lance 表匹配属性限制或缺少必需属性
- **THEN** 预览与引擎返回相同行过滤及隐藏列。冲突或属性缺失时拒绝，受保护表不允许原始取票。

### Requirement: 治理字段身份校验

发布显式策略时系统 SHALL 固定表 ID、引用的顶层字段名、字段 ID、类型及必填属性，解析和预览时以当前结构校验。

#### Scenario: 字段改名和原名复用

- **WHEN** 在受保护列改名后以原名称和类型增加新列
- **THEN** 旧策略的引擎解析和预览必须拒绝，重新发布后仅按新绑定执行，无关加列不改变已绑定列。

#### Scenario: 属性策略字段约束

- **WHEN** ABAC 规则引用行条件列或隐藏列
- **THEN** 必须同时匹配配置的 field-ids 和当前字段，缺失或不符拒绝访问。

#### Scenario: 存量绑定升级

- **WHEN** V19 已有策略升级到 V20
- **THEN** 不得按现名猜测旧 ID，存量未绑定策略需重新发布，重复迁移无副作用。

#### Scenario: 相同基线并发发布

- **WHEN** 两个请求同时创建同表策略，或基于相同版本修改
- **THEN** 系统 SHALL 只接受一个请求，另一请求返回 409，获胜的策略及掩码完整生效，版本只递增一次。

#### Scenario: 并发改列与策略发布

- **WHEN** 并发新增列并发布策略，随后改名与策略更新竞争并复用原列名
- **THEN** 系统 SHALL 保留已提交的列变更，引用旧字段的策略在身份失效时阻断解析，复核并重新发布后才能恢复。

## 依据

- [并发演进与身份隔离验收](../../../docs/frs/schema-concurrency.md)

- [技术文档](../../../docs/row-filter-column-mask-design.md)
- 实现 · [DataPolicyService](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/DataPolicyService.java)、[TagMaskBindingService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TagMaskBindingService.java)、[PolicyInjectionRule](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyInjectionRule.scala)、[TagMaskExpander](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TagMaskExpander.java)
- 回归 · [DataPolicyApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)、[TagMaskBindingApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java)、[PolicySparkTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySparkTests.scala)
- 多格式回归 · [MultiFormatGovernanceTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/MultiFormatGovernanceTests.java)
- 真实表验收 · [MultiFormatPolicyLiveTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)、[验收脚本](../../../scripts/e2e-lance-spark.sh)
- [PolicyHiddenColumnsRule.scala](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyHiddenColumnsRule.scala)
- [P2 第二批复验记录](../../../docs/frs/p2-governance.md)
