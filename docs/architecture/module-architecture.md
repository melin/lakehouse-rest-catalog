# 模块与依赖边界

[架构指南](README.md) · [文档首页](../README.md)

Maven 根工程负责聚合。服务端由 Spring 父工程管理依赖，Spark、Flink 按引擎版本独立编译，避免 Boot 的依赖管理替换引擎提供的库。

~~~mermaid
flowchart TD
  Server[server 装配] --> P[protocol-paimon]
  Server --> I[protocol-iceberg]
  Server --> L[protocol-lance]
  Server --> Storage[storage]
  Storage --> Core[core]
  P --> Core
  I --> Core
  L --> Core
  Engines[Spark 与 Flink 模块] -. REST .-> Server
~~~

图中箭头概括依赖方向，省略传递依赖。共享 DTO、实体和授权属于 core。格式专有的扫描器、错误转换留在对应协议模块。扫描内核虽在 Spring 目录下，父 POM 仍是根工程。

## 新增一种读取器

以预览为例，先看公共 PreviewTableFactory 与 PreviewTable。由格式模块实现投影与续读，服务端负责策略编排，控制台消费统一响应。不可在 core 引入某个格式的表类，也不要让一个协议调用另一个协议的控制器。

## 验证依赖

在根目录使用 JDK 17。Maven Enforcer 检查依赖，ArchUnit 检查分层和协议隔离。

~~~bash
mvn -pl :lakehouse-rest-server -am test -Dfrontend.skip=true \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest=LayerArchitectureTests,GovernanceArchitectureTests,ProtocolIsolationTests
~~~

详见[模块设计](../maven-module-design.md)与[父工程](../../lakehouse-rest-spring-parent/pom.xml)。

## 核对依据

规范 · [engineering](../../openspec/specs/engineering/spec.md)

实现与测试 · [LakehouseRestServerApplication.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/main/java/io/github/melin/lakehouse/rest/LakehouseRestServerApplication.java)、[PreviewTableFactory.java](../../lakehouse-rest-spring-parent/lakehouse-rest-core/src/main/java/io/github/melin/lakehouse/rest/preview/PreviewTableFactory.java)、[ProtocolIsolationTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/ProtocolIsolationTests.java)、[LayerArchitectureTests.java](../../lakehouse-rest-spring-parent/lakehouse-rest-server/src/test/java/io/github/melin/lakehouse/rest/architecture/LayerArchitectureTests.java)

[文档索引](README.md) · 下一篇 [元数据模型与版本](metadata-model.md)
