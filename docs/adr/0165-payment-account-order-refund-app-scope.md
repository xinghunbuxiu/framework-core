# ADR-0165: Payment accountId / orderId / refundId 作用域为 APP 内唯一

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0033, ADR-0064, ADR-0065, ADR-0161, ADR-0163, ADR-0164

## Context

ADR-0161…0164 已收口 Storage / Integration / Reporting 的 APP 内 ID 与 CallerApp。
Payment 仍是全平台主键：`account_id` / `order_id` / `refund_id`。Gate 信任请求体
`ownerAppCode`，get/list/mutate 无 CallerApp 过滤 → 跨 App 行泄漏与 create `409`
存在性预言机。

## Decision

1. **`accountId` APP-local**：PK `(owner_app_code, account_id)`（列已存在，NOT NULL）。
2. **`orderId` / `refundId` APP-local**：加 `owner_app_code`；PK `(owner, order_id|refund_id)`；
   创建时从所属 Account 戳记 owner。
3. **FK**：order→account、refund→order、account_use→account 均带 owner。
4. **Gate 全部 CallerApp**；请求体 `ownerAppCode` 若出现须与 CallerApp 一致。
5. **冲突语义**：同 APP 重复 → 409；跨 APP 同名 → 各自成功。
6. **错主与不存在不可区分**。
7. **存量**：空 owner → `legacy.unscoped`；order/refund 从 account 回填。
8. **本 ADR 不含** Device/Messaging/Workflow 等（另立项）。

## Consequences

- Flyway V124；Host SPI find/list/mutate/append 带 owner；Runner 按戳记 owner 解析。
- 验收：跨 APP 同名 create 成功；错主 get/list/mutate ≡ 缺失。
