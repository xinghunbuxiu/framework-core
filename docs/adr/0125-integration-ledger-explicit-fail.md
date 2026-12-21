# ADR-0125: Integration — explicit webhook/Sync fail Gate actions

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0114, ADR-0116, ADR-0119, ADR-0124

## Context

ADR-0124 requires draining ACCEPTED ledger rows before CONNECTION delete, but
Apps had no Gate path to abandon stuck ACCEPTED work (LOCAL only fails on
runner exceptions; OUTBOUND only fails via non-2xx execute). Soft-leaving
jobs ACCEPTED forever is not fail closed for operators.

## Decision

1. Gate `integration.connection.webhook.fail` — required `eventId` +
   `expectedRevision`; ACCEPTED → FAILED via existing SPI `markWebhookFailed`.
2. Gate `integration.connection.sync.fail` — required `jobId` +
   `expectedRevision`; ACCEPTED → FAILED via existing SPI `markSyncFailed`.
3. No reason/body payload in this slice (status transition only).
4. Revision mismatch / non-ACCEPTED → conflict/fail closed (Host SPI behavior).

## Non-goals

- Retry / re-accept of FAILED rows
- Cascading fail of paired webhook+Sync fan-out (caller fails each id)

## Consequences

- Operators can unlock CONNECTION delete without inventing HTTP failures.
- Completes the ACCEPTED drain story promised by ADR-0124.
