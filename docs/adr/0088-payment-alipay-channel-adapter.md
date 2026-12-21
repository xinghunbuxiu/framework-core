# ADR-0088: 支付 — 支付宝 channel 适配器（小程序 trade.create）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0038, ADR-0072, ADR-0086, ADR-0087

## 背景

ADR-0087 已落地 `mode=channel` 与微信 API v2 JSAPI。enterprise 点餐路径同时依赖
支付宝小程序 `alipay.trade.create`（返回 `trade_no` 供客户端调起）与异步通知 RSA2 验签。
需在同一 Host 适配器上按账户 `channel=ALIPAY` 路由，保持「App 配置、Framework 执行」。

## 决定

### 1. 首切片能力

- 预下单：`alipay.trade.create`（OpenAPI，RSA2 应用私钥签名）
- 回调：`application/x-www-form-urlencoded` 异步通知；去掉 `sign`/`sign_type` 后按参数名升序拼待签串，
  用支付宝公钥做 SHA256withRSA 验签；仅 `TRADE_SUCCESS` / `TRADE_FINISHED` 完结
- Gate 不变：仍走 `payment.order.prepay` + `payment.channel.ingest-notify`

### 2. 账户材料映射

| 字段 | 含义 |
|---|---|
| `channelAppId` | 支付宝应用 `app_id` |
| `notifyUrl` | 异步通知 URL |
| `apiSecretRef` | 应用 RSA 私钥（PKCS#8 / PKCS#1 PEM 或裸 Base64） |
| `certificateSecretRef` | 支付宝公钥（验签必填） |
| `buyerRef`（prepay） | 买家 `buyer_id`（小程序用户 id） |

### 3. 客户端参数

预下单成功返回 JSON：`{"tradeNo":"<支付宝 trade_no>"}`；`prepayId` 取同值。
订单保持 ACCEPTED，直至 ingest-notify 写入 `channelTradeId=trade_no`。

### 4. 密钥

仅经 `framework.secret.material` 进程内 `resolvePlaintext`；不得出现在 Gate 响应。

## 非目标（本切片）

- 当面付 precreate/条码 pay、网页 pagePay、退款 Gate、证书模式（支付宝公钥证书）
- Core 对外裸公网回调 Controller
- 引入支付宝官方 SDK 依赖（纯 JDK HTTP + RSA）

## 后果

- `ChannelExecutingPaymentChannelAdapter` 同时支持 WECHAT / ALIPAY
- App 路径与微信对称：配账户 → accept → prepay → 展示 tradeNo → 转发回调 ingest
