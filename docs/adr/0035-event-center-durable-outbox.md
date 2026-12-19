# ADR-0035: Event Center — durable outbox publish

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0030

## Context

ADR-0030 shipped an accept-only `event.publish` stub with an empty type catalog and no
persistence. Callers need durable publish evidence before fan-out/subscriptions exist.

## Decision

1. Keep first-party plugin `io.framework.event` owning Gate actions on
   `APP.io.framework.event/CATALOG`.
2. Plugin ships one protocol-stable built-in type: `framework.ping` (catalog is no longer empty).
3. Host table `fw_plugin_event_outbox` (plugin-owned domain; thin Host store):
   - `event_id`, `event_type_id`, `payload_json`, `status`, `revision`, timestamps
   - statuses: `PENDING` → `DELIVERED` | `FAILED`
4. SPI `framework.event.outbox` / `1.0.0` exclusive to `io.framework.event`, registered only
   while that plugin is ACTIVE.
5. `event.publish` validates type ∈ catalog, appends `PENDING` outbox row, returns
   `{ accepted, eventId, eventTypeId, status }`.
6. Host process-local `EventOutboxDeliveryRunner` polls `PENDING` and marks `DELIVERED`
   (no subscriber fan-out in this slice). Delivery attempts are bounded and fail closed to
   `FAILED` with no silent drop.
7. Gate adds `event.outbox.get` for read-back by `eventId` (no plaintext secrets in payload
   contract; payload is caller-supplied JSON only).

## Non-goals

- Subscriptions, routes, retries with backoff policies, DLQ UI, cross-plugin delivery bus
- Porting monolith EventService / account-bound event tables

## Consequences

- Publish is durable before any subscriber model exists.
- Fan-out remains a later ADR; this slice proves outbox + runner lifecycle only.
