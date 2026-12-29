---
document_type: module_code_baseline
schema_version: 1
module: framework-acceptance-tests
role: acceptance
status: active
allowed_internal_dependencies: ["framework-kernel", "framework-schema-history", "framework-plugin-ai", "framework-plugin-device", "framework-plugin-event", "framework-plugin-integration", "framework-plugin-messaging", "framework-plugin-organization", "framework-plugin-payment", "framework-plugin-reporting", "framework-plugin-scheduler", "framework-plugin-search", "framework-plugin-storage", "framework-plugin-workflow", "framework-plugin-auth"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-acceptance-tests 代码基线

## 职责与扩展入口

测试专用组合；插件依赖为 test scope，验证真实 JAR 安装、停启、恢复、迁移和 App 隔离。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

仅 test scope 依赖：framework-kernel、framework-schema-history、framework-plugin-ai、framework-plugin-device、framework-plugin-event、framework-plugin-integration、framework-plugin-messaging、framework-plugin-organization、framework-plugin-payment、framework-plugin-reporting、framework-plugin-scheduler、framework-plugin-search、framework-plugin-storage、framework-plugin-workflow、framework-plugin-auth。测试可以组合被测实现，不授予生产插件越界依赖的权限。

## 数据与生命周期不变量

测试使用独立测试库或 Testcontainers；权限、owner 隔离、生命周期排空、回滚与并发都验证正例和拒绝例。
事务回归测试通过真实入口触发代理，不用测试额外事务掩盖生产入口问题。

## 契约与迁移

验证新库、三条平台迁移线路及插件接管，不修改历史 SQL。真实进程测试必须显式构建 Core 和认证制品。

## 验证

PostgresTestDatabase 默认启动隔离 PostgreSQL 16 容器；显式本机模式使用 fwtest_ 前缀测试库，
执行同一套 SQL/锁/重放断言，不删减拒绝或并发场景。MinIO 仍需 Docker。

`mvn -pl framework-core,framework-acceptance-tests -am clean verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
