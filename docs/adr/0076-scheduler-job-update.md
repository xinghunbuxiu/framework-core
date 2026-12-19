# ADR-0076: Scheduler — revision-guarded job update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0036, ADR-0043

## 背景

ADR-0036 推迟了 `scheduler.job.update`。运维可创建与禁用任务，但无法在不删除/重建的情况下修改显示名、cron 或可选的 Event 触发绑定（重建会重置身份/历史预期）。

## 决定

1. 开放 `scheduler.job.update`（EXTERNAL；需客户端认证 + 授权）。
2. 输入（revision-guarded，仅 ACTIVE）：
   - 必填：`jobId`、`expectedRevision`、`displayName`、`cronExpression`
   - 可选：`fireEventTypeId`、`firePayload`（语义与 create / ADR-0043 相同）
   - 空白/缺席的 `fireEventTypeId` 会同时清空两个 fire 列
3. Host `SchedulerJobAccess.update(...)` 经 Spring `CronExpression` 校验 cron，
   递增 revision，保留 `lastRunAt` / `lastRunStatus`（改调度不改写历史）。
4. 已禁用任务不可更新；revision/status 不匹配时冲突。

## 非目标

- 执行历史表
- 与 disable 区分的 pause/resume
- 更改 `jobId`

## 后果

- 任务定义在乐观并发下可完整变更。
- ADR-0036「update deferred」由本决策关闭。
