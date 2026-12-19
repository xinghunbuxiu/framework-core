# ADR-0104: Plugin USES → `fw_node_relation` materialization protocol

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0038, ADR-0051, ADR-0057, ADR-0058, ADR-0101, ADR-0105

## Context

Payment already mirrors plugin-owned USES into Core `fw_node_relation` via an
explicit `materialize-relation` Gate (ADR-0057). Device and future plugins need
the same lifecycle so Gate graph visibility stays consistent. Leaving trigger /
SoT / revoke rules per-plugin invites orphan edges and silent skips.

## Decision (protocol)

1. **Source of truth**: plugin-owned USES / binding table. Core `fw_node_relation`
   is a **mirror only**. Nullable `relation_id` on the USES row is a pointer, not
   authority.
2. **Preconditions** (fail closed):
   - binding `ACTIVE`
   - both `source_node_id` and `target_node_id` projected
   - target resource `framework_node_id` equals `target_node_id`
   - source NodeType has an outgoing rule admitting `USES` → target NodeType
3. **Canonical edge**: `relationType=USES`, `declarerPolicy=PLATFORM_ONLY`,
   declared by Platform Node. Plugins MUST NOT invent alternate relation types
   for this mirror.
4. **Trigger (default)**: when projections become complete on an ACTIVE binding —
   typically Gate `*.reify-scope`, and `*.bind-scope` when `sourceNodeId` is
   supplied — Host **automatically materializes** in the same transaction.
   Explicit `*.materialize-relation` remains for repair / rematerialize.
5. **Idempotency**: if `relation_id` already points at a live equivalent `USES`
   edge (same source/target), reuse it (no new edge). Missing / incompatible
   mirror → create and update `relation_id` (revision-guarded).
6. **Revoke**: `*.unbind-scope` (and equivalent disable of the USES row) MUST
   revoke the platform-managed mirror when `relation_id` is set (ADR-0058
   semantics; idempotent). Keep `relation_id` as audit pointer on the DISABLED row.
7. **Install / uninstall**: plugin install only prepares capability + NodeType
   rules; it does **not** write instance edges. Plugin uninstall does **not**
   imply automatic USES cleanup; callers use unbind / plugin-specific cleanup.
8. **No opt-out of graph after reify**: once projections are written via reify
   (or bind-with-source), materialization is required for success. Callers that
   need bind-without-graph omit `sourceNodeId` and skip reify.

## Payment amendment

ADR-0057’s explicit-only trigger is amended: `payment.account.reify-scope`
(and bind-scope with `sourceNodeId`) auto-materialize per §4. Explicit
`payment.account.materialize-relation` stays.

## Non-goals

- Auto-creating source/target Nodes
- Migrating historical USES without projections
- Cross-plugin JAR dependencies for materialize
- Treating plugin install/uninstall as graph mutate

## Consequences

- Gate can rely on Core graph edges after reify without a second call.
- Device (ADR-0105) and later plugins reuse this protocol verbatim.
- Install runbooks must still pre-create NodeType `USES` rules.
