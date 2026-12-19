# 行过滤与列脱敏

[架构指南](README.md) · [文档首页](../README.md)

策略先绑定服务端表身份，再按主体、角色和列生成有效规则。更换 Spark 本地别名不能改变治理对象。

~~~mermaid
flowchart TD
  T[解析真实目录与列] --> P[计算有效策略]
  P --> H[拒绝隐藏列引用]
  H --> R[按原值计算行过滤]
  R --> M[执行列掩码]
  M --> Q[受管 Spark 下用户表达式可见的值]
  P --> V[控制台预览]
  V --> B[检查用户条件和策略依赖]
  B --> O[行过滤、脱敏与输出裁剪]
~~~

## 订单表的两条读取路径

假设分析员只能看所属地区的订单，手机号需要掩码，内部备注整列隐藏。查询仅投影订单号时，读取器仍可能需要地区列。补读值仅用于判定。显式列规则优先于标签脱敏，隐藏列不能因通配符展开重新出现。

受管 Spark 在策略边界内计算原始行条件，用户条件按受保护后的值判断。预览拒绝用隐藏或掩码列做探测条件，历史结构与当前策略无法安全对应时拒绝读取。

## 保护范围

策略发布前校验表达式和列类型。敏感识别建议需要经过治理流程，不能直接等同于已生效策略。生产环境还需限制未接入策略的会话及仓库直接访问。Flink 读写验收不代表具备同一套 Spark 规则注入能力。

参见[策略设计](../row-filter-column-mask-design.md)、[预览验收](../frs/p2-preview-monitoring.md)与[Spark 接入](../integration/spark.md)。

## 服务端属性限制

`lakehouse.rest.abac` 将主体属性与稳定表 ID 的属性要求比较。预览和引擎都以已有表策略和标签掩码为基础，叠加属性限制。多条行条件同时满足才可见，隐藏列覆盖同列掩码，缺少属性或存在无法处理的冲突时拒绝。原始凭据、无范围凭据和文件下载沿用保护表判定。参见[配置与灰度](../frs/p2-governance.md#属性策略)。

## 核对依据

规范 · [data-policy](../../openspec/specs/data-policy/spec.md)、[preview](../../openspec/specs/preview/spec.md)、[sensitive-data](../../openspec/specs/sensitive-data/spec.md)

实现与测试 · [DataPolicyService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/service/DataPolicyService.java)、[PolicyInjectionRule.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyInjectionRule.scala)、[PolicyHiddenColumnsRule.scala](../../lakehouse-rest-spark/shared/src/main/scala/io/github/melin/lakehouse/rest/spark/policy/PolicyHiddenColumnsRule.scala)、[TablePreviewService.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/service/TablePreviewService.java)、[MultiFormatPolicyLiveTests.scala](../../lakehouse-rest-spark/shared/src/test/scala/io/github/melin/lakehouse/rest/spark/MultiFormatPolicyLiveTests.scala)

[文档索引](README.md) · 下一篇 [数据质量运行与写入恢复](data-quality.md)
