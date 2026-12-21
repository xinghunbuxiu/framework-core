# ADR-0051: Payment account Node bind + USES node projection

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0038, ADR-0045

## Context

ADR-0045 lets organization units carry optional `framework_node_id` and recommends using
that id as payment `scopeRef`. Payment currently rejects UUID-shaped refs, and USES rows
cannot record Node endpoints. Writing into Core `fw_node_relation` still needs declared
UNIT→ACCOUNT relation rules on contributed NodeTypes.

## Decision

1. Extend `fw_plugin_payment_account` with nullable `framework_node_id` (opaque, max 64).
2. Gate: `payment.account.bind-node` / `payment.account.clear-node` (revision-guarded).
3. Relax `scopeRef` validation to accept dotted ids **or** UUID strings (max 128).
4. Extend `fw_plugin_payment_account_use` with nullable `source_node_id`, `target_node_id`.
5. `bindScope(scopeRef, accountId, sourceNodeId?)`:
   - If `sourceNodeId` present and account has `framework_node_id`, persist both node ids
     on the USES row (projection).
   - Otherwise leave node columns null (opaque binding only).
6. Gate `payment.account.reify-scope`: for an ACTIVE binding, require account
   `framework_node_id`, set `source_node_id` from input and `target_node_id` from account.
7. Payment-owned USES table remains **source of truth**. This slice does **not** write
   `fw_node_relation` (still blocked on NodeType relation rules).

## Non-goals

- Auto-creating Framework Nodes for accounts
- Migrating historical USES into `fw_node_relation`
- Organization JAR dependency from payment

## Consequences

- Apps can bind unit Node id as `scopeRef` and project both ends on the USES row.
- ADR-0057 mirrors ACTIVE projected rows into `fw_node_relation` via
  `payment.account.materialize-relation` once UNIT USES→ACCOUNT rules exist.
