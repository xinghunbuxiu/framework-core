# ADR-0146: Event Outbox 死信列表与人工重放

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0129

## Context

ADR-0129 将「人工重放 UI / 死信管理台」列为非目标；整改清单要求完成失败终态后的可运维重放。本决策补齐 **Gate 级** 死信查询与重放，不做独立 UI。

## Decision

1. Gate `event.outbox.list-failed`：列出 `status=FAILED` 的 outbox 行（含 `attemptCount`/`lastError`）。
2. Gate `event.outbox.replay`：乐观锁将 `FAILED → PENDING`，`attempt_count=0`，`next_attempt_at=now`，清空 `last_error`。
3. 重放后由现有 Runner 再次投递；语义仍为至少一次；消费者须幂等。
4. **非目标**：独立运维 UI、自动死信归档、Kafka consumer、按 delivery 行单独重放（delivery `FAILED`/`CLAIMED` 已由 claim 重试）。

## Consequences

- Event 人工重放/死信从 PARTIAL 升为 **PARTIAL→接近 DONE**（Gate 可运维；无 UI）。
- ADR-0129 non-goal「死信管理台」收窄为「无 UI」；Gate 动作以本 ADR 为准。
