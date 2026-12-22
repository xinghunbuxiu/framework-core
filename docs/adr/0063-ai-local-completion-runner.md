# ADR-0063: AI — process-local LOCAL completion runner

- Status: Superseded by ADR-0136
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0056, ADR-0061, ADR-0136

## Context

ADR-0056 leaves invocations in ACCEPTED with no transition. Apps need a Host-owned
process-local runner before a provider inference engine exists.

## Decision

1. Extend invocation status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.ai.model`:
   - `listAccepted(limit)`, `markCompleted`, `markFailed` (revision-guarded).
3. Process-local runner `AiCompletionRunner`:
   - only while `io.framework.ai` ACTIVE
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED` (no output evidence)
   - mark failure → `FAILED` per invocation and continue
4. LOCAL means “accepted ledger advanced without provider completions”.

## Non-goals

- LLM providers, streaming, token billing, Secret-backed API keys

## Consequences

- ACCEPTED is no longer terminal while the AI plugin is ACTIVE.
- Later provider ADRs can attach outputs and replace LOCAL noop.
