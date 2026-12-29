# framework-acceptance-tests：跨模块验收

## 职责与边界

这是测试专用组合，所有模块依赖均为 test scope，不生成生产插件装配。
验证真实 JAR 安装、服务声明与授权、App 数据隔离、排空停用、恢复、迁移以及认证启动边界。
跨模块用例可以调用被测内核；这不授予生产插件导入内核实现的权限。

## 源码入口

`src/test/java/io/framework/core/` 是平台与跨模块测试；authorization 验证授权，
auth 下剩余用例验证认证与平台的数据库组合行为。插件自己的独立单测位于对应插件模块。
`plugin/AuthenticationPluginStartupPostgresTest` 验证独立认证 JAR 和真实进程启动，
`plugin/ModuleBoundaryPostgresTest` 等验证插件制品及边界。

## 构建与验证

仓库根目录执行 `mvn -pl framework-core,framework-acceptance-tests -am clean verify`。
Core 必须显式参与 reactor，真实启动测试读取本次构建的 Core JAR；验收模块不通过生产依赖
把启动装配或插件实现重新接回核心。`clean` 避免误测上次残留的制品。
数据库用例默认使用 Testcontainers 的 PostgreSQL 16，需要 Docker。
没有 Docker 时可以显式指定 `-Dframework.test.local-postgres=true`，使用本机 PostgreSQL
执行相同的迁移、隔离、并发和重放用例；fixture 仅创建/重建 `fwtest_` 前缀的独立测试库。
每个套件的库名独立；本机模式最多缓存四个 Spring 测试容器，避免空闲连接池耗尽同一数据库服务，
不缩减单个连接池或并发测试规模。
连接配置为 `FRAMEWORK_TEST_PG_HOST/PORT/USER/PASSWORD`，默认 localhost:5432 和 framework/framework。
本机模式需要该测试账号拥有建库权限；这不会改用应用配置中的数据库。
S3/MinIO 用例仍需要 Docker，缺失环境时应单独报告，不计为通过。
单独排查关系 Schema 可执行：

```bash
mvn -pl framework-core,framework-acceptance-tests -am -Dtest=NodeRelationRuleValidatorTest -Dsurefire.failIfNoSpecifiedTests=false verify
```

真实制品测试依赖上游模块的 package 阶段，使用 verify 而非仅 test。
不得把测试连接改成生产数据库，也不得删除失败场景来通过验收。

## 文档

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [隔离测试环境](../docs/FRAMEWORK_TEST_ENVIRONMENT.md)
