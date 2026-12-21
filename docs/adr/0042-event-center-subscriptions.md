# ADR-0042: Event Center — subscriptions and process-local fan-out

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0035, ADR-0040

## Context

ADR-0035/0040 deliver durable outbox accept and optional bus produce, then mark
`DELIVERED` with no subscriber model. Cross-plugin composition needs an owned
subscription registry and durable fan-out evidence before external invoke/HTTP
consumers exist.

## Decision

1. Keep ownership on first-party plugin `io.framework.event` / `CATALOG` Gate surface.
2. Host tables (plugin domain; thin store under existing SPI `framework.event.outbox`):
   - `fw_plugin_event_subscription`: exact `event_type_id` match, opaque `consumer_ref`,
     `ACTIVE` | `DISABLED`
   - `fw_plugin_event_delivery`: per `(event_id, subscription_id)` ledger,
     `DELIVERED` | `FAILED`
3. Expand SPI `EventOutboxAccess` with subscription CRUD + delivery append/list
   (same exclusive ACTIVE-gated registration as outbox).
4. Gate actions: `event.subscription.create|get|list|disable`, `event.delivery.list`
   (update: ADR-0083).
5. Delivery runner order (unchanged ACTIVE gate on `io.framework.event`):
   1. `EventBusPublisher.publish`
   2. For each ACTIVE subscription with exact `eventTypeId`, append delivery row
   3. Mark outbox `DELIVERED`
   - Any step failure → outbox `FAILED` (fail closed; no silent skip of matched ACTIVE
     subscriptions after a successful bus publish attempt that threw).
6. `consumer_ref` is caller-owned text. ADR-0068 adds optional URI schemes
   (`noop:`, `log:`, `gate:` — see ADR-0068/0070 for scheme semantics and Gate invoke).

## Non-goals

- Wildcard/regex type matching, priority, retry/backoff DLQ UI
- Interpreting or dispatching `consumer_ref`
- Replacing Kafka consumer groups (ADR-0040 remain produce-only for the bus)
- Porting monolith EventService subscription tables

## Consequences

- Publish path gains durable subscriber matching without coupling plugins.
- Later slices may interpret `consumer_ref` (e.g. Gate action) or add bus consumers
  without rewriting the subscription registry.
