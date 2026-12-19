# ADR-0059: Messaging — process-local LOCAL delivery runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0052

## Context

ADR-0052 leaves messages in ACCEPTED with no delivery transition. Apps need a
Host-owned process-local runner (Event outbox style) before SMTP/SMS providers exist.

## Decision

1. Extend message status: `ACCEPTED` | `DELIVERED` | `FAILED`.
2. Expand SPI `framework.messaging.channel`:
   - `listAccepted(limit)`, `markDelivered`, `markFailed` (revision-guarded).
3. Process-local runner `MessagingDeliveryRunner`:
   - only while `io.framework.messaging` ACTIVE (exclusive SPI registered)
   - poll ACCEPTED batch; for each, apply LOCAL noop delivery → `DELIVERED`
   - any mark failure → `FAILED` and continue batch (fail closed per message)
4. LOCAL means “accepted ledger advanced without external provider”; not SMTP/SMS/push.
5. No Gate change required for this slice (send/get remain).

## Non-goals

- Provider adapters, retries/backoff UI, templates
- Coupling to Event Center outbox

## Consequences

- ACCEPTED is no longer terminal when the messaging plugin is ACTIVE.
- Later provider ADRs can replace LOCAL noop with real channel adapters.
