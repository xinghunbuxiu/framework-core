# ADR-0098: 支付 — channel 退款查单 reconcile（refundquery / refund.query）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0089, ADR-0094

## 背景

ADR-0089 `refund.execute` 同步调用渠道；微信可能返回处理中，或网络中断后
账本仍为 ACCEPTED。需一次主动查单把已成功退款同步进账本，对称于订单
`sync-channel`（ADR-0094）。

## 决定

### 1. Gate

- `payment.refund.sync-channel`（EXTERNAL）
- 入参：`refundId`
- 退款已 `COMPLETED`：幂等返回 `refunded=true`
- 退款须为 `ACCEPTED`（其它状态 fail-closed）

### 2. 完结语义

| 渠道结果 | 账本 | Gate 输出要点 |
|---|---|---|
| 已退款成功（微信 `SUCCESS` / 支付宝 `REFUND_SUCCESS`） | `COMPLETED` + `channelRefundId` | `refunded=true` |
| 处理中（微信 `PROCESSING`） | 保持 `ACCEPTED` | `refunded=false`，`pending=true` |
| 关闭/失败等 | 保持 `ACCEPTED` | `refunded=false`，`pending=false`，`refundState` 透出 |
| 渠道通信/协议失败 | 不改状态（fail-closed） | — |

不在 Gate 内循环查单。

### 3. Host

`PaymentChannelAdapter.queryRefund(refund, order, account)`：
- 微信 `/pay/refundquery`
- 支付宝 `alipay.trade.fastpay.refund.query`

## 非目标

- Framework 内定时轮询退款
- 退款异步通知单独 Gate（仍可用 `notify-complete`）
- 分账回退

## 后果

路径：`refund.accept` → `refund.execute`（或中断后）→ `refund.sync-channel` → COMPLETED。
