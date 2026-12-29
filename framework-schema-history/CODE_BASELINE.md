---
document_type: module_code_baseline
schema_version: 1
module: framework-schema-history
role: schema-history
status: active
allowed_internal_dependencies: []
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-schema-history 代码基线

## 职责与扩展入口

新库平台迁移与冻结的历史升级链；通过 lineage 区分，保持旧库 checksum。
db/platform-migration 是新库链，不含凭据、会话、OAuth 表；认证插件负责 fw_auth_*。
既有 core/legacy 两条链保持原文件，追加 V131 发布 fw_identity_state 的只读/行锁投影。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

无内部模块依赖，不含 Java 实现，只交付平台迁移和代码生成快照。

## 数据与生命周期不变量

不处理业务请求或后台任务。新库 platform 线路只建平台表；认证与业务插件自行迁移。
代码生成快照不包含业务数据，不是额外的应用启动迁移目录。

## 契约与迁移

CoreMigrationConfiguration 根据 fw_core_schema_lineage 在 legacy、core、platform 三条线路中选择一条。
禁止合并执行这些目录。历史 SQL 保留 checksum，后续平台变更追加前向迁移并考虑三条线路。
fw_identity_state 是平台发布的身份状态只读/加锁投影，不授权插件写入 Node 表。

## 验证

`mvn -pl framework-schema-history -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
