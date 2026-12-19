# ADR-0099: 支付 — channel 对账单下载（downloadbill / bill.downloadurl.query）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088

## 背景

对账需要按日拉取渠道账单。微信 V2 `downloadbill` 同步返回 CSV 正文；
支付宝 `alipay.data.dataservice.bill.downloadurl.query` 返回限时下载 URL。
App 不应持有渠道密钥，故由 Framework 在 `mode=channel` 下代调。

## 决定

### 1. Gate

- `payment.account.download-bill`（EXTERNAL）
- 入参：`accountId`、`billDate`（`yyyy-MM-dd`）、可选 `billType`
- 账户须 ACTIVE；渠道仅 `WECHAT` / `ALIPAY`
- 不写订单/退款账本；纯代调

### 2. 输出语义

| 渠道 | delivery | 字段 |
|---|---|---|
| 微信 | `CONTENT` | `content` = CSV 文本 |
| 支付宝 | `URL` | `downloadUrl` = 渠道返回的下载地址 |

`billType` 透传渠道语义：
- 微信默认 `ALL`（亦支持 `SUCCESS` / `REFUND` / `RECHARGE_REFUND`）
- 支付宝默认 `trade`（亦支持 `signcustomer` 等渠道文档值）

渠道通信/协议失败 fail-closed，不返回部分内容。

### 3. Host

`PaymentChannelAdapter.downloadBill(account, billDate, billType)`：
- 微信 `/pay/downloadbill`
- 支付宝 `alipay.data.dataservice.bill.downloadurl.query`

## 非目标

- Framework 持久化账单文件或对象存储
- 定时拉取 / 自动对账差异
- 微信资金账单（`downloadfundflow`）→ 见 ADR-0100
- 分账 / 合单对账

## 后果

运营/App 可经 Gate 按账户+日期取账单正文或下载链，密钥仍只经 Secret 进程内解析。
