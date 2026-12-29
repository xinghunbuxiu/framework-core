---
document_type: module_code_baseline
schema_version: 1
module: framework-core
role: assembly
status: active
allowed_internal_dependencies: ["framework-schema-history", "framework-kernel"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-core 代码基线

## 职责与扩展入口

仅启动装配；没有业务插件或认证实现依赖。
可信部署通过 LOADER_PATH 提供必需启动插件；缺少认证实现时启动失败。Core JAR 中不能夹带认证插件。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

内部依赖：framework-schema-history、framework-kernel。只有启动入口和平台配置，不包含业务服务或认证插件 Maven 依赖。

## 数据与生命周期不变量

本模块不执行业务 SQL，不持有后台业务任务。可信部署通过 LOADER_PATH 加载独立启动插件，
认证能力缺失或启动迁移失败时拒绝启动；普通业务插件通过通用安装流程加载。

## 契约与迁移

运行时使用平台选择的单条迁移线路和各插件自己的历史。部署/回滚必须配对 Core 与启动插件制品，历史 SQL 不改写。

## 验证

`mvn -pl framework-core -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
