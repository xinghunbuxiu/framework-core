# ADR-0067: Payment — process-local LOCAL refund completion runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0065, ADR-0066

## Context

ADR-0065 leaves refunds in ACCEPTED with no transition. Apps need a Host-owned
process-local runner before channel refund APIs exist.

## Decision

1. Extend refund status: `ACCEPTED` | `COMPLETED` | `FAILED`.
2. Expand SPI `framework.payment.account`:
   - `listAcceptedRefunds(limit)`, `markRefundCompleted`, `markRefundFailed`.
3. Process-local runner `PaymentRefundCompletionRunner`:
   - only while `io.framework.payment` ACTIVE
   - poll ACCEPTED batch; LOCAL noop → `COMPLETED` (no channel refund id in this slice)
   - mark failure → `FAILED` per refund and continue
4. LOCAL means “accepted ledger advanced without channel refund”.
5. ADR-0072 attaches LOCAL channel refund ids via `PaymentChannelAdapter`.

## Non-goals

- Channel refund APIs, notify/callback, settlement reverse

## Consequences

- ACCEPTED is no longer terminal while the payment plugin is ACTIVE.
- Channel evidence is added in ADR-0072.
