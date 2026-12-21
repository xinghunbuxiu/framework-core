# ADR-0118: Integration — Sync resource execution templates

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0034, ADR-0114, ADR-0115

## Context

Different remote APIs for the same CONNECTION are distinguished by
`resourceType` (order vs sku vs inventory). Soft-defaulting `path`/`method` from
`resourceType` names or copying monolith rule graphs would hide misconfiguration.
Apps need an explicit per-`(connectionId, resourceType)` HTTP template before
remote Sync execution exists.

## Decision

1. Host table `fw_plugin_integration_sync_resource`, keyed by
   `(connection_id, resource_type)`, bound to an ACTIVE CONNECTION.
2. Required fields: `method` (`GET|POST|PUT|PATCH|DELETE`), `path` (must start
   with `/`, no scheme/authority/`..`). No soft defaults.
3. Gate actions on `APP.io.framework.integration/CONNECTION`:
   - `integration.connection.sync.resource.create`
   - `integration.connection.sync.resource.update` (revision-guarded)
   - `integration.connection.sync.resource.delete` (revision-guarded hard delete)
   - `integration.connection.sync.resource.get`
   - `integration.connection.sync.resource.list` — required `connectionId` +
     `limit` 1–200
4. Extend SPI `framework.integration.connection`; no second exclusive store.
5. This slice is **catalog only**. Sync LOCAL runner (ADR-0115) is unchanged;
   remote apply of templates is a later ADR.

## Non-goals

- Field mapping / transform graphs
- Remote Sync HTTP execution using templates
- Porting monolith rule/DSL graphs
- Query/header templates beyond method+path (headers ADR-0119; query ADR-0123)

## Consequences

- Apps declare how each `resourceType` maps to an HTTP endpoint explicitly.
- Future OUTBOUND Sync execution can fail closed when a template is missing.
