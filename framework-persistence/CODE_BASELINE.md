---
document_type: module_code_baseline
schema_version: 1
module: framework-persistence
role: generated-schema
status: active
allowed_internal_dependencies: []
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-persistence 代码基线

## 职责与扩展入口

仅平台表生成模型；认证的 fw_auth_* 模型属于认证插件。fw_authz_* 授权审计模型仍归核心。
禁止生成插件业务表或认证表来向内核传递私有数据模型。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

不依赖其他内部模块。仅生成平台 jOOQ 模型，Repository 和业务 SQL 属于内核。

## 数据与生命周期不变量

源码由 scripts/jooq-codegen.sh 在独立可重建数据库上生成，不手工改字段或关系。
fw_authz_* 属于平台授权审计；fw_auth_* 和业务表模型必须留在对应插件。

## 契约与迁移

本库不拥有迁移。代码生成配置、平台迁移和已提交模型需一致；生成代码不纳入手写格式/命名检查。

## 验证

`mvn -pl framework-persistence -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
