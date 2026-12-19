# ADR-0026: Integration Center Plugin — Node Contribution Boundary

- Status: Accepted for first slice
- Date: 2026-12-16
- Decision owners: Framework Core

## Context

Framework's domain model is Node-centric: identity, actions, authorization and lifecycle attach to Nodes. Plugins are delivery units. At install time the Host (Core) provisions stable Nodes for each contribution and atomically publishes their Gate/Auth entries.

`PluginNodeProvisioningService` already enforces that a plugin may contribute Nodes only under `APP.{pluginId}/*`. The ecosystem plan's `INTEGRATION/CONNECTOR` labels are conceptual capability names, not literal NodeType paths for plugin-owned contributions.

## Decision

1. Integration Center is a **first-party plugin** (`io.framework.integration`), not a Core subsystem and not a second management Node beside `SYS/PLUGIN`.
2. Capability is expressed as **contributed Nodes** registered onto the Host at install/enable. Callers invoke Gate actions on those Nodes; they do not "call the plugin JAR".
3. First slice contributes one Node:
   - contributionKey: `connector`
   - NodeType: `APP.io.framework.integration/CONNECTOR`
   - Actions: `integration.connector.list`, `integration.connector.get` (catalog stubs; no external I/O yet)
4. The `APP.io.framework.integration/CONNECTOR` NodeType must be ACTIVE in the Host catalog **before** install. Deploy/bootstrap owns type creation; the plugin package does not create NodeTypes itself.
5. Secrets, live connectors, webhooks and sync jobs are out of the CONNECTOR first slice.
   CONNECTION read-only fixture catalog is ADR-0027. Inbound webhook accept ledger is
   ADR-0107. Sync jobs remain deferred until they have a real ownership/lifecycle story.
6. Plugin depends only on `framework-api`. It must not depend on `framework-core`.

## Consequences

- Installing the plugin provisions a Host Node and publishes Gate entries; uninstall archives that Node and withdraws Gate.
- Conceptual "INTEGRATION/*" names in planning docs map to `APP.io.framework.integration/*` contribution types unless a future ADR introduces platform-owned shared types.
- `SYS/PLUGIN` remains the only administration surface for install/enable/disable of this plugin.
