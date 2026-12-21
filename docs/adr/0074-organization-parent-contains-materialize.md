# ADR-0074: Organization — materialize parent CONTAINS into `fw_node_relation`

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0032, ADR-0045, ADR-0057, ADR-0006

## Context

ADR-0045 binds optional Framework Node ids to organization units but does not
mirror the directory parent edge into Core `fw_node_relation`. Payment USES
materialization (ADR-0057) already covers account scope; Apps also need an
opt-in path to expose unit hierarchy on the Node graph when both parent and
child Nodes exist.

## Decision

1. Organization directory remains **source of truth** for parent/child (`parent_unit_id`).
2. Add nullable `parent_relation_id UUID` on `fw_plugin_organization_unit` (mirror
   pointer on the **child** row; not authority).
3. Canonical edge: relation type `CONTAINS`, `declarerPolicy=PLATFORM_ONLY`,
   source/target NodeType `APP.io.framework.organization/UNIT`.
4. Gate `organization.unit.materialize-parent-relation`:
   - require ACTIVE child with `parentUnitId`
   - require both parent and child `frameworkNodeId`
   - Host creates platform-managed `CONTAINS` (parent → child)
   - persist relation id on the child row (revision-guarded)
   - idempotent if pointer already matches a live equivalent edge
5. `organization.unit.clear-node` / `disable` on the child revokes the Core
   relation mirror idempotently (same spirit as ADR-0058).
6. Fail closed when UNIT NodeType lacks an outgoing `CONTAINS` → UNIT rule.

## Non-goals

- Auto-provision Nodes per unit
- Auto-materialize on every create/bind
- Payment USES ownership (still payment plugin)

## Consequences

- Apps get Core graph visibility for org hierarchy after both sides bind Nodes
  (ADR-0106 amends trigger: bind-node auto-materializes when ready; explicit Gate
  remains for repair).
- Install docs must declare UNIT `CONTAINS` → UNIT (`PLATFORM_ONLY`).
