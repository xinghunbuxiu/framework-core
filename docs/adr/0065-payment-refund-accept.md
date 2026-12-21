# ADR-0065: Payment — durable refund accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0064

## Context

ADR-0064 records order accept only. Apps also need durable “refund accepted”
evidence before channel refund APIs exist.

## Decision

1. Keep ownership on `io.framework.payment` / same SPI
   `framework.payment.account`.
2. Host table `fw_plugin_payment_refund`:
   - `refund_id`, `order_id`, `amount_minor`, optional `reason`,
     `payload_json`, `status` ACCEPTED | FAILED, `revision`, timestamps
3. Gate `payment.refund.accept`:
   - require existing order (any status; ledger does not assert PAID yet)
   - append ACCEPTED row; return `{ accepted, refundId, orderId, status }`
   - do **not** call channel refund APIs
4. Gate `payment.refund.get` by `refundId`.
5. Process-local LOCAL completion runner is ADR-0067; ACCEPTED is no longer terminal
   while the payment plugin is ACTIVE.

## Non-goals

- Partial/full channel refunds, notify/callback, settlement reverse

## Consequences

- Apps can record intent-to-refund without channel SDKs.
- A later runner can transition ACCEPTED → REFUNDED/FAILED with channel evidence.
