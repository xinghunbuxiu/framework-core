# ADR-0150: Organization DataScope `listAllowedUnits` 展开

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0044, ADR-0140, ADR-0142

## Context

Reporting/Search 仅在调用方声明 `unitId` 时做 `resolveAllowed`。运维与上层插件需要一次性拿到某 `humanRef` 在全部 ACTIVE 成员 DataScope 下允许的 unit 集合，而不能手写多轮 resolve。

## Decision

1. SPI `OrganizationDirectoryAccess.listAllowedUnits(humanRef)`：合并全部 ACTIVE 成员的 ACTIVE DataScope，展开为去重后的 ACTIVE `unitId` 列表。
2. 展开规则与 `resolveAllowed` 一致：`SELF_UNIT` → 成员所属单元；`UNIT_LIST` → 配置中仍 ACTIVE 的 id；`UNIT_SUBTREE` → 成员单元及其 ACTIVE 子孙（深度优先、防环）。
3. Gate `organization.datascope.list-allowed-units`：输入 `humanRef`，输出 `unitIds`。
4. **非目标**：hits/导出行级自动过滤、角色模板、历史有效期、缓存层。

## Consequences

- Org 展开 API 可验证；Search/Reporting 行级自动过滤仍 PARTIAL。
