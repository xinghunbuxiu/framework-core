# ADR-0111: Gate catalog packs + App submit-pack (hard cut)

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0109, ADR-0110, DELIVERY_CONTROL GATE-01 / APP-01

## Context

Packs in ADR-0109 were documentation-only. Newcomers still face a flat
`GET /gate/catalog` and must hand-pick dozens of action ids. A soft “best effort”
pack that silently drops missing plugins would teach the wrong habit.

## Decision

1. **Catalog schemaVersion = 2** (hard cut). Clients that accept only v1 must
   upgrade. Core and MCP/test-console require exactly `2`. No dual-schema reader.
2. Every catalog action includes:
   - `capability` = first segment of the action id (`payment.order.accept` → `payment`)
   - `nodeType` = contributing Node type
3. Catalog includes frozen `packs[]` from `CapabilityPackCatalog`:
   - `id`, `capabilities[]`
   - `complete` iff every required capability has ≥1 active EXTERNAL action
   - `missingCapabilities[]` (empty iff complete)
   - `actions[]` = active EXTERNAL action ids under those capabilities **only when
     complete**; otherwise `actions` is empty (no partial recipe)
4. New Gate action `auth.app-action-request.submit-pack`:
   - Input: `packId`, `manifestVersion`
   - Unknown packId → 404
   - Incomplete pack → 422 with `missingCapabilities` (no partial submit)
   - Zero App-requestable actions (EXTERNAL + SERVICE REQUIRED + authorization
     REQUIRED) → 422
   - Otherwise create one request per requestable action in one transaction
   - Still does **not** auto-approve `APP.GRANTS_ACTION`
5. **No compatibility aliases** for this surface. Sandbox Manifest flag is only
   `framework.auth.app-manifest-sandbox.enabled` (legacy
   `test-app-manifest-resolver` removed).

## Non-goals

- Auto-approving grants
- Fuzzy pack ids / capability synonyms
- Keeping catalog schemaVersion 1 readers working

## Consequences

- App DX can filter catalog by pack and batch-submit exact requests.
- Incomplete deployments fail loudly until required plugins are ACTIVE.
