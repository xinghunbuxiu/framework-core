# ADR-0140: Reporting 导出 DataScope 门禁

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0044, ADR-0055, ADR-0135

## Context

组织 DataScope 此前仅为 `organization.datascope.resolve` 点查 API，未接入业务查询。
批次 D 要求至少一个业务路径在越权时拒绝。Gate Action 授权不等于数据范围。

## Decision

1. `reporting.export.accept`：若 `params.unitId` 存在，则必须 `resolveAllowed(humanRef, unitId)`。
2. `humanRef` 取自 `params.humanRef`，缺省可用 `AuthenticatedContext.humanNodeId`。
3. 组织 SPI 不可用时 fail-closed（不得静默跳过）。
4. 无 `unitId` 的导出保持兼容（不强制组织插件）。
5. **非目标**：Search 全量过滤、`listAllowedUnits`、自动注入所有业务插件。

## Consequences

- Reporting 仅编译依赖 `framework-api`（Organization SPI），不依赖 organization 插件 JAR。
- 业务数据范围仍为 opt-in；未声明 unitId 的导出不受 DataScope 约束。
