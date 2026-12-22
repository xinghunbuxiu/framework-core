# ADR-0149: Messaging 死信列表、人工重放与收件人校验

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0132

## Context

整改要求补齐模板/校验/重试/死信运维能力。EMAIL/SMS/PUSH 生产适配器仍 BLOCKED；本决策补齐 **Gate 级** 死信与收件人契约，不做模板引擎。

## Decision

1. `recipientRef` 必须为 `scheme:value`（如 `user:alice`、`email:a@b.c`、`phone:+86…`）。
2. Gate `messaging.message.list-failed`：列出 `FAILED`/`UNKNOWN`。
3. Gate `messaging.message.replay`：乐观锁将 `FAILED|UNKNOWN → ACCEPTED`，清 lock/error/provider 字段，供 Runner 再投递。
4. **非目标**：SMTP/SMS/Push 适配器、模板引擎、退订黑名单、速率限制 UI、自动无限重试。

## Consequences

- Messaging 运维死信可验证；外部渠道仍诚实 BLOCKED。
