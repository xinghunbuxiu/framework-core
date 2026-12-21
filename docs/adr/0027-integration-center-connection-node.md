# ADR-0027: Integration Center CONNECTION Node — first stub

- Status: Accepted for first stub
- Date: 2026-12-16
- Decision owners: Framework Core
- Relates to: ADR-0026

## Context

ADR-0026 delivered `APP.io.framework.integration/CONNECTOR` as a catalog of connector
types. Callers also need a place for **connection instances**: a specific use of a
connector against one external system, with a reference to how credentials are obtained.

Secrets must not live in Node attributes. A durable Secret/credential subsystem is not
yet a Framework Core capability for plugins. Creating a mutable Connection CRUD surface
without that store would encourage unsafe attribute storage.

## Decision

1. Integration Center contributes a second Host Node at install time:
   - contributionKey: `connection`
   - NodeType: `APP.io.framework.integration/CONNECTION`
   - Actions: `integration.connection.list`, `integration.connection.get`
2. First stub is a **read-only fixture catalog** (same delivery style as CONNECTOR):
   - Returns connection instances with `connectionId`, `connectorId`, `displayName`,
     and opaque `secretRef` (never secret material).
   - No create / update / delete / invoke / external I/O in this stub.
3. Ownership for this stub:
   - Fixture data is owned by the plugin package (code), not Core tables.
   - Durable connection rows and Secret resolution remain deferred until a reviewed
     Secret access contract exists for first-party plugins.
4. The `CONNECTION` NodeType must be ACTIVE in the Host catalog before install
   (same deploy/bootstrap rule as CONNECTOR).
5. `SYS/PLUGIN` remains the only administration surface for install/enable/disable.

## Consequences

- Installing or recovering the plugin provisions both CONNECTOR and CONNECTION Nodes.
- Callers can discover fixture connections and their `secretRef` handles without Core
  holding credentials.
- Later slices that mutate connections must introduce Secret-backed storage and must
  not place credentials in Node attributes.
- ADR-0028 delivers Core `SYS/SECRET` (handle register + managed material + in-process
  resolve). Mutable CONNECTION CRUD is the next Integration Center slice after that.
