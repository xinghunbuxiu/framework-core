# ADR-0053: Workflow — durable start accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0047

## Context

ADR-0047 shipped definition catalog CRUD only. Apps need a durable “instance accepted”
evidence before a step-graph engine exists, mirroring Messaging send accept (ADR-0052).

## Decision

1. Keep ownership on `io.framework.workflow` / `DEFINITION` Gate + SPI
   `framework.workflow.definition` (expand contract in place).
2. Host table `fw_plugin_workflow_instance`:
   - `instance_id`, `definition_id`, opaque `business_key` (optional),
     `input_json`, `status` ACCEPTED | FAILED, `revision`, timestamps
3. Gate `workflow.instance.start`:
   - require ACTIVE definition
   - append ACCEPTED row; return `{ accepted, instanceId, definitionId, status }`
   - do **not** run steps / timers / Integration rules
4. Gate `workflow.instance.get` by `instanceId`.
5. Process-local LOCAL completion runner is ADR-0060; ACCEPTED is no longer terminal
   while the workflow plugin is ACTIVE.

## Non-goals

- Step graphs, BPMN, compensation, human tasks
- Coupling to Scheduler or Event Center

## Consequences

- Apps can record intent-to-run without installing an engine.
- A later engine can transition ACCEPTED → RUNNING/COMPLETED/FAILED.
