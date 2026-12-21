# ADR-0040: Event outbox delivery via optional Kafka/Redpanda bus

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0035

## Context

ADR-0035 marks outbox rows `DELIVERED` in-process with no fan-out. Callers expect a
Kafka-compatible bus (Redpanda preferred in ops) for durable cross-service delivery.
Core must remain bootable without a broker (principle: capability optional).

## Decision

1. Keep PG outbox as the **source of truth** for accept/publish evidence.
2. Introduce Host `EventBusPublisher`:
   - `noop` (default): mark delivered after local accept (current behavior)
   - `kafka`: produce to Kafka-compatible brokers (Redpanda included), then mark
     `DELIVERED`; produce failure → `FAILED`
3. Configuration (fail closed when mode=kafka but brokers missing):
   - `framework.event.bus.mode` = `noop` | `kafka`
   - `framework.event.bus.bootstrap-servers` (required when mode=kafka)
   - `framework.event.bus.topic` default `framework.events`
4. Message: payload JSON body; headers `eventId`, `eventTypeId`, `frameworkApi=1.0.0`.
5. Runner still ACTIVE-gated on `io.framework.event`. Bus client is Host-owned
   infrastructure for the event plugin’s delivery path — not a second plugin JAR dep.
6. Subscriptions / consumer groups remain a later ADR; this slice is **produce only**.

## Non-goals

- Requiring Redpanda/Kafka for Core startup
- Replacing outbox with broker-only durability
- Schema registry / Avro in this slice

## Consequences

- Local/dev keeps `noop`. Deployments that want a bus set `mode=kafka` + brokers
  (Redpanda works as Kafka API).
- Fan-in consumers are Apps/other services; Framework Gate remains the publish API.
