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

1. **No RFC 7009 `/oauth/revoke` endpoint.** Metadata correctly does **not** advertise revocation. Explicit client-initiated token revocation and an operator-facing OAuth Grant revoke action remain follow-ups.
2. **Delegated HUMAN assertion remains a short-lived `human_access` JWT** (`HumanTokenService.issueDelegatedAccess`), not a Gate-audience-bound assertion type.
3. **Auth lifecycle audit remains PARTIAL, with explicit per-resource scope:**
   - Implemented and CI-verified: SERVICE Credential create/rotate/suspend/resume/revoke/expiry (V40); OAuth Authorization Code exchange success/reject/replay (V41); OAuth Client create/secret rotation/revoke (V42); OAuth Grant create/session teardown/refresh reuse revocation (V43); HUMAN Session create/logout/replacement/security revoke (V44); HUMAN Refresh Token issue/rotate/revoke (V45).
   - Not yet covered: HUMAN Credential lifecycle (create/suspend/revoke/password reset/failed-attempt lockout); OAuth Refresh Token issuance/rotation as token-level events; natural Session/Grant/Refresh Token expiry if no persisted state transition occurs.
   - Audit tables are application-append-only through strict INSERT-only repositories; database-owner UPDATE/DELETE tamper resistance and retention/export are not implemented.
4. **OAuth Grant revocation is not a user-facing capability yet.** Current Grant revocation is automatic through HUMAN Session teardown or Refresh Token security handling; this does not provide an explicit per-Grant revoke action or RFC 7009 token revocation endpoint.
5. **Client-side MCP multi-connection Token Store isolation** remains an Agent Host responsibility (ADR-0017); Framework rejects cross-resource/wrong-installation tokens server-side.

## Deploy notes (manual)

This branch adds Flyway migrations V40–V45 for lifecycle audit records. Deploy through the normal Flyway-managed startup path so the schema is migrated before the new application code handles these flows. Do not manually mark migrations as applied or remove the new audit tables.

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

If application rollback is required, redeploy the previous Core/MCP artifact while retaining the additive V40–V44 audit tables. Do not manually reverse or drop the migrations; use a forward fix for schema corrections. Record the deployed SHA in `DEPLOYED_COMMIT.txt`.


## Current superseding checkpoint — 2026-12-15

This section supersedes the earlier baseline/HEAD and the earlier statement that RFC 7009 revocation is not implemented. The earlier sections are retained as historical acceptance evidence for their original code checkpoint.

### Current code and CI evidence

- Current code HEAD at this checkpoint: `3d92525c22ba36738571b4e8f04f2e3f49080662`.
- GitHub Actions CI run #1311 / `49472013635`: SUCCESS.
- Maven Verify: 346 Core tests + 19 MCP tests = 365 total; zero failures, zero errors, zero skipped.
- The same run completed fresh PostgreSQL 16 Flyway migration through V49, jOOQ Codegen, generated schema baseline verification/upload, and diagnostic plugin JAR + SHA-256 generation.

### RFC 7009 token revocation — implemented

- `POST /oauth/revoke` is implemented by `OAuthTokenController`.
- The request supports `token`, optional `client_id`, and `token_type_hint`, with the client authentication header passed to Auth.
- The response is empty and carries `Cache-Control: no-store` and `Pragma: no-cache`.
- Auth authenticates the client, resolves the presented token by hash and hint, and only revokes a token belonging to that authenticated client.
- Revocation locks and revalidates the HUMAN session, token, and grant in the same lock order used by refresh/session teardown. It marks the grant revoked and revokes all associated access and refresh tokens in one transaction, then appends the client-revocation grant audit event.
- Unknown tokens and tokens belonging to another client do not reveal token existence through a different response.
- Controller contract coverage and PostgreSQL-backed service tests are included in CI #1300. The latest changes also cover revocation revalidation under the session lock and assert the native jOOQ constraint exception in the concurrency/transaction test.

### Newly closed OAuth Refresh Token audit behavior

- Migration V49 adds `fw_auth_oauth_refresh_token_audit_event` with foreign-key binding to the issued token, previous token, Grant, OAuth Client, HUMAN identity, and HUMAN Session.
- Initial issuance writes an `ISSUE` event; successful refresh writes a `ROTATE` event linking the previous and replacement token IDs.
- Audit events are inserted in the same database transaction as token issuance/rotation. A failed audit insert rolls back the new token and preserves the presented token as unconsumed.
- No raw access or refresh-token values are stored in the audit table.
- CI #1311 includes 25 PostgreSQL OAuth token-service tests; the complete build passed 346 Core + 19 MCP tests (365 total), with zero failures/errors/skips.

### Remaining limitations — still open

1. Delegated HUMAN assertion is still a short-lived `human_access` JWT. A dedicated Gate-audience-bound assertion type and its complete issuer/audience/session/grant/replay acceptance suite remain open.
2. Auth lifecycle audit is not globally complete. Natural expiry without a persisted state transition remains unrecorded. HUMAN Credential password-change/reset/suspend/revoke/admin-recovery use cases are not implemented. SERVICE credential, OAuth Client, OAuth code exchange, OAuth Grant, HUMAN Session, HUMAN Refresh Token, and OAuth Refresh Token issue/rotation events have dedicated audit coverage within their stated scope.
3. General audit retention/export/WORM is not implemented and is not implied by append-only application repositories.
4. MCP client/host connection identity and token-cache partitioning are governed by ADR-0017. Framework cannot control a third-party host's private token store; first-party client acceptance is still required.
5. Live browser smoke against an isolated Core + MCP deployment has not been performed because the user has not deployed the test environment. No deployment is implied by CI success.

### Deployment status

Production deployment remains unauthorized. The next work is repository-side Auth audit and delegated-assertion review, then final architecture/security review and an isolated test-environment deployment package. The user does not need to deploy or provide secrets at this checkpoint.
