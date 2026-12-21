# ADR-0029: Integration CONNECTION — dynamic create/update/delete

- Status: Accepted
- Date: 2026-12-16
- Decision owners: Framework Core
- Relates to: ADR-0026, ADR-0027, ADR-0028

## Context

ADR-0027 shipped a read-only CONNECTION fixture catalog. Operators and Apps now need
to **create** connection instances at runtime, binding a connector type to an opaque
`secretRef` from Secret Center (ADR-0028).

The previous monolith Integration Center mixed connections with merchant/store scope,
auth_type enums, webhook/rule graphs, and large service surfaces. That model must **not**
be copied into this Framework. CONNECTION here is a new Node-centric capability with a
minimal durable record.

## Decision

1. Mutable CONNECTION remains a contribution of first-party plugin
   `io.framework.integration` (`APP.io.framework.integration/CONNECTION`). It is not a
   Core `SYS/*` Node and not a port of the monolith IntegrationService.
2. Gate actions (in addition to list/get):
   - `integration.connection.create`
   - `integration.connection.update`
   - `integration.connection.delete` (revision-guarded soft disable)
3. Durable record shape (plugin-owned domain; Host DB only as shared first-party store):
   - `connectionId`, `connectorId`, `displayName`, opaque `secretRef`, `ownerAppCode`,
     `status`, `revision`, timestamps
   - No merchant/store columns, no plaintext credentials, no monolith auth_type /
     endpoint dump into this first mutable slice
4. `secretRef` must be a registered ACTIVE Secret Center handle. Binding checks
   `SecretMaterialAccess.assertUsableByOwnerApp(secretRef, ownerAppCode)`.
5. `connectorId` must exist in the CONNECTOR catalog contributed by the same plugin.
6. Plugin declares Framework services (grant required; declaration ≠ grant):
   - `framework.secret.material` / `1.0.0`
   - `framework.integration.connection` / `1.0.0` (store SPI; implementation in Core
     for this first-party plugin’s table, not a generic Core “Integration Center”;
     registered in-process only while `io.framework.integration` is ACTIVE)
7. Fixture `demo.http.rest` is removed from code; seed one demo row only if useful for
   install smoke, using the **new** record shape—not monolith sample SQL.

## Non-goals

- Porting monolith `fw_integration_*` schemas, rules, mappings, webhooks, or invoke logs
- Live external HTTP invoke / OAuth token refresh on CONNECTION
- Core-owned business APIs that bypass the CONNECTION Node Gate

## Consequences

- Callers create connections through Gate with opaque `secretRef` only.
- Secret material stays in `SYS/SECRET`; CONNECTION stores handles only.
- Future Webhook/Sync Nodes get their own ADRs and schemas; they do not inherit
  monolith tables by default.
