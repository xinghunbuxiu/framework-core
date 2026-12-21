# ADR-0087: 支付统一执行模型 — App 配置、Framework 执行

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0038, ADR-0064, ADR-0072, ADR-0086

## 背景

enterprise（merchant-saas 点餐、enterprise-pay）的真实诉求是：App/运营配置收款账户
与密钥引用后，**由基础能力完成预下单、验签回调、退款**；App 主要展示与发起 Gate。
现有 LOCAL / notify-complete（App 自验签）不足以称为「支付插件做支付」。

## 决定

### 1. 职责划分（统一）

| 职责 | 归属 |
|---|---|
| 商户号、appId、notifyUrl、Secret ref、按门店选账户 | App / 运营写入支付账户材料 |
| JSAPI/Native 预下单、回调验签、完结账本、退款调用 | Framework 支付插件 + Host 渠道适配器 |
| 商品/桌台/页面 | App |

### 2. 渠道模式

- `local`：合成证据 + runner 自动完成（冒烟）
- `notify`：App 已验签后 `notify-complete`（自定义网关逃生舱）
- `channel`（本 ADR）：**Framework 执行渠道**；runner 不自动完成

### 3. Gate（EXTERNAL）

- `payment.order.prepay`：对 ACCEPTED 订单按账户 `channel` 预下单，返回客户端调起参数；
  订单仍为 ACCEPTED，直到回调完结
- `payment.channel.ingest-notify`：App/入口转发原始回调体 + `accountId`；Framework
  用账户密钥验签，提取 `orderId`/`channelTradeId` 后 `markOrderCompleted`
- 保留 `payment.order.notify-complete`（ADR-0086）供已验签旁路

### 4. Host 端口

扩展 `PaymentChannelAdapter`：

- `prepay(order, account, buyerRef, clientIp) → clientParamsJson + prepayId`
- `verifyNotify(account, rawBody) → orderId + channelTradeId`（失败 fail-closed）
- `charge`/`refund`：在 `channel` 模式下 runner 不调用；退款后续切片走显式 Gate

首渠道路径：**微信支付 API v2 JSAPI**（对齐点餐）；支付宝另 ADR。

### 5. 密钥

仅经 `framework.secret.material` 进程内 `resolvePlaintext`；不得出现在 Gate 响应。

## 非目标（本切片）

- 分账、合单（支付宝适配器见 ADR-0088；付款码被扫见 ADR-0093）
- Core 对外裸暴露无鉴权的公网回调 Controller（由 App/网关收 HTTP 再 ingest；后续可加）
- 把 enterprise-pay 整库迁入 Framework

## 后果

- App 开发路径：配账户 → accept → prepay → 展示调起 → 转发回调 ingest → 查 get
- Framework 成为可复用支付执行面；LOCAL/notify 仍可用于测试与逃生
