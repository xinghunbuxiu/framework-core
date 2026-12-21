# ADR-0113: App action request list-pending + review-batch

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0111, ADR-0112, ADR-0010

## Context

`submit-pack` creates many `APP.REQUESTS_ACTION` rows. Administrators still had to
review each id manually with no Gate listing surface, which breaks the App DX
loop after pack submit.

## Decision

1. `auth.app-action-request.list-pending` (HUMAN Platform Administrator):
   - **Required** `appNodeId`, `page`, `size` (no defaults; size 1–200)
   - Returns ACTIVE+effective App-owned `APP.REQUESTS_ACTION` rows for that App
     that have **no** review decision yet
   - Unknown / non-APP `appNodeId` → 404
2. `auth.app-action-request.review-batch` (HUMAN Platform Administrator):
   - **Required** non-empty `requestRelationIds[]` + `decision`
   - Optional `reason` (same rules as single review)
   - Processes every id in one transaction via the existing single-review path
   - Empty list → 400; duplicate ids → 400
   - Any conflict/failure rolls back the whole batch (**no partial approve**)
3. Test console exposes list-pending + review-batch for the App DX loop
   (no soft-filled ids or decisions).

## Non-goals

- Auto-approve on submit-pack
- Cross-App listing without `appNodeId`
- Soft-skipping already-reviewed ids inside a batch

## Consequences

- Admins can finish pack authorization without scripting.
- Batch semantics stay fail-closed and aligned with single review.
