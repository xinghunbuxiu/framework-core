# ADR-0131: Scheduler 真实触发目标、领取锁与执行历史

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0036, ADR-0043, ADR-0076, ADR-0070

## Context

ADR-0043 允许可选 Event outbox 触发，但未配置 `fire_event_type_id` 时 Runner 仍可
`recordRun(..., OK)`——空跑成功。批次 B 要求到期任务必须执行真实目标，并支持时区、
misfire、重启后领取与执行历史。

## Decision

1. **强制触发目标**：`create`/`update` 至少配置 `fireEventTypeId` 或 `fireGateActionId`
   之一；二者皆空 → 拒绝。Runner 若仍遇到无目标任务 → `FAILED`（禁止空 OK）。
2. **Gate 目标**：`fire_gate_action_id` + `fire_gate_payload_json`；经 Host
   `EventGateInvoker`（ADR-0070）进程内唤起，无 Scheduler→插件硬依赖。
3. **时区 / next_run_at**：任务存 `timezone`（默认 UTC）与 `next_run_at`；到期判定优先
   `next_run_at <= now`；cron 用任务时区计算下一次。
4. **misfire**：`FIRE_ONCE`（默认）到期即触发一次再推进；`SKIP` 若已错过至少一个完整
   cron 间隔则只 `reschedule`（不改 last_run_*、不 append 成功历史）。
5. **领取锁**：`claimDue` 写 `locked_until` 租约并递增 revision；租约内其它 tick 跳过。
6. **执行历史**：`fw_plugin_scheduler_run`（`EVENT`/`GATE`/`BOTH`）；Gate action
   `scheduler.job.runs` 查询。
7. 仍保持单实例进程内 poll（ADR-0013）；无分布式 cron。

## Non-goals

- 分布式多实例调度、Quartz/外部调度器
- 任务超时取消传播、指数退避重试（后续）
- Scheduler 编译依赖 Event/业务插件类型

## Consequences

- 仅装 Scheduler 且未配 Gate 凭证时，仅 Event 目标可用；仅 Gate 目标依赖
  平台通用配置 `framework.gate.service-invoke.*`，不支持旧事件专属配置别名。
- 迁移 V105 增加 gate/timezone/misfire/next/lock 与 run 表；旧任务无目标需运营补齐。
