# ADR-0120: Integration — Sync field mapping catalog + apply

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0118, ADR-0119

## Context

OUTBOUND Sync execute (ADR-0119) sends `requestJson` and stores raw HTTP
responses. Apps need declarative field transforms without porting monolith DSL
or soft-skipping missing paths. Soft-defaulting “identity mapping” would hide
undeclared transforms.

## Decision

1. Host table `fw_plugin_integration_sync_mapping`, keyed by
   `(connection_id, resource_type)`, ACTIVE CONNECTION required.
2. Spec is a JSON object with **required** arrays `request` and `response`
   (may be empty `[]`). Each rule:
   - `copy`: `{ "op":"copy", "from":"a.b", "to":"x.y" }`
   - `const`: `{ "op":"const", "to":"x.y", "value": <scalar|object|array|null> }`
   - `coalesce`: `{ "op":"coalesce", "from":["a","b"], "to":"x" }` (first present)
3. Dot paths; missing `from` on `copy` → fail closed; unknown `op` → fail closed.
4. Gate: `sync.mapping.create|update|delete|get|list` (list requires limit 1–200).
5. Hard cut on `sync.execute` (OUTBOUND): mapping row **must exist**; apply
   `request` rules before HTTP; apply `response` rules to parsed JSON object
   body when content is a JSON object (non-object body + non-empty response
   rules → fail closed). Persist `mapped` alongside raw `body` in `responseJson`.

## Non-goals

- Arbitrary script/JSONata/Groovy engines
- Monolith rule-graph port
- INBOUND Sync mapping apply in LOCAL runner (see ADR-0121)

## Consequences

- Every OUTBOUND resourceType needs an explicit mapping row (empty rules OK).
- Transforms are versioned with revision like other Integration catalogs.
