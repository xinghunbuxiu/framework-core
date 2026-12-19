# ADR-0043: Scheduler → Event optional fire publish

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0036, ADR-0035, ADR-0038

## Context

ADR-0036 records cron firings as empty success markers. Operators want due jobs to
optionally emit a durable Event Center outbox row without a compile-time plugin
dependency (ADR-0038 composition).

## Decision

1. Extend `fw_plugin_scheduler_job` with nullable:
   - `fire_event_type_id` (opaque type id)
   - `fire_payload_json` (JSONB; default `{}` when type set and payload omitted)
2. Gate `scheduler.job.create` accepts optional `fireEventTypeId` / `firePayload`.
3. Host `SchedulerJobRunner` on due fire:
   - If `fire_event_type_id` is null/blank → keep current no-op `OK` marker.
   - If set → require `io.framework.event` ACTIVE (exclusive SPI registered); append
     outbox via Host `EventOutboxAccess` (`evt_` + UUID); then `recordRun(..., OK)`.
   - Event plugin inactive or append failure → `recordRun(..., FAILED)` (fail closed).
4. No `framework-plugin-scheduler` → `framework-plugin-event` Maven dependency.
   Host owns both store SPIs; composition is runtime ACTIVE checks only.
5. Catalog validation remains Event Gate `event.publish` responsibility; this Host
   path treats `fire_event_type_id` as opaque (subscriptions still match exact ids).

## Non-goals

- Scheduler compiling against Event plugin types or invoking Gate with HUMAN auth
- Distributed cron, delivery invoke from `consumerRef`, Integration-rule coupling

## Consequences

- Installing only Scheduler keeps no-op fires.
- Installing both enables due-job → outbox → bus/subscription fan-out without hard bind.
