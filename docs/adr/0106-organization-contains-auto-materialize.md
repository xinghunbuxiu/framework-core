# ADR-0106: Organization CONTAINS — auto-materialize on bind-node

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0074, ADR-0104, ADR-0045

## Context

ADR-0074 left parent `CONTAINS` mirroring as an explicit Gate. After ADR-0104 made
plugin USES auto-materialize when projections are complete, organization hierarchy
edges should follow the same “Gate can see it” default once both UNIT Nodes are bound.

## Decision

1. ADR-0074 SoT / edge shape / revoke rules unchanged (`CONTAINS`, `PLATFORM_ONLY`,
   `parent_relation_id` on child).
2. **Trigger (default)**: after successful `organization.unit.bind-node`, Host
   auto-materializes when ready:
   - **Child bind**: child has `parentUnitId` and parent already has `frameworkNodeId`
     → materialize this child’s parent edge in the same transaction (fail closed if
     UNIT lacks `CONTAINS` → UNIT rule).
   - **Parent bind**: for each ACTIVE child that already has `frameworkNodeId`,
     materialize that child’s parent edge (same fail-closed rule).
3. If the other side’s Node is not yet bound, bind succeeds **without** writing a
   Core edge (not ready); later bind of the missing side completes the mirror.
4. Explicit `organization.unit.materialize-parent-relation` remains for repair /
   rematerialize (idempotent).

## Non-goals

- Auto-creating UNIT Nodes
- Changing payment USES ownership
- Auto-materialize on unit create without Node bind

## Consequences

- Hierarchy appears on the Core graph as soon as both parent and child Nodes exist.
- Install docs still require UNIT `CONTAINS` → UNIT before bind-node of both sides.
