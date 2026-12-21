# ADR-0086: 支付 — 回调驱动完成（对齐商户点餐/微信支付宝）

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0064, ADR-0065, ADR-0066, ADR-0067, ADR-0072

## 背景

merchant-saas 点餐与 enterprise-trade 的真实路径是：解析 WECHAT/ALIPAY 收款账户 →
渠道下单/预下单 → **渠道异步回调** 携带 `channel_trade_no` 后标记已支付。
Framework 现有 `framework.payment.channel.mode=local` 由 runner 自动把 ACCEPTED
推进到 COMPLETED，会与真实回调竞态，也不适合微信/支付宝 SDK 外置在 App 侧的组合模型（ADR-0038）。

## 决定

1. 渠道模式扩展：
   - `local`（默认）：保持 ADR-0072，runner 调用 `PaymentChannelAdapter` 写合成证据并完成
   - `notify`：runner **不**自动 drain；等待 Gate 回调完成动作
2. 新增 Gate（EXTERNAL；客户端认证 + 授权）：
   - `payment.order.notify-complete`：必填 `orderId`、`channelTradeId`、`expectedRevision`
   - `payment.refund.notify-complete`：必填 `refundId`、`channelRefundId`、`expectedRevision`
3. 完成语义仍走既有 SPI `markOrderCompleted` / `markRefundCompleted`（revision-guarded，
   证据非空）。
4. 渠道签名校验、预下单参数拼装留在 **App / 渠道网关**；Framework 只收已经过 App
   校验的证据 id（不嵌入微信/支付宝 SDK）。
5. `mode=notify` 时注册 fail-closed 的 `NotifyDrivenPaymentChannelAdapter`：若被误调用则抛错，
   防止静默走 LOCAL 合成 id。

## 非目标

- 微信/支付宝 SDK、证书验签、分账结算
- 在 Core 内接收原始渠道 HTTP 回调（由 App 转发 Gate）
- 修改 ACCEPTED 受理账本语义

## 后果

- 部署可按环境选择 LOCAL 冒烟或回调驱动生产路径。
- merchant-saas / yinian-care 可在验签后调用 `notify-complete` 写入渠道证据。
