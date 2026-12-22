# ADR-0145: Workflow MESSAGE 节点投递 Messaging

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0133, ADR-0132

## Context

Workflow→Messaging 曾为 NOT WIRED。需最小可验证接线，不绕过 Gate/独占 SPI。

## Decision

1. 图节点类型增加 `MESSAGE`。
2. `actionId` = Messaging `channelId`（必填）；`assigneeRef` = `recipientRef`（必填）。
3. 执行时经 `framework.messaging.channel.appendAccepted`；须 Messaging 插件 ACTIVE。
4. 消息 `subject=workflow:{instanceId}`，`bodyJson`=当前上下文。
5. 实际投递仍由 Messaging Runner（IN_APP / fail-closed）完成。
6. **非目标**：模板、多渠道节点、等待回执再续跑。

## Consequences

- Workflow→Messaging 变为 PARTIAL（MESSAGE 节点）。
