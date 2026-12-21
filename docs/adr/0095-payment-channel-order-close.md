# ADR-0095: 支付 — channel 关单（closeorder / trade.close）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0092, ADR-0093, ADR-0094

## 背景

收银超时、顾客放弃或主扫二维码过期时，需关闭渠道侧未支付交易，
并将账本从 `ACCEPTED` 收尾为 `FAILED`，避免悬挂。

## 决定

### 1. Gate

- `payment.order.close-channel`（EXTERNAL）
- 入参：`orderId`
- 订单已 `FAILED`：幂等返回 `closed=true`
- 订单须为 `ACCEPTED`（`COMPLETED` 等 fail-closed，禁止关已支付）

### 2. 完结语义

| 渠道结果 | 账本 | Gate 输出要点 |
|---|---|---|
| 关单成功 | `FAILED` | `closed=true` |
| 渠道报已关闭/不存在（幂等关） | `FAILED` | `closed=true` |
| 渠道报已支付 | 不改状态（fail-closed 抛错；应先 `sync-channel`） | — |
| 其它失败 | 不改状态（fail-closed 抛错） | — |

### 3. Host

`PaymentChannelAdapter.closeOrder(order, account)`：
- 微信 `/pay/closeorder`
- 支付宝 `alipay.trade.close`

## 非目标

- 微信 micropay `reverse` / 支付宝 `trade.cancel`（支付中撤销；见 ADR-0096）
- 分账、合单

## 后果

收银收尾：`accept` → `prepay`/`charge-code` →（放弃）`close-channel` → `FAILED`；
或先 `sync-channel` 确认未支付再关。
