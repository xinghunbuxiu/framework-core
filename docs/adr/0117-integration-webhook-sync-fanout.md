# ADR-0117: Integration — webhook accept → Sync fan-out (hard cut)

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0107, ADR-0108, ADR-0114, ADR-0116

## Context

Webhook accept (ADR-0107) and Sync accept (ADR-0114) are separate ledgers. Apps
need a durable fan-out from an inbound webhook into an INBOUND Sync job before
field mapping exists. Soft-minted event ids, empty payload defaults, and optional
fan-out flags would hide caller mistakes.

## Decision

1. Hard cut `integration.connection.webhook.accept` required fields:
   - `eventId`, `connectionId`, `payload` (JSON object), `enqueueSync` (boolean)
   - No eventId minting; no soft `{}` payload
2. When `enqueueSync=true`:
   - require `resourceType`
   - Host atomically writes webhook ACCEPTED **and** Sync ACCEPTED with the
     **same** opaque id (`jobId == eventId`), `direction=INBOUND`,
     `requestJson=payload`
   - duplicate id on either ledger → conflict (fail closed)
3. When `enqueueSync=false`: webhook ledger only (unchanged HMAC rules).
4. Response always includes `enqueueSync`; when true also `syncJobId` (= eventId).
5. Sync LOCAL completion (ADR-0115) and webhook LOCAL completion (ADR-0116)
   remain independent runners.

## Non-goals

- Field mapping / transform graphs
- Remote Sync adapters
- Fan-out to Event Center / arbitrary Gate actions

## Consequences

- Callers must decide fan-out explicitly on every accept.
- Same id binds webhook evidence to the Sync intent without a second mint.
