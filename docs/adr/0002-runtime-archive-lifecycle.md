# ADR-0002: Runtime Archive Lifecycle

- Status: Accepted domain semantics; implementation pending
- Date: 2026-12-08

## Context

The current Node lifecycle includes logical tombstoning, but the platform also needs an archive concept. Archiving must preserve historical information without confusing a retained record with a deleted or callable record.

## Decision

1. ARCHIVED and TOMBSTONED are distinct states.
2. ARCHIVED means the Node's active business lifecycle has ended and its record is retained for historical reference. An archived Node cannot register new callable entries or receive ordinary business invocations.
3. TOMBSTONED means the Node has been logically deleted under the platform's deletion/reference rules. It is not a synonym for archive.
4. Neither operation physically deletes the Node's retained history.
5. Version 1 does not support restoration. If restoration is introduced later, it must be an explicit lifecycle command with authorization, expected revision, and revalidation of its NodeType, relations, and registrations.
6. Archival must not silently revoke or rewrite unrelated historical relations. Effective-state semantics of relations involving an archived endpoint must be explicitly tested.
7. Archived data is read through explicit historical/read-only use cases, not by weakening normal Node APIs.
8. A Node with non-archived live dependents cannot be archived; dependent Nodes must be archived first. This avoids leaving active descendants under an archived owner/parent.
9. Archive is revision-protected and stores both archived_at and archived_from_status. The source status is retained for historical interpretation; it is not an implicit restore instruction.
10. The archive transaction takes an exclusive row lock. Node creation takes shared locks on Owner/Parent in stable UUID order, preventing a concurrent child creation from passing an archive check.
11. After commit, a NodeArchivedEvent removes the Node's registered Gate entries and Auth policy projection. Gate also checks the persisted Node ACTIVE state under a shared row lock for the full invocation transaction, so stale in-memory registrations cannot invoke an archived or otherwise inactive Node.
12. Node relations are retained unchanged. Their effective state becomes false when either endpoint is not ACTIVE; archived endpoints cannot be used to create or reactivate relations.
13. Archived Nodes remain queryable for historical use, but normal Node updates, attribute writes, tombstoning, and Gate invocation are rejected.
14. Retention and eventual physical erasure, if legally or operationally required, are separate policies and must be designed explicitly.

## Consequences

- Node status transitions need a documented transition matrix.
- Gate registration must be withdrawn when a Node becomes ARCHIVED.
- Auth must reject calls to entries owned by an archived Node even if a stale token exists.
- Archive and restore operations require audit evidence and concurrency control.
- Implemented by migration V8 and Node archive API. Integration coverage verifies archive metadata, read-only behavior, active-dependent rejection, revision conflicts, root protection, Gate unregistration, and inactive-node dispatch rejection.
- Restore remains intentionally unsupported in v1.
