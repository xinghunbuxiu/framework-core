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
5. Restoration from ARCHIVED must be an explicit lifecycle command with authorization, expected revision, and revalidation of its NodeType, relations, and registrations.
6. Archival must not silently revoke or rewrite unrelated historical relations. Effective-state semantics of relations involving an archived endpoint must be explicitly tested.
7. Archived data is read through explicit historical/read-only use cases, not by weakening normal Node APIs.
8. Retention and eventual physical erasure, if legally or operationally required, are separate policies and must be designed explicitly.

## Consequences

- Node status transitions need a documented transition matrix.
- Gate registration must be withdrawn when a Node becomes ARCHIVED.
- Auth must reject calls to entries owned by an archived Node even if a stale token exists.
- Archive and restore operations require audit evidence and concurrency control.
- This ADR defines semantics only; no ARCHIVED enum, migration, API, or runtime behavior is claimed as implemented.
