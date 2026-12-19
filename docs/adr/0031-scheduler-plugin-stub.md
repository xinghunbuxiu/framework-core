# ADR-0031: Scheduler — first plugin stub

- Status: Accepted for first stub
- Date: 2026-12-16
- Decision owners: Framework Core

## Context

Scheduler is planned to decide *when* work runs, complementary to Event Center and
Integration Center. The monolith JobService (definition/execution tables, cron coupling
to Integration rules) must not be copied into this Framework.

## Decision

1. Scheduler is a first-party plugin `io.framework.scheduler`, not a Core `SYS/*` Node.
2. First stub contributes one Node:
   - contributionKey: `job`
   - NodeType: `APP.io.framework.scheduler/JOB`
   - Actions: `scheduler.job.list`, `scheduler.job.get` (fixture catalog only)
3. No create/update/run/execution APIs and no durable job tables in this stub.
4. No monolith `fw_job_*` schemas or Integration-rule schedule coupling.

## Non-goals

- Cron engine, execution history, retries, or Event Center publish on trigger
- Porting old JobService APIs or tables

## Consequences

- Install/enable/disable follows `SYS/PLUGIN`.
- Mutable job definitions and runners require a later ADR with a new ownership model.
