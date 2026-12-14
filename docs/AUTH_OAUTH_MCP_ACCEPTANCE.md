# Auth / OAuth / MCP Acceptance Report

**Baseline:** `e9159f0`  
**HEAD:** `279bde3`  
**Branch:** `main`  
**Date:** 2026-12-14

## Commits in this phase

| SHA | Summary |
|---|---|
| `e81826b` | Browser login cookie/origin coverage |
| `bd9bdc7` | Browser continue/logout security paths |
| `42210d6` | OAuth authorization code security paths |
| `705d41e` | OAuth introspection/refresh revoke paths |
| `c2f62a2` | MCP auth filter and HUMAN delegation guards |
| `3284770` | Acceptance/deploy notes (initial) |
| `3748b9c` | Session-bound OAuth grant hard-revoke + Auth lifecycle events |

## Verification

| Check | Result |
|---|---|
| Focused auth/OAuth/MCP suites for grant-revoke + auth events | Passed on build host |
| Prior `mvn verify` @ `c2f62a2` | **332 tests, 0 failures** |
| GitHub Actions @ `279bde3` | success — https://github.com/xinghunbuxiu/framework-core/actions/runs/49224634164 |
| GitHub Actions @ `3748b9c` parent | covered by tip run after docs commit |

## Coverage closed in this phase

- HUMAN browser login / continue / logout: cookies, Origin, return_to escaping, refresh clear, session revoke.
- OAuth Authorization Code + PKCE: begin validation, deny, code replay/expiry/client/redirect binding, confidential `client_secret_basic`.
- OAuth introspection: grant/client/identity/credential/revision/expiry inactive; refresh expiry; refresh reuse family revoke; trusted SERVICE gate for introspect/delegate.
- MCP filter: missing/inactive/wrong-resource/insufficient-scope; DELETE protected; OPTIONS preflight skipped; HUMAN-required tools do not SERVICE-fallback when delegation fails; delegated assertion requires active matching session.
- **HUMAN session family teardown now hard-revokes bound OAuth grants, access tokens, and refresh tokens** (`OAuthTokenService.revokeGrantsBoundToHumanSession` via `HumanRefreshTokenService.revokeFamily`).
- **Auth/OAuth lifecycle events** recorded best-effort into `fw_runtime_event` (`AUTH_LIFECYCLE`) for login/logout, consent, refresh reuse, grant revoke, introspect inactive, HUMAN delegate; MCP auth failures emit structured non-secret WARN logs.

## Known limitations (remaining)

1. **No RFC 7009 `/oauth/revoke` endpoint.** Metadata correctly does **not** advertise revocation. Explicit client-initiated token revocation remains a follow-up.
2. **Delegated HUMAN assertion remains a short-lived `human_access` JWT** (`HumanTokenService.issueDelegatedAccess`), not a Gate-audience-bound assertion type.
3. **Auth lifecycle audit is PARTIAL:** current `AUTH_LIFECYCLE` events cover browser login/logout, consent, refresh-token reuse, session-bound grant revocation, inactive introspection, and delegated HUMAN issuance. SERVICE credential create/rotate/suspend/resume/revoke/expiry, OAuth Client create/secret rotation/revoke, authorization-code exchange, and ordinary OAuth refresh issuance are not fully evented.
4. **Actor provenance is incomplete:** `ServiceCredentialService` mutation methods do not accept a validated administrator actor. `OAuthClientService` stores the creator only; secret rotation and revocation do not persist the acting administrator. A lifecycle event without a trusted actor is not sufficient audit evidence.
5. **Lifecycle event payload contract needs hardening:** `RuntimeEventRecorder.recordAuthEvent` currently accepts a free-form diagnostic string and persists it. Callers currently pass fixed descriptions, but the API does not enforce that restriction. Replace this with stable event/reason codes and fixed diagnostics before broadening instrumentation.
4. **Client-side MCP multi-connection Token Store isolation** remains an Agent Host responsibility (ADR-0017); Framework rejects cross-resource/wrong-installation tokens server-side.

## Deploy notes (manual)

This change adds **no Flyway migrations**. Redeploy Core and MCP jars from HEAD when ready.

### Required config (unchanged names)

- `FRAMEWORK_AUTH_ISSUER_URI`
- `FRAMEWORK_AUTH_OAUTH_RESOURCE_URI`
- `FRAMEWORK_AUTH_BROWSER_ALLOWED_ORIGINS`
- `FRAMEWORK_AUTH_BROWSER_COOKIE_SECURE`
- `FRAMEWORK_AUTH_OAUTH_INTROSPECTION_ALLOWED_SERVICE_CLIENT_IDS`
- `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`
- `FRAMEWORK_MCP_RESOURCE_URI` (must exactly match OAuth resource)
- `FRAMEWORK_MCP_SERVICE_CLIENT_ID` / `FRAMEWORK_MCP_SERVICE_CLIENT_SECRET`
- `FRAMEWORK_MCP_ALLOWED_ORIGINS` / `FRAMEWORK_MCP_ALLOWED_HOSTS`

### Suggested verify after deploy

1. `GET /.well-known/oauth-authorization-server` and protected-resource metadata.
2. Browser login → authorize → PKCE token exchange against the configured resource.
3. Logout (or refresh reuse) then confirm prior OAuth access token introspects inactive **and** grant status is `REVOKED`.
4. Introspect with MCP SERVICE token; wrong resource must be inactive.
5. MCP `tools/call` for HUMAN-required action with revoked HUMAN session must fail closed.

### Rollback

Redeploy previous jar/commit (last deployed SHA in `DEPLOYED_COMMIT.txt` or `c2f62a2`/`3284770`). No DB migration rollback required for this phase.
