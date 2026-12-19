# Lakehouse Catalog 功能需求台账

[待验收复核](#待验收复核) · [正式规格](#正式规格) · [文档补录](#文档补录) · [验收记录](docs/frs/acceptance.md) · [来源与边界](#来源与边界) · [如何跟踪一条需求](#如何跟踪一条需求)

每个 ID 表示一条可独立跟踪的需求。点击需求查看规格或设计来源，点击“核对”查看场景、对应测试和结论。任务数为**已通过场景数/总场景数**，按对应 Requirement 下的 Scenario 计数。尚无正式场景的条目标为 0/0，不代表通过。

可运行 `python3 scripts/verify-frs.py --open` 查看开放项。

## 正式规格

按当前 OpenSpec 登记。待验收表示至少一个场景尚未通过，原因见[待验收复核](#待验收复核)。

| ID | 能力 | 需求与验收场景 | 状态 | 任务数 | 验收证据 |
| --- | --- | --- | --- | ---: | --- |
| FRS-0001 | authorization | [令牌验证](openspec/specs/authorization/spec.md#requirement-令牌验证) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0001) |
| FRS-0002 | authorization | [授权范围](openspec/specs/authorization/spec.md#requirement-授权范围) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0002) |
| FRS-0003 | authorization | [目录接口授权](openspec/specs/authorization/spec.md#requirement-目录接口授权) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0003) |
| FRS-0004 | catalog | [协议与目录匹配](openspec/specs/catalog/spec.md#requirement-协议与目录匹配) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0004) |
| FRS-0005 | catalog | [重命名保留位置](openspec/specs/catalog/spec.md#requirement-重命名保留位置) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0005) |
| FRS-0006 | catalog | [Lance 注册生命周期](openspec/specs/catalog/spec.md#requirement-lance-注册生命周期) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0006) |
| FRS-0007 | credential-vending | [按凭据类型授权](openspec/specs/credential-vending/spec.md#requirement-按凭据类型授权) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0007) |
| FRS-0008 | credential-vending | [缓存隔离与并发](openspec/specs/credential-vending/spec.md#requirement-缓存隔离与并发) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0008) |
| FRS-0009 | credential-vending | [按目录作废](openspec/specs/credential-vending/spec.md#requirement-按目录作废) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0009) |
| FRS-0010 | data-policy | [表达式与版本](openspec/specs/data-policy/spec.md#requirement-表达式与版本) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0010) |
| FRS-0011 | data-policy | [标签脱敏决策](openspec/specs/data-policy/spec.md#requirement-标签脱敏决策) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0011) |
| FRS-0012 | data-policy | [Spark 求值顺序](openspec/specs/data-policy/spec.md#requirement-spark-求值顺序) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0012) |
| FRS-0013 | data-policy | [按格式校验策略并跟随表身份](openspec/specs/data-policy/spec.md#requirement-按格式校验策略并跟随表身份) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0013) |
| FRS-0014 | data-policy | [Spark 目录别名与受保护表取票](openspec/specs/data-policy/spec.md#requirement-spark-目录别名与受保护表取票) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0014) |
| FRS-0015 | data-quality | [规则发布与运行快照](openspec/specs/data-quality/spec.md#requirement-规则发布与运行快照) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0015) |
| FRS-0016 | data-quality | [批次判定](openspec/specs/data-quality/spec.md#requirement-批次判定) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0016) |
| FRS-0017 | data-quality | [运行回写](openspec/specs/data-quality/spec.md#requirement-运行回写) | 待验收 | 1/3 | [核对](docs/frs/acceptance.md#frs-0017) |
| FRS-0018 | data-quality | [自动巡检](openspec/specs/data-quality/spec.md#requirement-自动巡检) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0018) |
| FRS-0019 | data-quality | [多格式质量规则和运行隔离](openspec/specs/data-quality/spec.md#requirement-多格式质量规则和运行隔离) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0019) |
| FRS-0020 | data-quality | [批内唯一性和时效性](openspec/specs/data-quality/spec.md#requirement-批内唯一性和时效性) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0020) |
| FRS-0021 | data-quality | [写入阻断与隔离](openspec/specs/data-quality/spec.md#requirement-写入阻断与隔离) | 待验收 | 2/3 | [核对](docs/frs/acceptance.md#frs-0021) |
| FRS-0022 | data-quality | [三格式表级巡检计划](openspec/specs/data-quality/spec.md#requirement-三格式表级巡检计划) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0022) |
| FRS-0023 | data-quality | [定时巡检](openspec/specs/data-quality/spec.md#requirement-定时巡检) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0023) |
| FRS-0024 | execution-cluster | [配置读写](openspec/specs/execution-cluster/spec.md#requirement-配置读写) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0024) |
| FRS-0025 | execution-cluster | [并发与解析](openspec/specs/execution-cluster/spec.md#requirement-并发与解析) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0025) |
| FRS-0026 | lineage | [上报幂等](openspec/specs/lineage/spec.md#requirement-上报幂等) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0026) |
| FRS-0027 | lineage | [运行快照](openspec/specs/lineage/spec.md#requirement-运行快照) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0027) |
| FRS-0028 | lineage | [来源授权](openspec/specs/lineage/spec.md#requirement-来源授权) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0028) |
| FRS-0029 | sensitive-data | [人工复核](openspec/specs/sensitive-data/spec.md#requirement-人工复核) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0029) |
| FRS-0030 | sensitive-data | [表生命周期](openspec/specs/sensitive-data/spec.md#requirement-表生命周期) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0030) |
| FRS-0031 | sensitive-data | [多格式元数据扫描和标签迁移](openspec/specs/sensitive-data/spec.md#requirement-多格式元数据扫描和标签迁移) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0031) |
| FRS-0032 | table-optimization | [策略解析](openspec/specs/table-optimization/spec.md#requirement-策略解析) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0032) |
| FRS-0033 | table-optimization | [批次重试](openspec/specs/table-optimization/spec.md#requirement-批次重试) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0033) |
| FRS-0034 | table-optimization | [终态保护](openspec/specs/table-optimization/spec.md#requirement-终态保护) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0034) |
| FRS-0035 | catalog-admin | [目录生命周期](openspec/specs/catalog-admin/spec.md#requirement-目录生命周期) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0035) |
| FRS-0036 | catalog-admin | [目录属性与默认值](openspec/specs/catalog-admin/spec.md#requirement-目录属性与默认值) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0036) |
| FRS-0037 | catalog-admin | [主体管理与密钥轮换](openspec/specs/catalog-admin/spec.md#requirement-主体管理与密钥轮换) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0037) |
| FRS-0038 | catalog-admin | [角色装配与授权查询](openspec/specs/catalog-admin/spec.md#requirement-角色装配与授权查询) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0038) |
| FRS-0039 | paimon | [配置发现与数据库管理](openspec/specs/paimon/spec.md#requirement-配置发现与数据库管理) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0039) |
| FRS-0040 | paimon | [表类型与位置](openspec/specs/paimon/spec.md#requirement-表类型与位置) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0040) |
| FRS-0041 | paimon | [表结构与快照提交](openspec/specs/paimon/spec.md#requirement-表结构与快照提交) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0041) |
| FRS-0042 | paimon | [分区与统计](openspec/specs/paimon/spec.md#requirement-分区与统计) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0042) |
| FRS-0043 | paimon | [分支与快照标签](openspec/specs/paimon/spec.md#requirement-分支与快照标签) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0043) |
| FRS-0044 | paimon | [消费者进度](openspec/specs/paimon/spec.md#requirement-消费者进度) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0044) |
| FRS-0045 | paimon | [视图与函数](openspec/specs/paimon/spec.md#requirement-视图与函数) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0045) |
| FRS-0046 | paimon | [实验性语义视图](openspec/specs/paimon/spec.md#requirement-实验性语义视图) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0046) |
| FRS-0047 | materialization | [托管表物化](openspec/specs/materialization/spec.md#requirement-托管表物化) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0047) |
| FRS-0048 | iceberg | [协议发现和命名空间](openspec/specs/iceberg/spec.md#requirement-协议发现和命名空间) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0048) |
| FRS-0049 | iceberg | [表注册与卸载](openspec/specs/iceberg/spec.md#requirement-表注册与卸载) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0049) |
| FRS-0050 | iceberg | [元数据与提交要求](openspec/specs/iceberg/spec.md#requirement-元数据与提交要求) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0050) |
| FRS-0051 | iceberg | [多表事务](openspec/specs/iceberg/spec.md#requirement-多表事务) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0051) |
| FRS-0052 | iceberg | [视图与函数投影](openspec/specs/iceberg/spec.md#requirement-视图与函数投影) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0052) |
| FRS-0053 | iceberg | [分区与统计展示](openspec/specs/iceberg/spec.md#requirement-分区与统计展示) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0053) |
| FRS-0054 | lance | [命名空间与标识符](openspec/specs/lance/spec.md#requirement-命名空间与标识符) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0054) |
| FRS-0055 | lance | [表声明与客户端建表](openspec/specs/lance/spec.md#requirement-表声明与客户端建表) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0055) |
| FRS-0056 | lance | [版本与清单](openspec/specs/lance/spec.md#requirement-版本与清单) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0056) |
| FRS-0057 | lance | [表标签与版本引用](openspec/specs/lance/spec.md#requirement-表标签与版本引用) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0057) |
| FRS-0058 | lance | [协议能力声明](openspec/specs/lance/spec.md#requirement-协议能力声明) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0058) |
| FRS-0062 | identity | [登录与认证开关](openspec/specs/identity/spec.md#requirement-登录与认证开关) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0062) |
| FRS-0063 | identity | [令牌签名与会话限制](openspec/specs/identity/spec.md#requirement-令牌签名与会话限制) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0063) |
| FRS-0064 | identity | [资源继承与管理边界](openspec/specs/identity/spec.md#requirement-资源继承与管理边界) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0064) |
| FRS-0065 | console-auth | [密码与客户端登录](openspec/specs/console-auth/spec.md#requirement-密码与客户端登录) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0065) |
| FRS-0066 | console-auth | [OIDC 授权码登录](openspec/specs/console-auth/spec.md#requirement-oidc-授权码登录) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0066) |
| FRS-0067 | console-auth | [登出和路由守卫](openspec/specs/console-auth/spec.md#requirement-登出和路由守卫) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0067) |
| FRS-0068 | sso | [身份提供方管理](openspec/specs/sso/spec.md#requirement-身份提供方管理) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0068) |
| FRS-0069 | sso | [首次登录与身份绑定](openspec/specs/sso/spec.md#requirement-首次登录与身份绑定) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0069) |
| FRS-0070 | sso | [组到角色同步](openspec/specs/sso/spec.md#requirement-组到角色同步) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0070) |
| FRS-0071 | storage | [允许位置与存储策略](openspec/specs/storage/spec.md#requirement-允许位置与存储策略) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0071) |
| FRS-0072 | storage | [凭据来源识别](openspec/specs/storage/spec.md#requirement-凭据来源识别) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0072) |
| FRS-0073 | storage | [静态凭据管理](openspec/specs/storage/spec.md#requirement-静态凭据管理) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0073) |
| FRS-0074 | storage | [存储认证表单与读写预检](openspec/specs/storage/spec.md#requirement-存储认证表单与读写预检) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0074) |
| FRS-0075 | vending | [存储提供方与降权](openspec/specs/vending/spec.md#requirement-存储提供方与降权) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0075) |
| FRS-0076 | vending | [服务内部取票](openspec/specs/vending/spec.md#requirement-服务内部取票) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0076) |
| FRS-0077 | vending | [引擎取票与刷新](openspec/specs/vending/spec.md#requirement-引擎取票与刷新) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0077) |
| FRS-0078 | vending | [受保护表真实对象存储验收](openspec/specs/vending/spec.md#requirement-受保护表真实对象存储验收) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0078) |
| FRS-0079 | engine-auth | [令牌交换](openspec/specs/engine-auth/spec.md#requirement-令牌交换) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0079) |
| FRS-0080 | engine-auth | [长作业续期](openspec/specs/engine-auth/spec.md#requirement-长作业续期) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0080) |
| FRS-0081 | spark-sql | [主体与角色 DDL](openspec/specs/spark-sql/spec.md#requirement-主体与角色-ddl) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0081) |
| FRS-0082 | spark-sql | [角色和资源 DCL](openspec/specs/spark-sql/spec.md#requirement-角色和资源-dcl) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0082) |
| FRS-0083 | spark-sql | [策略 SQL](openspec/specs/spark-sql/spec.md#requirement-策略-sql) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0083) |
| FRS-0084 | spark-sql | [扩展加载与路由](openspec/specs/spark-sql/spec.md#requirement-扩展加载与路由) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0084) |
| FRS-0085 | spark-connector | [Paimon 实表读写](openspec/specs/spark-connector/spec.md#requirement-paimon-实表读写) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0085) |
| FRS-0086 | spark-connector | [Iceberg 实表读写](openspec/specs/spark-connector/spec.md#requirement-iceberg-实表读写) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0086) |
| FRS-0087 | spark-connector | [Lance 实表读写](openspec/specs/spark-connector/spec.md#requirement-lance-实表读写) | 待验收 | 0/2 | [核对](docs/frs/acceptance.md#frs-0087) |
| FRS-0088 | flink | [Flink 连接 Paimon](openspec/specs/flink/spec.md#requirement-flink-连接-paimon) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0088) |
| FRS-0089 | flink | [Flink 连接 Iceberg](openspec/specs/flink/spec.md#requirement-flink-连接-iceberg) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0089) |
| FRS-0090 | console | [控制台托管与连接自检](openspec/specs/console/spec.md#requirement-控制台托管与连接自检) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0090) |
| FRS-0091 | console | [目录创建与编辑](openspec/specs/console/spec.md#requirement-目录创建与编辑) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0091) |
| FRS-0092 | console | [三格式目录浏览](openspec/specs/console/spec.md#requirement-三格式目录浏览) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0092) |
| FRS-0093 | console | [授权管理与候选对象](openspec/specs/console/spec.md#requirement-授权管理与候选对象) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0093) |
| FRS-0094 | console | [列表自动刷新](openspec/specs/console/spec.md#requirement-列表自动刷新) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0094) |
| FRS-0095 | console-catalog | [目录配置及并发编辑](openspec/specs/console-catalog/spec.md#requirement-目录配置及并发编辑) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0095) |
| FRS-0096 | console-catalog | [只读仓库文件浏览](openspec/specs/console-catalog/spec.md#requirement-只读仓库文件浏览) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0096) |
| FRS-0097 | console-table | [表详情与操作保护](openspec/specs/console-table/spec.md#requirement-表详情与操作保护) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0097) |
| FRS-0098 | console-table | [表文件和数据访问](openspec/specs/console-table/spec.md#requirement-表文件和数据访问) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0098) |
| FRS-0099 | preview | [预览读取器](openspec/specs/preview/spec.md#requirement-预览读取器) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0099) |
| FRS-0100 | preview | [分区过滤与采样](openspec/specs/preview/spec.md#requirement-分区过滤与采样) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0100) |
| FRS-0101 | preview | [游标和读取上限](openspec/specs/preview/spec.md#requirement-游标和读取上限) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0101) |
| FRS-0102 | preview | [预览策略执行](openspec/specs/preview/spec.md#requirement-预览策略执行) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0102) |
| FRS-0103 | data-policy | [策略主体与条件解析](openspec/specs/data-policy/spec.md#requirement-策略主体与条件解析) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0103) |
| FRS-0104 | data-policy | [隐藏列与访问路径](openspec/specs/data-policy/spec.md#requirement-隐藏列与访问路径) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0104) |
| FRS-0105 | data-policy | [标签绑定管理](openspec/specs/data-policy/spec.md#requirement-标签绑定管理) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0105) |
| FRS-0107 | sensitive-data | [探测与分类分级](openspec/specs/sensitive-data/spec.md#requirement-探测与分类分级) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0107) |
| FRS-0108 | sensitive-data | [受限采样](openspec/specs/sensitive-data/spec.md#requirement-受限采样) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0108) |
| FRS-0109 | sensitive-data | [扫描计划和执行路由](openspec/specs/sensitive-data/spec.md#requirement-扫描计划和执行路由) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0109) |
| FRS-0110 | sensitive-data | [扫描回调](openspec/specs/sensitive-data/spec.md#requirement-扫描回调) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0110) |
| FRS-0111 | sensitive-data | [血缘传播与人工优先](openspec/specs/sensitive-data/spec.md#requirement-血缘传播与人工优先) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0111) |
| FRS-0112 | sensitive-data | [分类结果消费](openspec/specs/sensitive-data/spec.md#requirement-分类结果消费) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0112) |
| FRS-0113 | lineage | [Spark 读写关系采集](openspec/specs/lineage/spec.md#requirement-spark-读写关系采集) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0113) |
| FRS-0114 | lineage | [列依赖解析](openspec/specs/lineage/spec.md#requirement-列依赖解析) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0114) |
| FRS-0115 | lineage | [异步上报与故障隔离](openspec/specs/lineage/spec.md#requirement-异步上报与故障隔离) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0115) |
| FRS-0116 | lineage | [上下游图与列可见性](openspec/specs/lineage/spec.md#requirement-上下游图与列可见性) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0116) |
| FRS-0117 | lineage | [历史查询和清理](openspec/specs/lineage/spec.md#requirement-历史查询和清理) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0117) |
| FRS-0122 | data-quality | [完整性与有效性](openspec/specs/data-quality/spec.md#requirement-完整性与有效性) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0122) |
| FRS-0123 | data-quality | [运行申请与单次授权](openspec/specs/data-quality/spec.md#requirement-运行申请与单次授权) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0123) |
| FRS-0124 | data-quality | [逐规则统计与质量结论](openspec/specs/data-quality/spec.md#requirement-逐规则统计与质量结论) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0124) |
| FRS-0125 | data-quality | [批量写入与响应丢失](openspec/specs/data-quality/spec.md#requirement-批量写入与响应丢失) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0125) |
| FRS-0126 | data-quality | [巡检派发与控制台](openspec/specs/data-quality/spec.md#requirement-巡检派发与控制台) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0126) |
| FRS-0130 | execution-cluster | [集群类型与探活](openspec/specs/execution-cluster/spec.md#requirement-集群类型与探活) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0130) |
| FRS-0131 | execution-cluster | [扫描策略与参数控制](openspec/specs/execution-cluster/spec.md#requirement-扫描策略与参数控制) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0131) |
| FRS-0132 | table-optimization | [维护动作与格式适配](openspec/specs/table-optimization/spec.md#requirement-维护动作与格式适配) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0132) |
| FRS-0133 | table-optimization | [手动与定时批次](openspec/specs/table-optimization/spec.md#requirement-手动与定时批次) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0133) |
| FRS-0134 | table-optimization | [优化任务执行](openspec/specs/table-optimization/spec.md#requirement-优化任务执行) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0134) |
| FRS-0135 | table-optimization | [Lance 维护](openspec/specs/table-optimization/spec.md#requirement-lance-维护) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0135) |
| FRS-0136 | coordination | [多实例调度](openspec/specs/coordination/spec.md#requirement-多实例调度) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0136) |
| FRS-0137 | coordination | [租约与失效接管](openspec/specs/coordination/spec.md#requirement-租约与失效接管) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0137) |
| FRS-0138 | coordination | [外部副作用幂等](openspec/specs/coordination/spec.md#requirement-外部副作用幂等) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0138) |
| FRS-0139 | audit | [领域事件与监听](openspec/specs/audit/spec.md#requirement-领域事件与监听) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0139) |
| FRS-0140 | audit | [审计字段及敏感信息](openspec/specs/audit/spec.md#requirement-审计字段及敏感信息) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0140) |
| FRS-0141 | audit | [增量读取和分页](openspec/specs/audit/spec.md#requirement-增量读取和分页) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0141) |
| FRS-0160 | persistence | [实体映射与唯一性](openspec/specs/persistence/spec.md#requirement-实体映射与唯一性) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0160) |
| FRS-0161 | engineering | [模块与架构约束](openspec/specs/engineering/spec.md#requirement-模块与架构约束) | 已完成 | 1/1 | [核对](docs/frs/acceptance.md#frs-0161) |
| FRS-0162 | operations | [JDK 17 与分发包](openspec/specs/operations/spec.md#requirement-jdk-17-与分发包) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0162) |
| FRS-0163 | operations | [数据库初始化与升级](openspec/specs/operations/spec.md#requirement-数据库初始化与升级) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0163) |
| FRS-0164 | operations | [生产配置与运行保护](openspec/specs/operations/spec.md#requirement-生产配置与运行保护) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0164) |
| FRS-0165 | operations | [双架构镜像发布](openspec/specs/operations/spec.md#requirement-双架构镜像发布) | 待验收 | 0/1 | [核对](docs/frs/acceptance.md#frs-0165) |
| FRS-0166 | deployment | [共享仓库持久化](openspec/specs/deployment/spec.md#requirement-共享仓库持久化) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0166) |
| FRS-0167 | deployment | [滚动升级与服务探针](openspec/specs/deployment/spec.md#requirement-滚动升级与服务探针) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0167) |
| FRS-0168 | storage | [读写票据隔离](openspec/specs/storage/spec.md#requirement-读写票据隔离) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0168) |
| FRS-0169 | vending | [云存储兼容矩阵](openspec/specs/vending/spec.md#requirement-云存储兼容矩阵) | 已完成 | 2/2 | [核对](docs/frs/acceptance.md#frs-0169) |
| FRS-0170 | operations | [接口文档与兼容检查](openspec/specs/operations/spec.md#requirement-接口文档与兼容检查) | 待验收 | 1/2 | [核对](docs/frs/acceptance.md#frs-0170) |

## 文档补录

点击标题查看原文，标题后的文字为复核要点。当前仅列待规划目标，确认交付范围后按原编号补充正式场景。

| ID | 能力 | 需求与验收场景 | 状态 | 任务数 | 验收证据 |
| --- | --- | --- | --- | ---: | --- |
| FRS-0059 | lance | [批量创建表版本](docs/lance-rest-catalog-design.md) · 定义批量提交、冲突和重试语义后再启用 BatchCreateTableVersions | 待规划 | 0/0 | — |
| FRS-0060 | generic-table | [通用表注册与格式识别](docs/generic-table-design.md) · 分别定义 Parquet、ORC、Lance、Vortex 的只读范围与注册校验 | 待规划 | 0/0 | — |
| FRS-0061 | generic-table | [通用表引擎与控制台](docs/generic-table-design.md) · 按格式声明 Spark 操作和页面入口，验证注销、审计与数据保留 | 待规划 | 0/0 | — |
| FRS-0106 | data-policy | [属性驱动策略分发](docs/row-filter-column-mask-design.md) · 定义主体与资产属性匹配、冲突和解释能力，区别于已有标签脱敏 | 待规划 | 0/0 | — |
| FRS-0118 | lineage | [视图原始引用](docs/lineage-design.md) · 区分 SQL 引用视图与展开后的底表关系 | 待规划 | 0/0 | — |
| FRS-0119 | lineage | [Flink 血缘采集](docs/lineage-design.md) · 明确定义支持的语句、字段映射和降级边界 | 待规划 | 0/0 | — |
| FRS-0120 | preview | [列投影和历史快照](docs/table-data-preview-design.md) · 宽表仅读所选列，历史快照不能回退到最新数据 | 待规划 | 0/0 | — |
| FRS-0121 | preview | [统计裁剪和超时降级](docs/table-data-preview-design.md) · 核对 Parquet 文件跳过、分区变换和超时截断提示 | 待规划 | 0/0 | — |
| FRS-0127 | data-quality | [扩展规则维度](docs/data-quality-design.md) · 明确一致性、准确性等规则的基准数据和无法判定条件 | 待规划 | 0/0 | — |
| FRS-0128 | data-quality | [流式幂等与自动对账](docs/data-quality-design.md) · 按稳定批次识别重放，缺少提交证据时禁止盲目重写 | 待规划 | 0/0 | — |
| FRS-0129 | data-quality | [质量告警](docs/data-quality-design.md) · 区分执行失败和质量不达标，按表、规则和窗口去重 | 待规划 | 0/0 | — |
| FRS-0142 | metrics | [指标采集与暴露](docs/metrics-design.md) · 按 HTTP、业务、持久化及缓存维度核对 Prometheus 输出与启停 | 待规划 | 0/0 | — |
| FRS-0143 | metrics | [标签基数与运维告警](docs/metrics-design.md) · 验证高基数限制、耗时分桶、看板与告警样例 | 待规划 | 0/0 | — |
| FRS-0144 | semantic-layer | [模型和指标定义](docs/semantic-layer-design.md) · 校验指标、维度、实体、关系、粒度和同名冲突 | 待规划 | 0/0 | — |
| FRS-0145 | semantic-layer | [引用完整性与版本](docs/semantic-layer-design.md) · 检查表列引用、描述变化、依赖失效和并发修订 | 待规划 | 0/0 | — |
| FRS-0146 | semantic-layer | [发现与上下文包](docs/semantic-layer-design.md) · 按当前权限提供模型检索与上下文，过滤隐藏列，禁止把描述视作指令 | 待规划 | 0/0 | — |
| FRS-0147 | ontology | [业务域及委派](docs/unity-ontology-design.md) · 独立管理域权限与物理权限，验证多域资产归属及未归类资产 | 待规划 | 0/0 | — |
| FRS-0148 | ontology | [业务定义和审批](docs/unity-ontology-design.md) · 管理术语、别名、规则、草稿、评审、生效区间及历史版本 | 待规划 | 0/0 | — |
| FRS-0149 | ontology | [三格式资产绑定](docs/unity-ontology-design.md) · 类、属性和关系绑定稳定对象，改名跟随，同名重建失效 | 待规划 | 0/0 | — |
| FRS-0150 | ontology | [知识片段与来源](docs/unity-ontology-design.md) · 按代次同步目录与 Markdown，失败保留有效代次，撤权即时隐藏 | 待规划 | 0/0 | — |
| FRS-0151 | ontology | [知识提升与证据](docs/unity-ontology-design.md) · 片段转草稿保留来源，重新同步不覆盖正式定义 | 待规划 | 0/0 | — |
| FRS-0152 | ontology | [检索与 MCP](docs/unity-ontology-design.md) · 按主体过滤领域、知识和链接，五类工具分别验收，Agent 无发布权限 | 待规划 | 0/0 | — |
| FRS-0153 | ontology | [受治理的指标执行](docs/unity-ontology-design.md) · 用支付客户数样例验证去重、基数、时区、行过滤和只读降级 | 待规划 | 0/0 | — |
| FRS-0154 | ontology | [开放格式与混合检索](docs/unity-ontology-design.md) · 按需核验 RDF、OWL、Ossie、OKF 交换损耗和关键词与向量召回 | 待规划 | 0/0 | — |
| FRS-0155 | ontology-manager | [域工作台与关系浏览](docs/unity-ontology-design.md) · 负责人按域下钻待办，区分物理血缘和业务关系 | 待规划 | 0/0 | — |
| FRS-0156 | ontology-manager | [版本评审与影响分析](docs/unity-ontology-design.md) · 比较过滤、关联、时间和证据差异，展示受影响依赖并支持退回 | 待规划 | 0/0 | — |
| FRS-0157 | ontology-manager | [健康度分析](docs/unity-ontology-design.md) · 分开统计检索、回传、引用和评价，缺失回传显示未知，跨域去重 | 待规划 | 0/0 | — |
| FRS-0158 | ontology-manager | [反馈与建议工单](docs/unity-ontology-design.md) · 引用需匹配请求，问题去重、指派、修订、验证和关闭可追溯 | 待规划 | 0/0 | — |
| FRS-0159 | ontology-manager | [来源运维与受限分析](docs/unity-ontology-design.md) · 监控同步与授权时效，限制样例、统计下钻与导出 | 待规划 | 0/0 | — |
| FRS-0171 | data-quality | [画像与采样](docs/data-quality-design.md) · 限定采样权限、样本留存、覆盖率和结果可见范围 | 待规划 | 0/0 | — |
| FRS-0172 | job-recovery | [Spark 作业故障诊断](docs/README.md) · 仅索引保留目标，原设计稿缺失，补齐故障观测、归因和人工确认边界后再评审 | 待规划 | 0/0 | — |

## 待验收复核

以 [03a95cc](https://github.com/melin/lakehouse-rest-catalog/commit/03a95cc) 的 94 条待验收需求为起点。P0 优先检查身份授权、凭据与对象存储、行列策略，以及预览、血缘、扫描、质量回写和审计中的访问控制。点击编号查看代码、证据边界及下一步。初次复核仅读取代码和既有记录，以下分组保留当时的分类。

本批 94 条中，2 条已有证据通过，7 条存在实现缺口，7 条需确认范围，78 条缺验收证据。FRS-0021 补齐两个场景后仍计入缺验收证据。原有 31 条待规划需求未纳入本次复核。

- **实现缺口**表示至少一项原要求与代码现状不符。已通过的其他场景保留，缺口未解决前不关闭需求。
- **范围待确认**表示原文与当前产品边界不一致，需先明确验收对象，再决定补实现还是补证据。
- **缺验收证据**表示已找到对应实现路径，仍缺完整场景的执行结果。仅有测试源码、构建成功或相邻场景通过，均不作通过结论。
- **已有证据通过**仅使用可追溯到原基线、覆盖场景断言的既有成功报告。

### P0（32 条）

**初次复核的实现缺口（6）**

初次复核发现的六项功能缺口已全部通过对应场景。FRS-0116、FRS-0110、FRS-0037 见[定向回归](docs/frs/acceptance.md#p0-修复回归)。FRS-0068、FRS-0093、FRS-0098 及 V12、V13 升级见[真实环境补验](docs/frs/p0-live-121965a.md)。其余 P0 范围与证据项仍按下列清单跟踪。

- [FRS-0037 主体管理与密钥轮换](docs/frs/acceptance.md#frs-0037)、[FRS-0068 身份提供方管理](docs/frs/acceptance.md#frs-0068)、[FRS-0093 授权管理与候选对象](docs/frs/acceptance.md#frs-0093)、[FRS-0098 表文件和数据访问](docs/frs/acceptance.md#frs-0098)、[FRS-0110 扫描回调](docs/frs/acceptance.md#frs-0110)
- [FRS-0116 上下游图与列可见性](docs/frs/acceptance.md#frs-0116)

**范围已确认并通过（5）**

- [FRS-0096 仓库文件浏览授权](docs/frs/p0-warehouse-credential-acceptance.md#frs-0096)、[FRS-0072 目录凭据来源](docs/frs/p0-warehouse-credential-acceptance.md#frs-0072)、[FRS-0073 静态凭据管理](docs/frs/acceptance.md#frs-0073)、[FRS-0169 云存储兼容矩阵](docs/frs/p0-storage-matrix.md)、[FRS-0077 引擎取票与刷新](docs/frs/p0-credential-refresh.md)

**初次复核缺验收证据（20）**

[首次补验](docs/frs/p0-evidence-ce46f31.md)通过 16 条。[修复回归](docs/frs/p0-evidence-ce46f31.md#修复回归)补齐 FRS-0083、FRS-0164，并验证三种格式的目录别名。P0 共 30 条通过，FRS-0075、FRS-0078 两条等待真实云资源验收。以下保留初次分组。

- [FRS-0002 授权范围](docs/frs/acceptance.md#frs-0002)、[FRS-0014 Spark 目录别名与受保护表取票](docs/frs/acceptance.md#frs-0014)、[FRS-0062 登录与认证开关](docs/frs/acceptance.md#frs-0062)、[FRS-0064 资源继承与管理边界](docs/frs/acceptance.md#frs-0064)、[FRS-0066 OIDC 授权码登录](docs/frs/acceptance.md#frs-0066)
- [FRS-0067 登出和路由守卫](docs/frs/acceptance.md#frs-0067)、[FRS-0074 存储认证表单与读写预检](docs/frs/acceptance.md#frs-0074)、[FRS-0075 存储提供方与降权](docs/frs/acceptance.md#frs-0075)、[FRS-0078 受保护表真实对象存储验收](docs/frs/acceptance.md#frs-0078)、[FRS-0080 长作业续期](docs/frs/acceptance.md#frs-0080)
- [FRS-0081 主体与角色 DDL](docs/frs/acceptance.md#frs-0081)、[FRS-0082 角色和资源 DCL](docs/frs/acceptance.md#frs-0082)、[FRS-0083 策略 SQL](docs/frs/acceptance.md#frs-0083)、[FRS-0104 隐藏列与访问路径](docs/frs/acceptance.md#frs-0104)、[FRS-0108 受限采样](docs/frs/acceptance.md#frs-0108)
- [FRS-0112 分类结果消费](docs/frs/acceptance.md#frs-0112)、[FRS-0123 运行申请与单次授权](docs/frs/acceptance.md#frs-0123)、[FRS-0140 审计字段及敏感信息](docs/frs/acceptance.md#frs-0140)、[FRS-0164 生产配置与运行保护](docs/frs/acceptance.md#frs-0164)、[FRS-0168 读写票据隔离](docs/frs/acceptance.md#frs-0168)

**已有证据通过（1）**

- [FRS-0012 Spark 求值顺序](docs/frs/acceptance.md#frs-0012)

### 其余模块（62 条）

[P1 复核与开发验收计划](docs/frs/p1-review-plan.md)覆盖其余模块中 61 条待验收需求的 67 个开放场景。下列分组保留原复核结论。

**实现缺口（1）**

- [FRS-0042 分区与统计](docs/frs/acceptance.md#frs-0042)

**范围待确认（2）**

- [FRS-0045 视图与函数](docs/frs/acceptance.md#frs-0045)、[FRS-0057 表标签与版本引用](docs/frs/acceptance.md#frs-0057)

**缺验收证据（58）**

- [FRS-0016 批次判定](docs/frs/acceptance.md#frs-0016)、[FRS-0017 运行回写](docs/frs/acceptance.md#frs-0017)、[FRS-0018 自动巡检](docs/frs/acceptance.md#frs-0018)、[FRS-0021 写入阻断与隔离](docs/frs/acceptance.md#frs-0021)、[FRS-0022 三格式表级巡检计划](docs/frs/acceptance.md#frs-0022)
- [FRS-0027 运行快照](docs/frs/acceptance.md#frs-0027)、[FRS-0031 多格式元数据扫描和标签迁移](docs/frs/acceptance.md#frs-0031)、[FRS-0035 目录生命周期](docs/frs/acceptance.md#frs-0035)、[FRS-0036 目录属性与默认值](docs/frs/acceptance.md#frs-0036)、[FRS-0039 配置发现与数据库管理](docs/frs/acceptance.md#frs-0039)
- [FRS-0040 表类型与位置](docs/frs/acceptance.md#frs-0040)、[FRS-0041 表结构与快照提交](docs/frs/acceptance.md#frs-0041)、[FRS-0043 分支与快照标签](docs/frs/acceptance.md#frs-0043)、[FRS-0044 消费者进度](docs/frs/acceptance.md#frs-0044)、[FRS-0046 实验性语义视图](docs/frs/acceptance.md#frs-0046)
- [FRS-0047 托管表物化](docs/frs/acceptance.md#frs-0047)、[FRS-0052 视图与函数投影](docs/frs/acceptance.md#frs-0052)、[FRS-0053 分区与统计展示](docs/frs/acceptance.md#frs-0053)、[FRS-0055 表声明与客户端建表](docs/frs/acceptance.md#frs-0055)、[FRS-0084 扩展加载与路由](docs/frs/acceptance.md#frs-0084)
- [FRS-0085 Paimon 实表读写](docs/frs/acceptance.md#frs-0085)、[FRS-0086 Iceberg 实表读写](docs/frs/acceptance.md#frs-0086)、[FRS-0087 Lance 实表读写](docs/frs/acceptance.md#frs-0087)、[FRS-0088 Flink 连接 Paimon](docs/frs/acceptance.md#frs-0088)、[FRS-0089 Flink 连接 Iceberg](docs/frs/acceptance.md#frs-0089)
- [FRS-0090 控制台托管与连接自检](docs/frs/acceptance.md#frs-0090)、[FRS-0092 三格式目录浏览](docs/frs/acceptance.md#frs-0092)、[FRS-0094 列表自动刷新](docs/frs/acceptance.md#frs-0094)、[FRS-0095 目录配置及并发编辑](docs/frs/acceptance.md#frs-0095)、[FRS-0097 表详情与操作保护](docs/frs/acceptance.md#frs-0097)
- [FRS-0099 预览读取器](docs/frs/acceptance.md#frs-0099)、[FRS-0100 分区过滤与采样](docs/frs/acceptance.md#frs-0100)、[FRS-0101 游标和读取上限](docs/frs/acceptance.md#frs-0101)、[FRS-0107 探测与分类分级](docs/frs/acceptance.md#frs-0107)、[FRS-0113 Spark 读写关系采集](docs/frs/acceptance.md#frs-0113)
- [FRS-0114 列依赖解析](docs/frs/acceptance.md#frs-0114)、[FRS-0115 异步上报与故障隔离](docs/frs/acceptance.md#frs-0115)、[FRS-0122 完整性与有效性](docs/frs/acceptance.md#frs-0122)、[FRS-0124 逐规则统计与质量结论](docs/frs/acceptance.md#frs-0124)、[FRS-0125 批量写入与响应丢失](docs/frs/acceptance.md#frs-0125)
- [FRS-0126 巡检派发与控制台](docs/frs/acceptance.md#frs-0126)、[FRS-0130 集群类型与探活](docs/frs/acceptance.md#frs-0130)、[FRS-0131 扫描策略与参数控制](docs/frs/acceptance.md#frs-0131)、[FRS-0132 维护动作与格式适配](docs/frs/acceptance.md#frs-0132)、[FRS-0134 优化任务执行](docs/frs/acceptance.md#frs-0134)
- [FRS-0135 Lance 维护](docs/frs/acceptance.md#frs-0135)、[FRS-0136 多实例调度](docs/frs/acceptance.md#frs-0136)、[FRS-0137 租约与失效接管](docs/frs/acceptance.md#frs-0137)、[FRS-0138 外部副作用幂等](docs/frs/acceptance.md#frs-0138)、[FRS-0139 领域事件与监听](docs/frs/acceptance.md#frs-0139)
- [FRS-0141 增量读取和分页](docs/frs/acceptance.md#frs-0141)、[FRS-0160 实体映射与唯一性](docs/frs/acceptance.md#frs-0160)、[FRS-0162 JDK 17 与分发包](docs/frs/acceptance.md#frs-0162)、[FRS-0163 数据库初始化与升级](docs/frs/acceptance.md#frs-0163)、[FRS-0165 双架构镜像发布](docs/frs/acceptance.md#frs-0165)
- [FRS-0166 共享仓库持久化](docs/frs/acceptance.md#frs-0166)、[FRS-0167 滚动升级与服务探针](docs/frs/acceptance.md#frs-0167)、[FRS-0170 接口文档与兼容检查](docs/frs/acceptance.md#frs-0170)

**已有证据通过（1）**

- [FRS-0020 批内唯一性和时效性](docs/frs/acceptance.md#frs-0020)

## 来源与边界

- 主范围为[根文档](README.md)、[技术文档索引](docs/README.md)、[部署说明](deploy/kubernetes/README.md)和现行规格。跨文档相同目标归入同一条，文档补录按业务能力拆分，后续补规格沿用原编号。补录中跨能力的验收要求各有独立范围，例如单次结果回写与实表写入后恢复分别验收。
- 协议字段和端点明细下钻到 [Paimon](spec/rest-catalog-open-api-paimon.yaml)、[Iceberg](spec/rest-catalog-open-api-iceberg.yaml)、[Lance](spec/lance-namespace-rest-openapi.yaml)、[管理接口](spec/rest-management-open-api.yaml)和[实现覆盖说明](docs/catalog-api-endpoints.md)。上游契约里的可选接口不自动成为交付承诺。Paimon 内的 Lance 表和原生 Lance 目录分别核对。
- [旧管理契约](docs/management-api-contract.md)已存档，[Polaris 对标分析](docs/polaris-capabilities-and-design.md)仅作设计背景。历史取舍、纯重构、示意图和竞品功能不单独计数。仅有[多模态索引原型](docs/multimodal-index-management-mockup.html)的交互需先确认产品范围。实验性语义视图、拟议语义模型与业务本体分别管理。
- [镜像构建脚本](scripts/build-image.sh)、[部署校验](scripts/verify-k8s-manifests.py)、[控制台校验](scripts/verify-console.py)及各模块测试是复核入口。复核时区分服务端、控制台、引擎、存储环境和版本，单次验证不得外推到其他组合。

## 如何跟踪一条需求

1. 新增需求按最大 ID 递增，至少四位数字。移动章节、改名、补规格时保留 ID。取消时保留原行，标为“已取消”并链接决策。纯重构不重复登记。
2. 设计阶段标为“待规划”。存量文档有实现线索但未逐项核对时标为“待复核”。开发时标为“开发中”。同一需求补入正式规格时移动原行并链接准确的 Requirement，标题与规格一致。
3. 实现后标为“待验收”。在核对记录写明被测提交、适用范围、场景原名、预期、结果和测试依据。未通过、跳过、缺少证据均不计入通过数。规格发生变化时重新核对受影响场景。
4. 只有总数大于零、所有场景通过且核对记录中单列该编号的通过结论，才标为“已完成”。纯文档维护不自动触发测试。可通过 `python3 scripts/verify-frs.py` 和 `openspec validate --specs --strict --no-interactive` 检查文档结构。校验脚本检查结构，验收人负责确认结论。
5. 需求相关提交建议在正文末尾写入 FRS 编号，便于通过 git log --grep=FRS-0001 查询。沿用项目已有 Git 流程，不追改旧提交。
