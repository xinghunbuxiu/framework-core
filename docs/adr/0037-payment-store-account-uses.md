# ADR-0037: Payment — STORE USES ACCOUNT binding

- Status: Accepted (column rename + resolve ladder superseded by ADR-0038)
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0033, ADR-0038

## Context

ADR-0033 stored optional `storeUnitId` on STORE-typed payment accounts and resolved
store→merchant→platform by scanning account rows. Callers asked for relation-shaped
bindings (opaque IDs in a Host relation table) instead of encoding the only bind path as
a column on the account row. Per-unit Framework Nodes are not yet provisioned for every
organization unit; until then the binding lives in a payment-owned relation table.

## Decision

1. Host table `fw_plugin_payment_account_use`:
   - `store_unit_id`, `account_id`, `status`, `revision`, timestamps
   - unique active pair `(store_unit_id, account_id)`
2. Extend `framework.payment.account` SPI (same exclusive owner `io.framework.payment`):
   - `bindStore(storeUnitId, accountId)`
   - `unbindStore(storeUnitId, accountId, expectedRevision)`
   - `listBindingsByStore(storeUnitId)`
3. Gate actions on ACCOUNT Node:
   - `payment.account.bind-store`
   - `payment.account.unbind-store`
   - `payment.account.list-bindings`
4. `payment.account.resolve` for a store prefers ACTIVE USES bindings targeting ACTIVE
   accounts for the channel; if none, falls back to legacy `store_unit_id` column match
   (explicit precedence; not a silent default — documented and tested).
5. No dependency on the organization plugin JAR; `store_unit_id` remains an opaque ID.

## Non-goals

- Provisioning one Framework Node per STORE/ACCOUNT row in this slice
- Writing into Core `fw_node_relation` until unit Nodes exist
- Strong compile-time coupling to `io.framework.organization`

## Consequences

- Bindings are queryable relation rows owned by payment.
- Later migration can reify USES onto `fw_node_relation` when unit Nodes are introduced.
