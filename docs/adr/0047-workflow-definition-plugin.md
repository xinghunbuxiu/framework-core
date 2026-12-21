# ADR-0047: Workflow — definition catalog first slice

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0001, PLUGIN_ECOSYSTEM_PLAN Workflow

## Context

Apps need a Framework-owned workflow definition catalog. A generic execution engine must
not be introduced without a separate ADR.

## Decision

1. First-party plugin `io.framework.workflow` contributes `APP.io.framework.workflow/DEFINITION`.
2. Host table `fw_plugin_workflow_definition`:
   - `definition_id`, `display_name`, `status` ACTIVE | DISABLED, `revision`, timestamps
3. Exclusive SPI `framework.workflow.definition` / `1.0.0` → owner `io.framework.workflow`,
   ACTIVE-only register.
4. Gate actions: `workflow.definition.list|get|create|disable` (update: ADR-0079; start accept in ADR-0053).

## Non-goals

- Workflow runtime, step graphs, timers, or Integration-rule coupling
- Porting monolith workflow engines

## Consequences

- Definition catalog is opt-in via plugin install; execution remains a later ADR.
