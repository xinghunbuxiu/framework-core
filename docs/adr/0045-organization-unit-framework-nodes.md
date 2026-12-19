# ADR-0045: Organization unit ↔ Framework Node binding

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0032, ADR-0037, ADR-0038, ADR-0044

## Context

ADR-0037 deferred writing payment USES into Core `fw_node_relation` until organization
units have Framework Node identities. Apps still need a stable way to attach a Node id
to a unit without forcing Core to auto-provision every unit as a Node on create.

## Decision

1. Extend `fw_plugin_organization_unit` with nullable `framework_node_id` (opaque UUID/string).
2. Gate on DIRECTORY:
   - `organization.unit.bind-node` / `organization.unit.clear-node` (revision-guarded)
3. Host does **not** create Framework Nodes in this slice. Callers (admin App / bootstrap)
   create the Node via existing Gate Node APIs, then bind the id.
4. Payment continues opaque `scopeRef` (ADR-0038). When a unit has `framework_node_id`,
   callers SHOULD prefer that id as `scopeRef` so bindings align with Node identity.
5. Automatic `fw_node_relation` USES materialization remains **out of this slice**: it
   requires UNIT/ACCOUNT NodeTypes with declared relation rules. Until then payment-owned
   `fw_plugin_payment_account_use` remains source of truth.

## Non-goals

- Auto-provision Node per unit on create
- Migrating historical payment USES rows into `fw_node_relation`
- Compile coupling between payment and organization plugins

## Consequences

- Unit Nodes are opt-in bindings; directory works without them.
- Apps can start using Node ids as payment scopeRefs immediately after bind-node.
- A later ADR can register relation rules and reify USES onto `fw_node_relation`.
