# ADR-0049: Reporting — report catalog first slice

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0001, PLUGIN_ECOSYSTEM_PLAN Reporting

## Context

Apps need a Framework-owned report catalog. Rendering/export engines must not be pulled
into Core product surface in this slice.

## Decision

1. First-party plugin `io.framework.reporting` contributes `APP.io.framework.reporting/REPORT`.
2. Host table `fw_plugin_reporting_report`:
   - `report_id`, `display_name`, `status` ACTIVE | DISABLED, `revision`, timestamps
3. Exclusive SPI `framework.reporting.report` / `1.0.0` → owner `io.framework.reporting`,
   ACTIVE-only register.
4. Gate actions: `reporting.report.list|get|create|disable` (update: ADR-0081; export accept in ADR-0055).

## Non-goals

- Report rendering, scheduled exports, or BI connectors
- Porting monolith reporting schemas

## Consequences

- Report catalog is opt-in via plugin install; render/export remains a later ADR.
