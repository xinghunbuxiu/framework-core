# ADR-0142: Search 查询 DataScope 门禁

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0044, ADR-0054, ADR-0134, ADR-0140

## Context

ADR-0140 仅覆盖 Reporting 导出。Search 查询同样可能声明业务 `unitId`，若不校验则 Action 授权可越权读其他单元数据。

## Decision

1. `search.query.accept`：若 `query.unitId` 存在，则必须 `resolveAllowed(humanRef, unitId)`。
2. `humanRef` 取自 `query.humanRef`，缺省可用 `AuthenticatedContext.humanNodeId`。
3. 组织 SPI 不可用时 fail-closed。
4. 无 `unitId` 的查询保持兼容。
5. **非目标**：按 DataScope 自动过滤文档 hits；`listAllowedUnits` 展开。

## Consequences

- Search 与 Reporting 对 DataScope 的 opt-in 约定一致。
- 未声明 unitId 的查询仍不受组织范围约束。
