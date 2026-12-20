# ADR-0115: Integration — process-local Sync LOCAL completion runner

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0114, ADR-0059, ADR-0060

## Context

ADR-0114 leaves Sync jobs in `ACCEPTED` with no transition. Apps need a
Host-owned process-local runner (Messaging/Workflow LOCAL style) before field
mapping or remote Sync adapters exist. Soft-completing without an ACTIVE plugin
would hide deployment mistakes.

## Decision

1. Extend Sync job status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.integration.connection`:
   - `listAcceptedSyncJobs(limit)` — global ACCEPTED poll; `limit` 1–500
   - `markSyncCompleted` / `markSyncFailed` — revision-guarded; only from
     `ACCEPTED`
3. Process-local runner `IntegrationSyncCompletionRunner`:
   - only while `io.framework.integration` ACTIVE (exclusive SPI registered)
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED`
   - mark failure → `FAILED` per job and continue
4. LOCAL means “accepted ledger advanced without mapping or remote sync”.
5. No new Gate actions in this slice (`sync.accept|get|list-accepted` remain).

## Non-goals

- Field mapping / transform graphs
- Remote Sync adapters, retries/backoff UI
- Webhook processing runner

## Consequences

- ACCEPTED is no longer terminal while the Integration plugin is ACTIVE.
- Later Sync ADRs can replace LOCAL noop with real mapping/adapters.
