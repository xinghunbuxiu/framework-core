---
document_type: module_code_baseline
schema_version: 1
module: framework-test-plugin
role: provider
status: active
allowed_internal_dependencies: ["framework-api"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-test-plugin 代码基线

## 职责与扩展入口

无状态插件样例；验证旧 ServiceLoader SPI 与 Gate 兼容。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

只依赖 framework-api，不依赖 Spring、数据库或其他插件实现。通过 FrameworkPluginProvider 提供无状态样例。

## 数据与生命周期不变量

无持久数据、后台执行器或迁移。echo 仅在隔离测试环境显式启用，不进入生产能力集。

## 契约与迁移

使用当前插件元数据与 Gate 契约；修改样例同步制品安装与端到端诊断测试。

## 验证

`mvn -pl framework-test-plugin -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
