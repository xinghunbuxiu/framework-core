# ADR-0064: Payment — durable order accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0038, ADR-0052

## Context

Payment Account ships materials + USES only. Apps need durable “order accepted”
evidence before channel SDKs / webhooks exist, mirroring Messaging send-accept.

## Decision

1. Keep ownership on `io.framework.payment` / `ACCOUNT` Gate + SPI
   `framework.payment.account` (expand contract in place).
2. Host table `fw_plugin_payment_order`:
   - `order_id`, `account_id`, `amount_minor`, `currency` (ISO-4217),
     optional `subject`, opaque `biz_ref`, `payload_json`,
     `status` ACCEPTED | FAILED, `revision`, timestamps
3. Gate `payment.order.accept`:
   - require ACTIVE account
   - append ACCEPTED row; return `{ accepted, orderId, accountId, status }`
   - do **not** call WeChat/Alipay or write channel trade ids
4. Gate `payment.order.get` by `orderId`.
5. Process-local LOCAL completion runner is ADR-0066; ACCEPTED is no longer terminal
   while the payment plugin is ACTIVE.

## Non-goals

- Prepay/native/JSAPI protocols, notify/callback, refund (ADR-0065), settlement

## Consequences

- Apps can record intent-to-charge without installing channel SDKs.
- A later runner can transition ACCEPTED → PAID/FAILED with channel evidence.
