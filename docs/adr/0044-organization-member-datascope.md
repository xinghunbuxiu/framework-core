# ADR-0044: Organization — members and DataScope

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0032

## Context

ADR-0032 delivered MERCHANT/ORGANIZATION/STORE directory CRUD only. Apps need
human↔unit membership and a data-visibility scope so Gate/App logic can ask
“may this actor see this unit?” without porting monolith TenantService vocabulary.

## Decision

1. Keep ownership on `io.framework.organization` / `DIRECTORY` Gate surface and
   exclusive SPI `framework.organization.directory` (expand contract in place).
2. Host tables (plugin domain):
   - `fw_plugin_organization_member`:
     `member_id`, opaque `human_ref`, `unit_id`, `status` ACTIVE|DISABLED,
     `revision`, timestamps; unique active `(human_ref, unit_id)`
   - `fw_plugin_organization_data_scope`:
     `scope_id`, `member_id`, `scope_kind` SELF_UNIT | UNIT_SUBTREE | UNIT_LIST,
     `unit_ids_json` (JSONB array; required for UNIT_LIST, empty/`[home]` semantics
     for SELF_UNIT / UNIT_SUBTREE use member’s `unit_id`), `status`, `revision`,
     timestamps; at most one ACTIVE scope per member
3. Gate actions:
   - `organization.member.bind|get|list|disable`
   - `organization.datascope.set|get`
   - `organization.datascope.resolve` → `{ allowed }` for `(humanRef, unitId)`
4. Resolve rules (plugin-owned; Host store only persists):
   - No ACTIVE membership for `humanRef` → deny
   - ACTIVE scope missing → deny (explicit set required; no silent “all units”)
   - `SELF_UNIT`: allow iff `unitId == member.unitId`
   - `UNIT_SUBTREE`: allow iff `unitId` is member’s unit or a descendant in the
     ACTIVE unit tree (Host provides ancestor walk helper on directory SPI)
   - `UNIT_LIST`: allow iff `unitId` ∈ `unit_ids_json`
5. `human_ref` is opaque (typically a HUMAN Node id). No compile dependency on Auth
   tables; no Core Scope Evaluator product surface.

## Non-goals

- Porting old TENANT/GROUP/SITE aliases or FwMerchant DataScope tables
- Role templates / automatic membership from AUTH_ROLE
- Cross-tenant federation

## Consequences

- Apps can authorize unit-scoped reads via Gate resolve without Core tenant engine.
- Central-kitchen unit kinds remain a later ADR.
