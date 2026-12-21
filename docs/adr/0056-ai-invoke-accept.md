# ADR-0056: AI — durable invoke accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0050

## Context

ADR-0050 shipped model catalog CRUD only. Apps need a durable “invocation accepted”
evidence before a provider inference engine exists.

## Decision

1. Keep ownership on `io.framework.ai` / `MODEL` Gate + SPI
   `framework.ai.model` (expand contract in place).
2. Host table `fw_plugin_ai_invocation`:
   - `invocation_id`, `model_id`, `input_json`, `status` ACCEPTED | FAILED,
     `revision`, timestamps
3. Gate `ai.invocation.accept`:
   - require ACTIVE model
   - append ACCEPTED row; return `{ accepted, invocationId, modelId, status }`
   - do **not** call LLM providers or return completions
4. Gate `ai.invocation.get` by `invocationId`.
5. Process-local LOCAL completion runner is ADR-0063; ACCEPTED is no longer terminal
   while the AI plugin is ACTIVE.

## Non-goals

- Token billing, streaming, tool-calling, or Secret-backed API keys in this slice
- Coupling to Integration or Event Center

## Consequences

- Apps can record intent-to-invoke without installing providers.
- A later engine can attach outputs and transition ACCEPTED → COMPLETED/FAILED.
