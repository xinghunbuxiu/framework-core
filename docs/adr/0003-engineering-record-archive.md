# ADR-0003: Engineering Record and Decision Archive

- Status: Accepted
- Date: 2026-12-08

## Context

Implementation details, architectural decisions, acceptance criteria, and verified CI evidence must remain recoverable as the project evolves. Repository history alone does not explain why a decision was made or whether a capability is complete.

## Decision

The repository keeps a lightweight, reviewable engineering archive:
- docs/ARCHITECTURE_BASELINE.md: current accepted architecture and explicit implementation boundaries.
- docs/ENGINEERING_STANDARDS.md: mandatory coding and delivery rules.
- docs/IMPLEMENTATION_STATUS.md: capability-level delivery ledger.
- docs/adr/: numbered architecture decision records.
- Git commits: immutable implementation history.
- CI run linked from the implementation ledger or delivery record: verification evidence for the exact commit.

Every bounded feature updates the implementation ledger. Changes to accepted architecture create or amend an ADR. Superseded decisions remain in history and are marked superseded rather than silently erased.

## Consequences

- A feature is not complete until code, tests, CI, and its status record agree.
- Documentation is maintained as part of delivery, not postponed until project completion.
- Runtime business archives and audit event stores are separate product capabilities; this ADR does not implement them.
