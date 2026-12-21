# ADR-0097: 支付 — channel H5 / APP 预下单

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0092

## 背景

ADR-0087/0092 覆盖小程序 JSAPI 与主扫 QR。移动端 H5 与原生 APP
调起仍缺同一 `payment.order.prepay` 扩展。

## 决定

### 1. Gate

`payMode` 枚举扩展：

| payMode | 微信 | 支付宝 | buyerRef |
|---|---|---|---|
| `H5` | unifiedorder `MWEB` → `mweb_url` | 本地签 `alipay.trade.wap.pay` → `payUrl` | 可空 |
| `APP` | unifiedorder `APP` → App 调起参数 | 本地签 `alipay.trade.app.pay` → `orderString` | 可空 |

既有 `JSAPI` / `QR` 不变。

### 2. 客户端参数

- 微信 H5：`{"mwebUrl":"...","tradeType":"MWEB"}`；`prepayId`=`mweb_url`
- 微信 APP：`{"appId","partnerId","prepayId","packageValue","nonceStr","timeStamp","sign","tradeType":"APP"}`
- 支付宝 H5：`{"payUrl":"<gateway>?…","tradeType":"WAP"}`；`prepayId` 取订单号
- 支付宝 APP：`{"orderString":"…","tradeType":"APP"}`；`prepayId` 取订单号

订单仍 `ACCEPTED`；完结仍走 `ingest-notify` / `sync-channel`。

## 非目标

- 分账、合单、刷脸
- 支付宝 WAP `return_url` 独立入参（本切片不强制；可用账户 `notifyUrl` 仅作异步通知）

## 后果

App：`prepay(payMode=H5|APP)` → 跳转/SDK 调起 → 回调 ingest。
