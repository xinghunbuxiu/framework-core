# ADR-0030: Event Center — first plugin stub

- Status: Accepted for first stub
- Date: 2026-12-16
- Decision owners: Framework Core

## Context

The ecosystem plan lists Event Center as the next capability after Integration Center.
The monolith EventService is not a template for this Framework: delivery, account binding,
and merchant-scoped event tables must not be ported.

## Decision

1. Event Center is a first-party plugin `io.framework.event`, not a Core `SYS/*` Node.
2. First stub contributes one Node:
   - contributionKey: `catalog`
   - NodeType: `APP.io.framework.event/CATALOG`
   - Actions: `event.type.list`, `event.type.get`, `event.publish` (accept-only stub)
3. `event.publish` validates input and returns `{ accepted: true, eventId }` without
   durable outbox, fan-out, or subscriber delivery.
4. No monolith event/account/delivery schemas are introduced in this stub.

## Non-goals

- Subscriptions, routes, retries, dead-letter, or cross-plugin delivery
- Porting old EventService APIs or tables

## Consequences

- Install/enable/disable follows `SYS/PLUGIN` like Integration Center.
- A later ADR will define durable publish and subscription ownership.
