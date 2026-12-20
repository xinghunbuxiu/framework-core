# ADR-0124: Integration — block CONNECTION delete while ACCEPTED ledger exists

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0029, ADR-0107, ADR-0114, ADR-0119

## Context

CONNECTION delete is a soft disable. OUTBOUND Sync stays ACCEPTED until Gate
`sync.execute`, and execute requires an ACTIVE connection. Soft-disabling while
ACCEPTED webhook/Sync rows remain leaves work that can never complete, which
hides operational mistakes.

## Decision

1. Hard cut: `connection.delete` fails when any webhook event or Sync job for
   that `connectionId` is still `ACCEPTED`.
2. No cascade fail/complete of ledger rows on delete; Apps/operators must drain
   (LOCAL completion, execute, or Gate `webhook.fail`/`sync.fail` — ADR-0125) first.
3. Enforcement lives in Host SPI `IntegrationConnectionAccess.delete` (and the
   plugin InMemory test double mirrors it).

## Non-goals

- Cascading ACCEPTED → FAILED on delete
- Blocking delete for COMPLETED/FAILED history rows
- Hard physical delete of CONNECTION rows

## Consequences

- Disabled connections never strand ACCEPTED OUTBOUND/INBOUND work.
- Install/smoke tests must terminalize ACCEPTED rows before delete.
