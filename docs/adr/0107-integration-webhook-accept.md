# ADR-0107: Integration — inbound webhook accept ledger

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0026, ADR-0029, ADR-0034

## Context

ADR-0026 deferred Webhook until ownership/lifecycle was clear. Apps that expose
HTTP callbacks against an Integration CONNECTION need a durable **accept** path
on Gate before any fan-out, mapping, or Sync job exists. This must not port the
monolith webhook/rule graph.

## Decision

1. Webhook events are **plugin-owned** rows on Host table
   `fw_plugin_integration_webhook_event`, keyed by opaque `eventId`, bound to an
   ACTIVE `connectionId`.
2. Gate actions on `APP.io.framework.integration/CONNECTION`:
   - `integration.connection.webhook.accept` — persist ACCEPTED (optional
     `eventId`; Host may mint); payload is a JSON object string; no signature
     verification in this slice (caller/App authenticates via Gate)
   - `integration.connection.webhook.get`
   - `integration.connection.webhook.list-accepted`
3. First slice statuses: `ACCEPTED` only (no COMPLETED/FAILED processing runner).
4. Reuse SPI `framework.integration.connection` (extend
   `IntegrationConnectionAccess`); no second exclusive store.
5. Fail closed if connection missing or not ACTIVE.

## Non-goals

- HMAC/signature verification against Secret material → ADR-0108
- Outbound webhook delivery
- Sync jobs / field mapping / monolith rule graphs
- Auto HTTP listener outside Gate

## Consequences

- Apps can acknowledge inbound callbacks into Framework without inventing side
  tables; processing runners remain a later ADR.
- Install docs list the three new Gate actions; CONNECTION NodeType unchanged.
