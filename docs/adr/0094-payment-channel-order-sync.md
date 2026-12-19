# ADR-0094: 支付 — channel 查单 reconcile（orderquery / trade.query）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0092, ADR-0093

## 背景

ADR-0093 付款码被扫可返回 `pending`（用户输密码中）。收银端不应在 Gate
内长轮询；除等回调外，需要一次主动查单把渠道已支付结果同步进账本。
主扫 JSAPI/QR 在回调丢失时同样需要该逃生路径。

## 决定

### 1. Gate

- `payment.order.sync-channel`（EXTERNAL）
- 入参：`orderId`
- 订单已 `COMPLETED`：幂等返回 `paid=true`
- 订单须为 `ACCEPTED`（其它状态 fail-closed）

### 2. 完结语义

| 渠道结果 | 账本 | Gate 输出要点 |
|---|---|---|
| 已支付（微信 `SUCCESS` / 支付宝 `TRADE_SUCCESS`\|`TRADE_FINISHED`） | `COMPLETED` + `channelTradeId` | `paid=true` |
| 支付中（微信 `USERPAYING` / 支付宝 `WAIT_BUYER_PAY`） | 保持 `ACCEPTED` | `paid=false`，`pending=true` |
| 未支付 / 关闭等 | 保持 `ACCEPTED` | `paid=false`，`pending=false`，`tradeState` 透出 |
| 渠道通信/协议失败 | 不改状态（fail-closed 抛错） | — |

不在 Gate 内循环查单；App 按需再次调用。

### 3. Host

`PaymentChannelAdapter.queryOrder(order, account)` →
微信 `/pay/orderquery`、支付宝 `alipay.trade.query`。

## 非目标

- Framework 内定时/长轮询查单
- 关单（见 ADR-0095）、撤销（micropay reverse / trade.cancel）、分账

## 后果

收银路径：`accept` → `charge-code`/`prepay` →（pending 或丢回调时）
`sync-channel` → COMPLETED，或继续等 `ingest-notify`。
