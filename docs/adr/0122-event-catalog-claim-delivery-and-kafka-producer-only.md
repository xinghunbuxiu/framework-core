# ADR-0122: Event Center — 类型目录、claim 投递与 Kafka 仅生产者

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0035, ADR-0040, ADR-0042, ADR-0070

## Context

事件目录曾硬编码仅 `framework.ping`；投递 Runner 在副作用成功后再写 ledger，
进程崩溃会导致重复副作用；Kafka/Redpanda 配置易被误解为完整 broker 支持。

## Decision

1. **受控类型目录**表 `fw_plugin_event_type`（seed：`framework.ping`）。
   - Gate `event.type.list|get|register`；publish / subscription.create 必须命中 ACTIVE 类型。
   - 类型含 `schemaVersion`、可选 `retentionDays`；publish 可附带 `producerRef` /
     `occurredAt` / `correlationId` / `schemaVersion`（落 outbox 列）。
2. **投递语义：至少一次**。Runner 对每个 `(eventId, subscriptionId)`：
   - `claimDelivery` 先写入 `CLAIMED`（唯一约束保留）；
   - 若已 `DELIVERED` → 跳过副作用；
   - 若 `CLAIMED`/`FAILED` → 允许重试副作用（消费者须自身幂等）；
   - 副作用后 `completeDelivery` 记 `DELIVERED` 或 `FAILED`。
3. **Outbox 重试**：总线/扇出异常时 `scheduleRetryOrFail`（指数退避，
   `framework.event.outbox.max-attempts`，默认 5）后仍失败则 outbox `FAILED`。
4. **Kafka/Redpanda**：`framework.event.bus.mode=kafka` **仅生产者**；不宣传 consumer
   group、offset/ack、重平衡。进程内 fan-out 仍是订阅主路径。

## Non-goals

- 人工重放 UI / 死信管理台
- Kafka consumer 实现
- 强制改写 gate 消费者输入信封（仍按 ADR-0070 传原始 payload）

## Consequences

- 目录可扩展且受控；未知类型 fail-closed。
- 崩溃后已成功记账的投递不会重复副作用；未 complete 的 CLAIMED 可能重复调用消费者。
- 文档与状态板须将 Kafka 标为 PARTIAL（producer-only）。
