# ADR-0163: Reporting reportId / exportId 作用域为 APP 内唯一

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0049, ADR-0055, ADR-0161, ADR-0162

## Context

ADR-0161 已为导出异步路径戳记可信 `ownerAppCode`，get/cancel 按戳记过滤。
但 `fw_plugin_reporting_report.report_id` 与 `fw_plugin_reporting_export.export_id`
仍是**全平台主键**，且报表目录 Gate 无 CallerApp 过滤。结果是：

- App B 可列举/读写/禁用 App A 的报表定义；
- App B 用 App A 的 `exportId`/`reportId` 创建 → 全局 `409`，存在性预言机与命名抢占。

## Decision

1. **`reportId` / `exportId` 均为 APP-local**：唯一约束
   `(owner_app_code, report_id)`、`(owner_app_code, export_id)`。
2. **报表行与导出行均持久化 `owner_app_code`**（导出行与 params 戳记一致；以列为准）。
3. **Gate 全部依赖 CallerApp**；请求体 `ownerAppCode` 若出现须与 CallerApp 一致。
4. **冲突语义**：同 APP 重复 ID → `409`；不同 APP 同名 → 各自成功。
5. **错主与不存在不可区分**（Gate missing / not found）。
6. **存量行**：迁移回填 `owner_app_code='legacy.unscoped'`（仅运维/平台可见；新 APP 不得复用该 owner）。
7. **不改** Secret `ref_id`、Storage `provider_id`、Integration `connection_id` 全局唯一（另立项）。

## Consequences

- Flyway V122：两表加 `owner_app_code`，主键改为复合；export→report FK 改为 `(owner, report_id)`。
- Host SPI create/list/find/update/disable/append 均带 owner。
- 验收：跨 APP 同名 create 成功；错主 get/list/mutate 与缺失同信号。
