# ADR-0073: Organization — CENTRAL_WAREHOUSE / CENTRAL_KITCHEN unit kinds

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0032

## Context

ADR-0032 deferred central-warehouse / central-kitchen facility kinds. Apps need
these as first-class `unitKind` values in the organization directory without
overloading `STORE` or inventing App-side shadow tables.

## Decision

1. Extend `unitKind` enum:
   - existing: `MERCHANT` | `ORGANIZATION` | `STORE`
   - new: `CENTRAL_WAREHOUSE` | `CENTRAL_KITCHEN`
2. Hierarchy (plugin `OrganizationHierarchy` + Host `OrganizationCodes`):
   - Root remains `MERCHANT` only.
   - `MERCHANT` may host: `MERCHANT` | `ORGANIZATION` | `STORE` |
     `CENTRAL_WAREHOUSE` | `CENTRAL_KITCHEN`
   - `ORGANIZATION` may host: `ORGANIZATION` | `STORE` |
     `CENTRAL_WAREHOUSE` | `CENTRAL_KITCHEN`
   - `STORE` | `CENTRAL_WAREHOUSE` | `CENTRAL_KITCHEN` may host only
     `ORGANIZATION` (facility leaves; no nested facilities).
3. Persist via widened CHECK on `fw_plugin_organization_unit.unit_kind`.
4. Gate `organization.unit.*` schemas accept the new enum values.

## Non-goals

- Inventory / kitchen operations, stock ledgers, production BOMs
- Auto Node provision for facilities
- Renaming historical `STORE` rows

## Consequences

- Apps can model central facilities without misusing `STORE`.
- Payment/other plugins still see opaque `scopeRef` / unit ids; no JAR coupling.
