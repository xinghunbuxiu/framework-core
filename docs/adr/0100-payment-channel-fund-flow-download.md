# ADR-0100: 支付 — channel 资金账单下载（downloadfundflow / bill.downloadurl.query）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0099

## 背景

ADR-0099 覆盖交易对账单。资金侧还需按日拉取资金流水：微信 V2
`downloadfundflow` 同步返回 CSV；支付宝仍走
`alipay.data.dataservice.bill.downloadurl.query`，默认 `bill_type=signcustomer`
（账务/资金业务账单）。密钥仍只应由 Framework 在 `mode=channel` 下解析。

## 决定

### 1. Gate

- `payment.account.download-fund-flow`（EXTERNAL）
- 入参：`accountId`、`billDate`（`yyyy-MM-dd`）、可选 `billType`
- 账户须 ACTIVE；渠道仅 `WECHAT` / `ALIPAY`
- 不写订单/退款账本；纯代调；与 `download-bill` 并列，不合并入参

### 2. 输出语义

| 渠道 | delivery | 字段 |
|---|---|---|
| 微信 | `CONTENT` | `content` = CSV 文本 |
| 支付宝 | `URL` | `downloadUrl` = 渠道返回的下载地址 |

`billType` 透传渠道语义：
- 微信 → `account_type`，默认 `Basic`（亦支持 `Operation` / `Fees`）
- 支付宝 → `bill_type`，默认 `signcustomer`

渠道通信/协议失败 fail-closed。

### 3. Host

`PaymentChannelAdapter.downloadFundFlow(account, billDate, billType)`：
- 微信 `/pay/downloadfundflow`
- 支付宝 `alipay.data.dataservice.bill.downloadurl.query`（默认 signcustomer）

## 非目标

- Framework 持久化账单或自动对账差异
- 微信 `tar_type` 压缩包形态、分账账单专用接口
- 定时拉取

## 后果

运营可按账户+日期取资金流水正文或下载链；交易账单仍走 ADR-0099。
