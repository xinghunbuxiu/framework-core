# ADR-0060: Workflow — process-local LOCAL completion runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0053, ADR-0059

## Context

ADR-0053 leaves instances in ACCEPTED with no transition. Apps need a Host-owned
process-local runner (Messaging LOCAL style) before a step-graph engine exists.

## Decision

1. Extend instance status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.workflow.definition`:
   - `listAccepted(limit)`, `markCompleted`, `markFailed` (revision-guarded).
3. Process-local runner `WorkflowCompletionRunner`:
   - only while `io.framework.workflow` ACTIVE
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED`
   - mark failure → `FAILED` per instance and continue
4. LOCAL means “accepted ledger advanced without step execution”.

## Non-goals

- Step graphs, timers, human tasks, Integration coupling

## Consequences

- ACCEPTED is no longer terminal while the workflow plugin is ACTIVE.
- Later engine ADRs can replace LOCAL noop with real step execution.
