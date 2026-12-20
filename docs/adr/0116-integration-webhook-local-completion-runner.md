# ADR-0116: Integration — process-local webhook LOCAL completion runner

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0107, ADR-0108, ADR-0115

## Context

ADR-0107/0108 leave inbound webhook events in `ACCEPTED` with no transition.
Apps need a Host-owned process-local runner (Sync LOCAL style) before fan-out or
mapping exists. Completing webhooks while the Integration plugin is inactive
would hide deployment mistakes.

## Decision

1. Extend webhook event status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.integration.connection`:
   - `listAcceptedWebhooks(limit)` — global ACCEPTED poll; `limit` 1–500
   - `markWebhookCompleted` / `markWebhookFailed` — revision-guarded; only from
     `ACCEPTED`
3. Process-local runner `IntegrationWebhookCompletionRunner`:
   - only while `io.framework.integration` ACTIVE (exclusive SPI registered)
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED`
   - mark failure → `FAILED` per event and continue
4. LOCAL means “accepted ledger advanced without fan-out or mapping”.
5. No new Gate actions in this slice (`webhook.accept|get|list-accepted` remain).
6. Hard cut: `webhook.list-accepted` **requires** `limit` 1–200 (no soft default 50),
   matching Sync list-accepted (ADR-0114). Host connection-scoped list rejects
   out-of-range limits.

## Non-goals

- Fan-out / Sync job creation from webhooks
- Field mapping / transform graphs
- Soft-completing when the Integration plugin is inactive
- Preserving the prior soft default `limit`

## Consequences

- ACCEPTED is no longer terminal while the Integration plugin is ACTIVE.
- Later webhook ADRs can replace LOCAL noop with fan-out or Sync enqueue.
