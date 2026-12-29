# ADR-0070: Event — `gate:` consumerRef in-process Gate invoke

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0042, ADR-0068

## Context

ADR-0068 reserved `gate:<actionId>` and recorded durable `FAILED` until authenticated
Gate dispatch existed. Cross-plugin composition needs the Event delivery runner to
invoke EXTERNAL Gate actions without plugin→plugin JAR coupling, while keeping
SERVICE authentication and Framework authorization fail-closed.

## Decision

1. When `consumerRef` scheme is `gate:`, the ACTIVE-gated outbox delivery runner
   invokes `GateDispatcher.dispatch` in-process (same pipeline as `POST /gate/invoke`).
2. **Action id** is the URI remainder after `gate:` (trimmed). Blank / oversized /
   invalid remainder → delivery `FAILED`.
3. **Input** is the outbox event `payloadJson` parsed as a JSON object. Blank payload
   → `{}`. Non-object JSON → delivery `FAILED`. Publishers must shape the payload to
   the target action's input schema (composition by caller context).
4. **Principal**: Host-configured Client Credentials
   (`framework.gate.service-invoke.client-id` + `framework.gate.service-invoke.client-secret`).
   The platform invoker owns these generic settings; the former event-specific aliases are not supported.
   The runner mints a short-lived SERVICE access token and supplies it on the
   invocation. HUMAN credentials are never synthesized.
5. Target actions that require HUMAN (or reject a SERVICE-only principal) fail
   closed → delivery `FAILED`.
6. If gate-invoke credentials are not configured, or token issue / dispatch throws,
   that subscription records `FAILED`. Other subscriptions for the same event still
   run; outbox still marks `DELIVERED` after fan-out completes (unchanged vs ADR-0068).
7. Correlation id is a fresh UUID per invoke attempt (audit/runtime evidence).

## Non-goals

- Per-subscription credentials or Secret-handle binding
- HUMAN / delegated-human synthesis for dual-principal actions
- Retry / backoff / DLQ UI beyond the existing per-delivery ledger row
- HTTP callback consumers, Kafka consumer groups

## Consequences

- Apps can subscribe with `gate:messaging.message.send` (etc.) once a SERVICE
  identity is granted the target action and Host delivery credentials are set.
- Unconfigured Hosts keep today's fail-closed `FAILED` evidence for `gate:`.
- Payload contract stays with the publisher + target action schema, not Event Center.
