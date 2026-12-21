# ADR-0057: Payment USES — materialize into `fw_node_relation`

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0037, ADR-0045, ADR-0051, ADR-0006

## Context

ADR-0051 projects `source_node_id` / `target_node_id` onto payment-owned USES rows but
does not write Core `fw_node_relation`. Apps that bind unit/account Framework Nodes still
need a Host path to mirror ACTIVE projected bindings into the Node graph once relation
rules exist.

## Decision

1. Payment-owned `fw_plugin_payment_account_use` remains **source of truth**.
2. Add nullable `relation_id UUID` on the USES row (mirror pointer; not authority).
3. Canonical edge: relation type `USES`, `declarerPolicy=PLATFORM_ONLY`,
   source NodeType recommended as `APP.io.framework.organization/UNIT`,
   target NodeType `APP.io.framework.payment/ACCOUNT`.
4. Gate `payment.account.materialize-relation`:
   - require ACTIVE binding with both projected node ids
   - require account `framework_node_id` equals `target_node_id`
   - Host calls platform-managed relation create (`USES`, declared by Platform Node)
   - persist returned relation id on the USES row (revision-guarded)
   - idempotent if `relation_id` already points at a live equivalent edge
5. Fail closed when source NodeType lacks an outgoing `USES` rule that admits the
   target type (install/runbook must pre-create UNIT with that rule).
6. Unbind / disable of payment USES revokes the Core relation mirror in ADR-0058.

## Non-goals

- Auto-creating UNIT/ACCOUNT Nodes per unit/account row
- Migrating historical USES without projected node ids
- Organization JAR dependency from payment

## Consequences

- Apps get Core graph visibility for payment USES after Node bind + reify
  (ADR-0104 amends trigger: reify / bind-with-source auto-materialize; explicit
  Gate remains for repair).
- Install docs must create UNIT NodeType with PLATFORM_ONLY `USES` → ACCOUNT.
