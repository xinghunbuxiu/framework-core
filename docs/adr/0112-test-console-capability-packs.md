# ADR-0112: Test console capability packs workspace

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0111, ADR-0109, DELIVERY_CONTROL TEST-01

## Context

Catalog schemaVersion 2 and `auth.app-action-request.submit-pack` exist on Core
(ADR-0111), but the static test console still treated catalog as a flat action
list. Newcomers could not see pack completeness or exercise submit-pack without
hand-writing Gate JSON.

## Decision

1. After a successful catalog load, the console **must** render `packs[]` with
   `complete` / `missingCapabilities` / action counts. Incomplete packs show no
   action recipe (same contract as Core).
2. Selecting a pack filters the Gate Action dropdown to that pack’s `actions`
   when complete; incomplete selection clears the filter target list and disables
   submit-pack.
3. `submit-pack` requires an explicit non-blank `manifestVersion` input. The
   console does **not** invent `sandbox-1` or any other default.
4. Unknown/incomplete Core responses remain hard failures (schemaVersion ≠ 2 or
   missing `packs`).

## Non-goals

- Auto-approving reviews
- Dual-read of catalog schemaVersion 1
- Production portal / App registry UI

## Consequences

- Isolated App DX loop: load catalog → inspect packs → submit-pack → admin review
  can be practiced from the Pages console without custom scripts.
