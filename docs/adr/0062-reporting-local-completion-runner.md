# ADR-0062: Reporting — process-local LOCAL completion runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0055, ADR-0061

## Context

ADR-0055 leaves exports in ACCEPTED with no transition. Apps need a Host-owned
process-local runner before a render/export engine exists.

## Decision

1. Extend export status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.reporting.report`:
   - `listAccepted(limit)`, `markCompleted`, `markFailed` (revision-guarded).
3. Process-local runner `ReportingCompletionRunner`:
   - only while `io.framework.reporting` ACTIVE
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED` (no artifact evidence)
   - mark failure → `FAILED` per export and continue
4. LOCAL means “accepted ledger advanced without rendered artifacts”.

## Non-goals

- PDF/CSV renderers, Storage object binding, scheduled exports

## Consequences

- ACCEPTED is no longer terminal while the reporting plugin is ACTIVE.
- Later provider ADRs can attach artifacts and replace LOCAL noop.
