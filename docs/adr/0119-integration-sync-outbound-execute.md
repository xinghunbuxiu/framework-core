# ADR-0119: Integration — OUTBOUND Sync remote execute

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0034, ADR-0114, ADR-0115, ADR-0118

## Context

ADR-0115 LOCAL-completes every ACCEPTED Sync job, including OUTBOUND, without
calling the remote API. Soft-completing OUTBOUND hides missing templates and
credential mistakes. Remote HTTP already exists as Gate `connection.invoke`
(ADR-0034); Sync needs an explicit execute path bound to resource templates
(ADR-0118).

## Decision

1. Hard cut: Host LOCAL Sync runner (ADR-0115) only advances **INBOUND** jobs.
   OUTBOUND jobs remain ACCEPTED until explicitly executed.
2. Gate `integration.connection.sync.execute` (required `jobId`):
   - job must be `ACCEPTED` + `OUTBOUND`
   - CONNECTION ACTIVE and `connectorId=http.rest`
   - Sync resource template for `(connectionId, resourceType)` must exist
   - Resolve Secret → `HttpRestCredential`; send template `method`/`path`/`headers`
     plus Secret `authorizationHeader`; body = job `requestJson` (GET/DELETE: no body)
   - Path `{name}` placeholders require top-level `request` fields; missing → fail
3. Persist HTTP evidence on the Sync job: `http_status`, `response_json`.
4. HTTP 2xx → `COMPLETED`; otherwise → `FAILED` (response still stored when present).
5. Extend Sync resource templates with required `headers` JSON object (may be `{}`).

## Non-goals

- Field/response mapping graphs
- Request body encryption beyond TLS + Authorization header
- Host process-local OUTBOUND polling (Apps/operators call execute; later runner OK)

## Consequences

- OUTBOUND Sync is no longer falsely COMPLETED by LOCAL noop.
- Third-party HTTP adaptation uses template + Secret + execute, not monolith DSL.
