# ADR-0148: Workflow 任务拒绝、实例取消与人工超时

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0133

## Context

ADR-0133 将超时/取消列为非目标；整改要求补齐任务拒绝、取消与超时。

## Decision

1. Gate `workflow.task.reject`：OPEN → REJECTED，实例 WAITING → FAILED。
2. Gate `workflow.instance.cancel`：ACCEPTED/RUNNING/WAITING → CANCELLED；打开任务 → REJECTED。
3. Runner：`framework.workflow.human-task-timeout-seconds`（默认 86400）内未完成的 OPEN 任务自动 reject+fail。
4. 状态约束增加 `CANCELLED`（V115）。

## Non-goals

- 拒绝后走拒绝边续跑、挂起/恢复、按节点独立 timeoutSeconds。

## Consequences

- Workflow 运维闭环可验证；并行/补偿仍 OUT OF V1。
