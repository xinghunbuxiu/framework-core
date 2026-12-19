# ADR-0061: Search — process-local LOCAL completion runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0054, ADR-0059

## Context

ADR-0054 leaves queries in ACCEPTED with no transition. Apps need a Host-owned
process-local runner before a full-text provider exists.

## Decision

1. Extend query status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.search.index`:
   - `listAccepted(limit)`, `markCompleted`, `markFailed` (revision-guarded).
3. Process-local runner `SearchCompletionRunner`:
   - only while `io.framework.search` ACTIVE
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED` (empty hits evidence)
   - mark failure → `FAILED` per query and continue
4. LOCAL means “accepted ledger advanced without search hits”.

## Non-goals

- Elasticsearch/OpenSearch adapters, ranking, hit payloads

## Consequences

- ACCEPTED is no longer terminal while the search plugin is ACTIVE.
- Later provider ADRs can attach hits and replace LOCAL noop.
