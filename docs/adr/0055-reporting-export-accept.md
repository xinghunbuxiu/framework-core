# ADR-0055: Reporting — durable export accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0049

## Context

ADR-0049 shipped report catalog CRUD only. Apps need a durable “export accepted”
evidence before a render/export engine exists.

## Decision

1. Keep ownership on `io.framework.reporting` / `REPORT` Gate + SPI
   `framework.reporting.report` (expand contract in place).
2. Host table `fw_plugin_reporting_export`:
   - `export_id`, `report_id`, `params_json`, `status` ACCEPTED | FAILED,
     `revision`, timestamps
3. Gate `reporting.export.accept`:
   - require ACTIVE report
   - append ACCEPTED row; return `{ accepted, exportId, reportId, status }`
   - do **not** render PDF/CSV or write Storage objects
4. Gate `reporting.export.get` by `exportId`.
5. Process-local LOCAL completion runner is ADR-0062; ACCEPTED is no longer terminal
   while the reporting plugin is ACTIVE.

## Non-goals

- Templates, schedulers, or Storage object binding
- Coupling to Search or Workflow

## Consequences

- Apps can record intent-to-export without an engine.
- A later engine can attach artifacts and transition ACCEPTED → COMPLETED/FAILED.
