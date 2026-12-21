# ADR-0034: Integration CONNECTION — http.rest invoke

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0026, ADR-0028, ADR-0029

## Context

ADR-0029 delivered mutable CONNECTION records bound to opaque `secretRef` handles, and
explicitly deferred live external HTTP. Operators and Apps now need a bounded Gate action
to invoke an ACTIVE `http.rest` connection without placing credentials in Gate payloads
or Core-owned business APIs.

## Decision

1. First-party plugin `io.framework.integration` adds EXTERNAL Gate action
   `integration.connection.invoke` on contribution `connection`
   (`APP.io.framework.integration/CONNECTION`).
2. Invoke is supported only when `connectorId == http.rest`. Other connectors fail closed.
3. Request contract (no secrets):
   - `connectionId`, `method` (`GET|POST|PUT|PATCH|DELETE`), `path` (must start with `/`,
     no scheme/authority), optional `query` map, optional `headers` map, optional `body`,
     optional `contentType`
4. Credential material is resolved in-process via granted `framework.secret.material`:
   - plaintext MUST be JSON object:
     `{"baseUrl":"<absolute http(s) URI>","authorizationHeader":"<optional value>"}`
   - `baseUrl` supplies scheme/host/port only; request `path`/`query` are appended
   - `authorizationHeader`, when present, is sent as HTTP `Authorization`
   - Gate responses MUST NOT echo plaintext, `authorizationHeader`, or raw secretRef material
5. Response contract: `statusCode`, `contentType`, `body`, `truncated`, `elapsedMillis`.
   Body is UTF-8 text capped at 65536 characters; overflow sets `truncated=true`.
6. Safety bounds (fail closed):
   - connect/request timeout 10 seconds
   - redirect following disabled
   - `path` rejecting `..` segments and absolute URIs
   - only `http` / `https` baseUrl schemes
   - outbound DNS/IP policy + streamed response body cap: ADR-0128
7. No durable invoke log table in this slice (ADR-0029 non-goal on monolith invoke logs
   remains). Observability stays in existing runtime diagnostics if needed later.

## Non-goals

- OAuth token refresh, mTLS client cert from certificate handles, webhook ingress
- Generic multi-connector invoke engine beyond `http.rest`
- Porting monolith Integration invoke/rule graphs

## Consequences

- Live HTTP is a plugin capability invoked through Gate, not a Core REST controller.
- Secret Center remains the only material store; CONNECTION still stores handles only.
- Install grants unchanged: `framework.secret.material` + `framework.integration.connection`.
