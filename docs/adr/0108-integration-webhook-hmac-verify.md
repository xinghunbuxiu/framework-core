# ADR-0108: Integration webhook — HMAC verify via CONNECTION Secret

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0107, ADR-0028, ADR-0034

## Context

ADR-0107 accepts inbound webhook events after Gate authentication only. Third-party
callbacks usually carry an HMAC over the body; Apps need Framework to fail closed
on bad signatures before durable ACCEPTED rows exist, using the CONNECTION's
opaque `secretRef` (no new Secret product API).

## Decision

1. Extend `http.rest` credential JSON (same `secretRef` plaintext as ADR-0034) with
   optional `webhookHmacSecret` (string). Gate never echoes this field.
2. On `integration.connection.webhook.accept`:
   - resolve CONNECTION Secret material (owner check unchanged)
   - if `webhookHmacSecret` is **absent/blank** → keep ADR-0107 behavior (no body HMAC)
   - if **present** → require input `signature`; verify
     `HMAC-SHA256(UTF-8 payload JSON bytes)` with constant-time compare
   - accepted encodings: lowercase hex, or `sha256=` + lowercase hex
   - mismatch / missing signature → fail closed; **do not** insert the ledger row
3. Payload bytes are the Gate `payload` object serialized as JSON (plugin mapper
   `JsonNode.toString()`), identical to what is persisted.
4. No header-name catalog, no multi-algorithm negotiation in this slice.

## Non-goals

- Timestamp / replay windows
- Asymmetric signatures
- Outbound webhook signing
- Sync / processing runners

## Consequences

- Operators enable verification by putting `webhookHmacSecret` in the CONNECTION
  Secret JSON; omit it for Gate-only trust paths.
- ADR-0107 non-goal “HMAC/signature verification” is closed by this ADR.
