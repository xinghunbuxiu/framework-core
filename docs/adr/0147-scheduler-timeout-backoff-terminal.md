# ADR-0147: Scheduler 触发超时、失败退避与终态禁用

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0131

## Context

ADR-0131 将超时取消与指数退避标为后续。整改要求补齐：超时、取消、失败重试/退避、失败终态。

## Decision

1. **超时**：`framework.scheduler.fire-timeout-seconds`（默认 30）内完成 Event/Gate 触发；超时 → run FAILED。
2. **退避**：FAILED 后 `next_run_at = now + min(300, 2^failures)` 秒，不立刻按 cron 推进。
3. **连续失败终态**：列 `consecutive_failures`；达到 `framework.scheduler.max-consecutive-failures`（默认 5；0=永不）→ 任务 `DISABLED`。
4. **取消**：`scheduler.job.disable` 清 `locked_until`，取消进行中租约与后续调度。
5. **成功**：`consecutive_failures` 归零；`next_run_at` 按 cron。

## Non-goals

- 跨实例取消传播、中断正在跑的外部 HTTP（仅等待超时）
- 手动 trigger-now
- 独立 cancel Action（disable 即取消）

## Consequences

- Scheduler 可靠性从 PARTIAL 升为可运维的失败策略；仍单实例。
