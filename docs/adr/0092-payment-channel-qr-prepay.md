# ADR-0092: 支付 — channel 扫码预下单（微信 Native / 支付宝 precreate）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0089

## 背景

ADR-0087/0088 已覆盖小程序调起（微信 JSAPI / 支付宝 `trade.create`）。
enterprise 门店收银还依赖主扫二维码：微信 `NATIVE`（`code_url`）、支付宝
`alipay.trade.precreate`（`qr_code`）。需在同一 `payment.order.prepay` 上扩展。

## 决定

### 1. Gate 入参

`payment.order.prepay` 增加可选 `payMode`：

| payMode | 默认 | 微信 | 支付宝 | buyerRef |
|---|---|---|---|---|
| `JSAPI` | 是 | unifiedorder JSAPI | `trade.create` | 必填（openId / buyer_id） |
| `QR` | 否 | unifiedorder NATIVE | `trade.precreate` | 忽略 |

`clientIp`：微信两侧建议传入；缺省 `127.0.0.1`。

### 2. 客户端参数

- 微信 QR：`{"codeUrl":"<weixin://...>","tradeType":"NATIVE"}`；`prepayId` 取 `code_url` 摘要或原串（稳定非空）
- 支付宝 QR：`{"qrCode":"<https://...>", "tradeType":"PRECREATE"}`；`prepayId` 取 `qr_code`

订单仍保持 ACCEPTED，完结仍走 `ingest-notify`。

### 3. 非目标

- 付款码被扫（`micropay` / `alipay.trade.pay`）→ 见 ADR-0093
- H5 / APP 调起 → 见 ADR-0097
- 合单、分账

## 后果

App 收银页：`accept` → `prepay(payMode=QR)` → 展示二维码 → 转发回调 ingest。
