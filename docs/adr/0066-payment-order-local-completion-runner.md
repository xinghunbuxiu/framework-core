# ADR-0066: Payment — process-local LOCAL order completion runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0064, ADR-0061

## Context

ADR-0064 leaves orders in ACCEPTED with no transition. Apps need a Host-owned
process-local runner before channel charge APIs exist.

## Decision

1. Extend order status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.payment.account`:
   - `listAcceptedOrders(limit)`, `markOrderCompleted`, `markOrderFailed`.
3. Process-local runner `PaymentOrderCompletionRunner`:
   - only while `io.framework.payment` ACTIVE
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED` (no channel trade id in this slice)
   - mark failure → `FAILED` per order and continue
4. LOCAL means “accepted ledger advanced without channel charge”.
5. ADR-0072 attaches LOCAL channel trade ids via `PaymentChannelAdapter`.

## Non-goals

- WeChat/Alipay prepay, notify/callback, settlement

## Consequences

- ACCEPTED is no longer terminal while the payment plugin is ACTIVE.
- Channel evidence is added in ADR-0072.
