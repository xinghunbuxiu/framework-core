# ADR-0089: 支付 — 渠道退款执行 Gate

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0065, ADR-0067, ADR-0086, ADR-0087, ADR-0088

## 背景

`mode=channel` 下 runner 不调用 `PaymentChannelAdapter.refund`（ADR-0087）。
App 已能 `payment.refund.accept` 写入 ACCEPTED 账本，以及 `notify-complete` 旁路完结，
但仍缺「Framework 调渠道退款 API 并写入证据」的统一执行面，与预下单对称。

## 决定

### 1. Gate（EXTERNAL）

- `payment.refund.execute`：对 ACCEPTED 退款单，按订单账户 `channel` 调用渠道退款；
  成功后 revision-guarded `COMPLETED` + `channelRefundId`
- 前置：退款 `ACCEPTED`；关联订单须 `COMPLETED` 且已有 `channelTradeId`
- 保留 `payment.refund.notify-complete`（ADR-0086）作已验签/异步逃生舱

### 2. 渠道路径

| channel | API | 密钥 |
|---|---|---|
| ALIPAY | `alipay.trade.refund`（RSA2） | `apiSecretRef`=应用私钥 |
| WECHAT | `secapi/pay/refund`（API v2 + 商户证书 mTLS） | `apiSecretRef`=API key；`certificateSecretRef`=JSON `{"certPem","keyPem"}` |

`out_request_no` / `out_refund_no` 使用 Framework `refundId`；金额取退款 `amountMinor`
（微信另传原单 `total_fee`=订单 `amountMinor`）。

### 3. Host

`ChannelExecutingPaymentChannelAdapter.refund` 实现上述两渠道路径；失败 fail-closed，
不写 COMPLETED。

## 非目标

- 退款异步通知 ingest（微信退款结果通知）单独 Gate；查单 reconcile 见 ADR-0098
- 部分退款策略/多次退款汇总校验（账本允许多条 ACCEPTED；渠道侧自行拒单）
- 分账回退

## 后果

生产路径：`refund.accept` → `refund.execute` → `refund.get`；
App 不持渠道密钥明文，也不自调 OpenAPI。
