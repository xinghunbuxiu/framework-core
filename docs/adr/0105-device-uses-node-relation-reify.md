# ADR-0105: Device USES — reify + materialize into `fw_node_relation`

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0101, ADR-0104, ADR-0057, ADR-0058

## Context

ADR-0101 deferred Core graph mirroring for device USES. ADR-0104 now requires
plugins to auto-materialize when projections are complete so Gate can see
`USES` edges.

## Decision

1. Device-owned `fw_plugin_device_use` remains **source of truth**.
2. Add nullable `relation_id UUID` on the USES row (mirror pointer).
3. Canonical edge: `USES`, `PLATFORM_ONLY`; source NodeType recommended
   `APP.io.framework.organization/UNIT` (or App unit equivalent); target
   `APP.io.framework.device/DEVICE`.
4. Gates:
   - `device.reify-scope` — write projections then auto-materialize (ADR-0104 §4)
   - `device.materialize-relation` — repair / rematerialize
   - `device.bind-scope` with `sourceNodeId` — project + auto-materialize
   - `device.unbind-scope` — disable USES and revoke Core mirror (ADR-0058)
5. Fail closed when UNIT (or source type) lacks outgoing `USES` → DEVICE.

## Non-goals

- Auto-creating UNIT/DEVICE Nodes
- OTA / command execution changes
- Organization JAR dependency from device

## Consequences

- Device bindings become visible on the Core node graph after reify.
- Install docs must ensure source NodeType admits `USES` → DEVICE.
