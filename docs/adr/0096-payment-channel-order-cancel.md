# ADR-0096: 支付 — channel 支付中撤销（reverse / trade.cancel）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0089, ADR-0093, ADR-0095

## 背景

ADR-0095 关单覆盖主扫未支付。付款码被扫返回 `USERPAYING` / `10003` 时，
顾客长时间未确认，收银需撤销进行中交易（微信 secapi `reverse`、支付宝
`alipay.trade.cancel`），而非仅 `closeorder`。

## 决定

### 1. Gate

- `payment.order.cancel-channel`（EXTERNAL）
- 入参：`orderId`
- 订单已 `FAILED`：幂等返回 `cancelled=true`
- 订单须为 `ACCEPTED`（`COMPLETED` fail-closed）

### 2. 完结语义

| 渠道结果 | 账本 | Gate 输出要点 |
|---|---|---|
| 撤销成功 | `FAILED` | `cancelled=true` |
| 不存在/已撤销（幂等） | `FAILED` | `cancelled=true` |
| 渠道报已支付 | 不改状态（fail-closed；应先 `sync-channel`） | — |
| 其它失败 | 不改状态（fail-closed） | — |

### 3. Host

`PaymentChannelAdapter.cancelOrder(order, account)`：
- 微信 `/secapi/pay/reverse`（需 `certificateSecretRef` 商户证书 mTLS，同退款）
- 支付宝 `alipay.trade.cancel`

## 非目标

- Framework 内自动定时撤销
- 分账、合单

## 后果

被扫 pending：`charge-code` →（超时）`cancel-channel` → `FAILED`；
或 `sync-channel` 确认已付后走完结。与 `close-channel` 并存：关单面向主扫未付，
撤销面向支付中被扫。
