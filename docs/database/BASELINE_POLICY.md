# 数据库基线管理

## 目的

Framework 研发只维护一份可复现的数据库 Schema 基线，不长期保留多份手工数据库副本。

## 基线文件

运行：

```sh
./scripts/jooq-codegen.sh
```

脚本会：

1. 创建/重建专用 Codegen 数据库（默认 `framework_jooq`；Docker 模式使用独立容器）。
2. 从仓库 Flyway 迁移重建当前 Schema。
3. 生成 jOOQ Java 类型。
4. 导出 Schema-only SQL 到：

```
framework-schema-history/src/main/resources/db/baseline/framework-schema.sql
```

基线不包含业务数据，也不包含 `flyway_schema_history`。

可通过 `JOOQ_CODEGEN_BASELINE_FILE` 指定输出位置。

### 本地数据库安全边界

- CI 固定使用 `JOOQ_CODEGEN_USE_DOCKER=1`，在独立临时容器中执行，不触碰宿主机数据库。
- Docker 容器默认使用 `framework-jooq-codegen` 名称；若该名称（或显式指定的容器名）已被占用，脚本会失败，不会先删除同名容器。
- 本地 PostgreSQL 模式会删除并重建 `JOOQ_CODEGEN_DB`。必须显式设置 `JOOQ_CODEGEN_ALLOW_LOCAL_DB_RESET=1` 才允许执行；仅可用于确认可丢弃的研发数据库。
- 不要把本地重置开关用于共享、验收或生产数据库。

## 不要混淆基线和迁移历史

基线用于快速重建研发数据库和核对 Schema。它不会自动替代已部署环境的迁移历史。

在所有已部署数据库完成版本核对、备份和基线切换之前，必须保留 V1–V38。删除已被 Flyway 记录为执行过的迁移文件，可能导致 `flyway validate` 报告缺失迁移。

旧迁移历史只有在以下条件全部满足后才可压缩：

- 所有环境都已完成备份且可恢复；
- 所有数据库 Schema 与基线一致；
- 应用版本明确绑定该基线；
- Flyway baseline version 和后续迁移版本已设计并验证；
- 新环境和已有环境均完成演练。

不得对线上数据库运行 `flyway clean`，也不得直接删除线上表。

## 开发数据库清理

本仓库不保存开发者个人数据库副本。开发数据库应由基线/迁移脚本重建。需要保留的唯一数据库结构记录是上述 Schema-only 基线；业务测试数据由自动化测试夹具按需创建。


## 研发阶段旧授权表退役说明（2026-12-14）

V38 删除旧角色成员关系表、旧角色权限表及其迁移台账。此迁移会丢弃这些表中的全部记录，前提是目标数据库属于可重建的研发环境。不得将该迁移直接应用于含有需要保留的授权数据的环境。新环境的角色身份仍由 AUTH_ROLE Node 表示，成员关系和 Action 授权统一写入 `fw_node_relation`。

Codegen 现在应从 V1–V38 完整迁移后的 Schema 生成；生成目录先清空再重建，避免已退役表的旧 Java 类型残留。CI 将运行该 Codegen 流程并上传生成工件与 Schema-only 基线。
