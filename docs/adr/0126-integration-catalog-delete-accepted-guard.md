# ADR-0126: Integration — block Sync catalog delete under ACCEPTED jobs

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0118, ADR-0120, ADR-0122, ADR-0124

## Context

Mapping and resource templates are hard-required at accept/execute/LOCAL time.
Deleting a catalog row while ACCEPTED Sync jobs still reference that
`resourceType` turns inevitable runner/execute failures into a delayed surprise.

## Decision

1. Hard cut: `sync.mapping.delete` and `sync.resource.delete` fail when any
   Sync job for `(connectionId, resourceType)` is still `ACCEPTED`.
2. Enforcement in Host SPI delete methods (InMemory test double mirrors).
3. COMPLETED/FAILED history does not block catalog delete.

## Non-goals

- Blocking catalog update (revisioned replace remains allowed)
- Cascading job FAIL on catalog delete

## Consequences

- Catalog rows stay stable for in-flight ACCEPTED work.
- Apps must `sync.fail` (ADR-0125) or complete jobs before catalog removal.
