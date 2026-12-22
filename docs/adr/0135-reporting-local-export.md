# ADR-0135: Reporting 本地导出制品

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0055, ADR-0062

## Context

ADR-0062 将导出 ACCEPTED 直接标 COMPLETED（无制品）。批次 C 要求真实导出副作用或诚实 BLOCKED。

## Decision

1. 导出表增加 `artifact_json` / `last_error`。
2. `LocalReportingExporter` 生成可验证 CSV/JSON 制品（`contentBase64` + metadata）；
   `params.format=json|csv`（默认 csv）。
3. Runner 必须先导出再 `markCompleted(..., artifactJson)`；失败 → `markFailed`。
4. **非目标**：BI 引擎、Storage 对象落盘、定时调度报表、权限行级过滤。

## Consequences

- ADR-0062 noop 被本决策取代；local 制品证明链路，不代表生产报表引擎已接通。
