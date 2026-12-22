# ADR-0153: Search hits 按 `unitId` 行级过滤

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0134, ADR-0142, ADR-0150

## Context

ADR-0142 仅在 `query.unitId` 存在时做 DataScope 门禁，hits 仍可能跨单元泄漏。文档 body 可携带业务 `unitId`。

## Decision

1. `SearchQueryExecutor`：当 `queryJson.unitId` 存在时，仅保留 body **顶层** `unitId` 等于该值的文档；缺字段或非 JSON → 排除（fail closed）。
2. 结果 JSON 回写 `unitId`（若声明）。
3. **删除语义**：`document.delete` 立即从本地表移除；后续查询不可见。无异步重建管道；索引重建 OUT OF V1。
4. **非目标**：分词/语言/字段映射、变更管道、`listAllowedUnits` 自动展开过滤、ES。

## Consequences

- 声明 `unitId` 的查询具备最小行级隔离；未声明仍不受组织约束。
