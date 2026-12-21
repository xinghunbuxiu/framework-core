# ADR-0058: Payment USES unbind revokes Core relation mirror

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0057

## Context

ADR-0057 materializes payment USES into `fw_node_relation` but left unbind without
revoking the Core edge, risking stale ACTIVE graph edges after payment SoT is DISABLED.

## Decision

1. On Gate `payment.account.unbind-scope`, after disabling the payment USES row:
   - if `relation_id` is set, Host attempts platform-managed revoke of that relation
   - already REVOKED/EXPIRED or missing relation → success (idempotent)
   - non-platform-declared edges fail closed (do not silently leave payment DISABLED)
2. Keep `relation_id` on the DISABLED use row as audit pointer to the revoked edge.
3. Payment USES table remains source of truth; Core relation remains a mirror only.

## Non-goals

- Cascading revoke when account/unit Nodes are deleted
- Re-activating a previously revoked mirror without a new `materialize-relation`

## Consequences

- Unbind no longer leaves ACTIVE `USES` edges behind after materialization.
- Rematerialize after re-bind creates a new Core relation id.
