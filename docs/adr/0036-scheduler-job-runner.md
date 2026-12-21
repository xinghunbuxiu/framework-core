# ADR-0036: Scheduler — durable jobs and process-local runner

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0031

## Context

ADR-0031 shipped a read-only empty job catalog. Operators need durable job definitions and
a single-instance runner that records executions without porting monolith JobService.

## Decision

1. Keep first-party plugin `io.framework.scheduler` owning Gate actions on
   `APP.io.framework.scheduler/JOB`.
2. Host table `fw_plugin_scheduler_job`:
   - `job_id`, `display_name`, `cron_expression`, `status`, `last_run_at`, `last_run_status`,
     `revision`, timestamps
   - statuses: `ACTIVE` | `DISABLED`
3. SPI `framework.scheduler.job` / `1.0.0` exclusive to `io.framework.scheduler`, registered
   only while ACTIVE.
4. Gate actions: `scheduler.job.list|get|create|disable` (update: ADR-0076).
5. Cron expressions use Spring `CronExpression` (6-field or 5-field as supported by Spring).
   Invalid cron fails closed at create.
6. Host `SchedulerJobRunner` (single Core instance, ADR-0013) polls ACTIVE jobs every
   few seconds, fires when `next(last_run_at|created_at)` ≤ now, and records
   `last_run_at` / `last_run_status=OK|FAILED`. Trigger body in this slice is a no-op
   success marker (no Event publish coupling yet).

## Non-goals

- Distributed/clustered scheduling, execution history tables, Integration-rule coupling
- Porting monolith `fw_job_*` schemas

## Consequences

- Jobs are installable via panel/plugin lifecycle; runner is Host-owned process-local.
- Event-on-trigger remains a later composition ADR.
