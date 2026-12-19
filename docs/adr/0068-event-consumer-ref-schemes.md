# ADR-0068: Event — consumerRef URI schemes (pre-Gate invoke)

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0042

## Context

ADR-0042 records opaque `consumerRef` fan-out evidence only. Apps need a stable
scheme contract before SERVICE-authenticated Gate invoke exists, so reserved
prefixes do not silently look “delivered” when they mean something else.

## Decision

1. Interpret `consumerRef` as an optional scheme prefix before the first `:`.
2. Supported schemes in this slice:
   - **opaque / no scheme / unknown scheme** — evidence-only; delivery
     `DELIVERED` (backward compatible with ADR-0042).
   - **`noop:`** — explicit no-op; delivery `DELIVERED`.
   - **`log:`** — Host logs a bounded summary; delivery `DELIVERED`.
   - **`gate:`** — Gate action invoke (wired in ADR-0070); this pre-invoke slice
     recorded delivery `FAILED` until Host delivery credentials + dispatch exist.
3. Delivery runner remains ACTIVE-gated on `io.framework.event`.
4. Per-subscription failure for `gate:` does **not** fail the whole outbox
   event; unmatched schemes continue; outbox still marks `DELIVERED` after
   fan-out attempts complete (ledger rows carry per-consumer outcome).

## Non-goals

- SERVICE principal selection, grant checks, or actual Gate/HTTP invoke
- Kafka consumer groups, retries, DLQ UI

## Consequences

- Apps can adopt `noop:` / `log:` safely today.
- `gate:actionId` subscribers are fulfilled by ADR-0070 (SERVICE-authenticated
  in-process Gate dispatch); unconfigured Hosts still record `FAILED`.
