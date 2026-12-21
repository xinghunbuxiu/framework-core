# ADR-0033: Payment Account Catalog Plugin

- Status: Accepted (partially superseded by ADR-0038 for account shape / resolve ladder)
- Date: 2026-12-16
- Decision owners: Framework Core
- Relates to: ADR-0028, ADR-0032, ADR-0038, PLUGIN_ECOSYSTEM_PLAN Payment

## Context

`enterprise-server-sdk` 的 `FrameworkPaymentAccount` / `FrameworkPaymentAccountClient` 依赖旧 Framework
`GET /api/payment/resolve`：按门店 → 商户 → 平台回落解析收款账户，密钥仅以
`apiSecretRef` / `certificateSecretRef` 句柄出现。

新 Framework 已有 Secret Center 与 Organization Directory 插件。支付能力应为一等插件，
控制面板可安装启用；不得把 `enterprise-pay` 订单/退款引擎或旧 `PaymentAccountService` 迁入 Core。

## Decision

1. 一等插件 `io.framework.payment` 贡献 `APP.io.framework.payment/ACCOUNT`。
2. 首片 Gate actions：
   - `payment.account.list` / `get` / `create` / `update` / `disable`
   - `payment.account.resolve`（门店 → 商户 → 平台回落，对齐 SDK 语义）
3. 持久记录（插件域新 schema）：
   - `accountId`, `displayName`, `accountType`（`PLATFORM` | `MERCHANT` | `STORE`）
   - `merchantUnitId`, `storeUnitId`（**不透明作用域 ID**，约定可与组织单元同值；支付插件不强制依赖组织插件）
   - `channel`（`WECHAT` | `ALIPAY`）, `merchantNo`, `channelAppId`, `notifyUrl`
   - `apiSecretRef`（必填）, `certificateSecretRef`（可选）, `ownerAppCode`
   - `status`, `revision`, 时间戳
   - 响应永不含明文材料
4. 创建/更新时通过 `SecretMaterialAccess.assertUsableByOwnerApp` 校验句柄。
5. 插件声明服务（声明 ≠ 授权）：
   - `framework.secret.material` / `1.0.0`
   - `framework.payment.account` / `1.0.0`
6. `resolve` 与作用域绑定规则在**支付插件**内实现；Host SPI 仅薄 CRUD/list。
   匹配顺序（同 channel；`channelAppId` 有值则优先精确匹配，否则接受空 channelAppId）：
   1. `STORE` + `storeUnitId`
   2. `MERCHANT` + `merchantUnitId`
   3. `PLATFORM`（merchant/store 为空）
7. **松耦合**：支付可独立安装。`merchantUnitId`/`storeUnitId` 为不透明作用域 ID；
   不强制依赖组织插件。`framework.payment.account` 仅可授予 `io.framework.payment`；
   Host 仅在该插件 ACTIVE 时注册 SPI，禁用时注销。

## Non-goals

- 迁入 `enterprise-pay` 下单/退款/回调验签实现
- 迁入旧 `/api/payment/**` HTTP 或 monolith `fw_payment_account` 表
- 强制依赖 Organization Directory / 跨插件强绑定
- 微信/支付宝直连 I/O（仍由 commonlib 网关执行，只消费本插件 resolve 出的句柄）

## Consequences

- App / `enterprise-sass-bridge` 可改为调 Gate `payment.account.resolve`，契约字段对齐 SDK record。
- 支付订单能力仍在业务 App 或后续 Payment 扩展 Node，不进 Core。
