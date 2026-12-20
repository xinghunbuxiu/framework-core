# ADR-0123: Integration — Sync resource query template

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0118, ADR-0119

## Context

OUTBOUND `sync.execute` already expands path placeholders and sends template
headers, but query is always an empty map. Soft-omitting query (or inventing
params from `resourceType`) would hide GET/list API misconfiguration. Apps need
an explicit query object on the resource template, same fail-closed posture as
`headers`.

## Decision

1. Add required `query_json` JSONB on `fw_plugin_integration_sync_resource`
   (may be `{}`). Gate create/update require `query` object — no soft default.
2. Query values are strings; `{name}` placeholders expand from Sync `request`
   top-level fields via the same expander as path (missing → fail closed).
3. `sync.execute` passes expanded query to `HttpRestInvoker` (already supported
   by `connection.invoke`).
4. SPI `SyncResourceTemplate` and create/update take `queryJson` alongside
   `headersJson`.

## Non-goals

- Nested/array query encoding schemes beyond repeated scalar string params
- Auto-deriving query from mapping `request` output

## Consequences

- Existing resource templates must be recreated/updated with explicit `query`.
- GET/list partners can declare `?page={page}` without path hacks.
