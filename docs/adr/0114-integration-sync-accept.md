# ADR-0114: Integration — outbound/inbound Sync accept ledger

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0026, ADR-0029, ADR-0107

## Context

Webhook accept (ADR-0107/0108) covers inbound HTTP callbacks. Apps still need a
durable **Sync job accept** path on a CONNECTION before any field-mapping or
runner exists. Soft defaults (minted job ids, optional direction) would hide
caller mistakes.

## Decision

1. Sync jobs are plugin-owned rows on Host table
   `fw_plugin_integration_sync_job`, keyed by opaque `jobId`, bound to an ACTIVE
   `connectionId`.
2. Gate actions on `APP.io.framework.integration/CONNECTION`:
   - `integration.connection.sync.accept` — persist ACCEPTED; **required**
     `jobId`, `connectionId`, `direction` (`INBOUND`|`OUTBOUND`), `resourceType`,
     `request` (JSON object). No id minting.
   - `integration.connection.sync.get`
   - `integration.connection.sync.list-accepted` — **required** `connectionId`
     and `limit` (1–200); no default limit
3. First slice statuses: `ACCEPTED` only; LOCAL completion is ADR-0115.
4. Reuse SPI `framework.integration.connection` (extend
   `IntegrationConnectionAccess`); no second exclusive store.
5. Fail closed if connection missing or not ACTIVE; duplicate `jobId` → conflict.

## Non-goals

- Field mapping / transform graphs
- Sync runners / scheduling / retry (see ADR-0115 for LOCAL completion)
- Monolith sync rule port
- Soft-filling jobId or direction

## Consequences

- Apps can enqueue sync intent into Framework without inventing side tables.
- LOCAL completion runner is ADR-0115; mapping/adapters remain later.
