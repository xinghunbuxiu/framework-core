# ADR-0132: Messaging Provider 真实发送与回执

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0052, ADR-0059

## Context

ADR-0059 的 `MessagingDeliveryRunner` 将 ACCEPTED 直接标为 DELIVERED（noop），不符合
批次 B「Runner 必须有真实副作用」要求。外部 EMAIL/SMS/PUSH 尚无凭证合同时不得伪造成功。

## Decision

1. **状态机**：`ACCEPTED → SENDING → SENT|DELIVERED|FAILED|UNKNOWN`。
2. **领取**：`claimSending` 写 `locked_until` 并将状态改为 SENDING。
3. **Provider 端口** `MessagingDeliveryProvider.send(message, channel)`：
   - `IN_APP`：写入 `fw_plugin_messaging_inbox`，返回 `DELIVERED`（进程内可达即送达）。
   - `EMAIL`/`SMS`/`PUSH`：无外部适配器/凭证时返回 `FAILED` 并标明 BLOCKED，**禁止**标 DELIVERED。
4. **回执**：`fw_plugin_messaging_receipt`；`(messageId, providerRef, outcome)` 幂等；
   Gate `messaging.message.receipts` / `messaging.inbox.list`。
5. Runner 仅在 Messaging 插件 ACTIVE 时工作；单实例 poll（ADR-0013）。

## Non-goals

- SMTP/SMS/Push 生产适配器与 Webhook 签名（后续渠道 ADR）
- 模板引擎、退订黑名单、速率限制 UI
- 多实例分布式投递

## Consequences

- EMAIL/SMS/PUSH 在未配置 Provider 时会进入 FAILED（诚实 BLOCKED），不再假成功。
- IN_APP 可通过 inbox 查询验证真实投递副作用。
- ADR-0059 的 LOCAL noop 被本决策取代。
