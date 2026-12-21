# ADR-0121: Integration — INBOUND Sync LOCAL mapping apply

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0115, ADR-0119, ADR-0120

## Context

ADR-0120 applies field mapping on OUTBOUND `sync.execute`. INBOUND Sync jobs
are still LOCAL-noop completed (ADR-0115/0119) without requiring a mapping row
or writing App-facing `mapped` evidence. Soft-completing INBOUND without an
explicit mapping hides undeclared transforms the same way OUTBOUND used to.

## Decision

1. Hard cut: Host `IntegrationSyncCompletionRunner` requires a Sync mapping row
   for `(connectionId, resourceType)` before completing an INBOUND job.
2. Apply mapping `response` rules to the job `requestJson` (partner payload →
   App shape). Empty `response` array is allowed (no `mapped` field).
3. Persist evidence via new SPI `finishInboundSyncMapped(jobId, revision,
   responseJson)`: ACCEPTED → COMPLETED with `response_json` only (no
   `http_status`). Shape mirrors OUTBOUND evidence: `body` = original
   `requestJson` text; `mapped` when response rules non-empty.
4. Missing mapping, invalid spec, or mapping apply failure → mark FAILED
   (per-job continue).
5. Move `SyncFieldMapper` into `framework-api` so Host LOCAL runner and plugin
   OUTBOUND execute share one fail-closed implementation.

## Non-goals

- Applying `request` rules on INBOUND
- Remote HTTP on INBOUND LOCAL path
- Retries/backoff UI

## Consequences

- Every INBOUND `resourceType` needs an explicit mapping row (empty rules OK),
  same catalog as OUTBOUND.
- LOCAL INBOUND completion is no longer a silent noop without transforms.
