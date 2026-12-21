# ADR-0093: 支付 — channel 付款码被扫（micropay / trade.pay）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0089, ADR-0092

## 背景

ADR-0092 覆盖主扫二维码。enterprise 门店收银还依赖被扫：顾客出示付款码，
收银端提交 `auth_code`，微信 `/pay/micropay` 或支付宝 `alipay.trade.pay`
（`scene=bar_code`）。需由 Framework 执行并按结果完结账本。

## 决定

### 1. Gate

- `payment.order.charge-code`（EXTERNAL）
- 入参：`orderId`、`authCode`、可选 `clientIp`
- 订单须 `ACCEPTED`；账户按订单绑定

### 2. 完结语义

| 渠道结果 | 账本 | Gate 输出要点 |
|---|---|---|
| 同步成功（含 `transaction_id` / `trade_no`） | `COMPLETED` + `channelTradeId` | `paid=true` |
| 用户支付中（微信 `USERPAYING` / 支付宝 `10003` 等） | 保持 `ACCEPTED` | `paid=false`，`pending=true` |
| 其它失败 | 不改状态（fail-closed 抛错） | — |

不在 Gate 内长轮询（避免阻塞）；`pending` 时 App 可等 `ingest-notify`、调用
`payment.order.sync-channel`（ADR-0094）或稍后重试（已 COMPLETED 则幂等返回）。

### 3. Host

`PaymentChannelAdapter.chargeCode(order, account, authCode, clientIp)`。

## 非目标

- Framework 内 15 秒轮询查单
- 分账、合单、刷脸

## 后果

收银路径：`accept` → `charge-code` → 成功即 COMPLETED，或 pending 后走
`sync-channel` / 回调。
