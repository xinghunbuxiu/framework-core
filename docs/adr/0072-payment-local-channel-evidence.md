# ADR-0072: Payment — LOCAL channel evidence on completion

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0064, ADR-0065, ADR-0066, ADR-0067

## Context

ADR-0066/0067 advance ACCEPTED → COMPLETED with a Host LOCAL noop and no
channel trade/refund id. Apps need durable channel evidence on the ledger before
real WeChat/Alipay SDKs exist, and runners need a replaceable channel port.

## Decision

1. Persist nullable evidence columns:
   - `fw_plugin_payment_order.channel_trade_id`
   - `fw_plugin_payment_refund.channel_refund_id`
2. Expand SPI complete methods to require non-blank evidence ids:
   - `markOrderCompleted(orderId, expectedRevision, channelTradeId)`
   - `markRefundCompleted(refundId, expectedRevision, channelRefundId)`
3. Host `PaymentChannelAdapter` (process-local):
   - default mode `framework.payment.channel.mode=local`
   - LOCAL charge/refund returns synthetic ids (`local_<orderId>` /
     `local_<refundId>`) without calling external networks
4. Completion runners: load account → adapter charge/refund → mark completed with
   evidence; adapter/mark failure → `FAILED` per row (unchanged fan-out policy).
5. Gate `payment.order.get` / `payment.refund.get` expose the evidence fields
   (nullable until COMPLETED).

## Non-goals

- WeChat/Alipay prepay, notify/callback, signature verify, settlement
  （回调驱动完成见 ADR-0086）
- Per-account channel credential live invoke
- Replacing ACCEPT ledger semantics

## Consequences

- COMPLETED orders/refunds carry LOCAL channel evidence Apps can poll.
- Later real channel adapters implement the same port and replace LOCAL ids；
  notify 模式由 App 验签后经 Gate 写入证据（ADR-0086）。
