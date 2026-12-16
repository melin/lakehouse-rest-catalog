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

## 依据

- [技术文档](../../../docs/row-filter-column-mask-design.md)
- 实现 · [DataPolicyService](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/DataPolicyService.java)、[TagMaskBindingService](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TagMaskBindingService.java)、[PolicyInjectionRule](../../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyInjectionRule.scala)、[TagMaskExpander](../../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/TagMaskExpander.java)
- 回归 · [DataPolicyApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/DataPolicyApiTests.java)、[TagMaskBindingApiTests](../../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/TagMaskBindingApiTests.java)、[PolicySparkTests](../../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/PolicySparkTests.scala)
