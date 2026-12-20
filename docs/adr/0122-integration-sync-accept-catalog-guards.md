# ADR-0122: Integration — Sync accept catalog hard guards

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0114, ADR-0117, ADR-0118, ADR-0120, ADR-0121

## Context

Mapping (ADR-0120/0121) and resource templates (ADR-0118) are required at
execute / LOCAL completion time. Accepting Sync jobs (or webhook→Sync fan-out)
without those catalog rows leaves ACCEPTED work that can only fail later, which
soft-hides misconfiguration until runners or operators touch the job.

## Decision

1. Hard cut on `sync.accept`:
   - mapping row for `(connectionId, resourceType)` **must exist**
   - when `direction=OUTBOUND`, Sync resource template for the same key
     **must exist**
2. Hard cut on `webhook.accept` when `enqueueSync=true`: mapping for
   `(connectionId, resourceType)` **must exist** before fan-out insert.
3. Missing catalog → reject accept (no ledger row). No soft defaults or
   auto-create.

## Non-goals

- Validating mapping rule paths against sample payloads at accept time
- Auto-creating empty mapping/template rows

## Consequences

- Apps must create mapping (and OUTBOUND templates) before accept/fan-out.
- Fail-closed moves earlier; LOCAL/execute still re-check presence.
