# Auth / OAuth / MCP Acceptance Report

**Baseline:** `e9159f0`  
**HEAD:** `c2f62a2`  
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

## Verification

| Check | Result |
|---|---|
| Focused auth/OAuth/MCP tests | Passed locally on build host |
| `mvn verify` (full reactor) | **332 tests, 0 failures, 0 errors, 0 skipped** |
| GitHub Actions @ `c2f62a2` | success — https://github.com/xinghunbuxiu/framework-core/actions/runs/49213861080 |

## Coverage closed in this phase

- HUMAN browser login / continue / logout: cookies, Origin, return_to escaping, refresh clear, session revoke.
- OAuth Authorization Code + PKCE: begin validation, deny, code replay/expiry/client/redirect binding, confidential `client_secret_basic`.
- OAuth introspection: grant/client/identity/credential/revision/expiry inactive; refresh expiry; refresh reuse family revoke; trusted SERVICE gate for introspect/delegate.
- MCP filter: missing/inactive/wrong-resource/insufficient-scope; DELETE protected; OPTIONS preflight skipped; HUMAN-required tools do not SERVICE-fallback when delegation fails; delegated assertion requires active matching session.

## Known limitations (not closed)

1. **No RFC 7009 `/oauth/revoke` endpoint.** Metadata correctly does **not** advertise revocation. Grant/family revoke today happens via refresh reuse detection and operational status changes.
2. **HUMAN logout does not hard-delete OAuth grants.** Introspection still returns inactive because session status is checked (`OAuthTokenService.introspect`).
3. **Delegated HUMAN assertion remains a short-lived `human_access` JWT** (`HumanTokenService.issueDelegatedAccess`), not a Gate-audience-bound assertion type. Audience/resource binding for the assertion itself is still a product follow-up.
4. **P2 auth/OAuth/MCP security event audit trail** is incomplete relative to Gate `AuthorizationDecisionAudit`; dedicated login/consent/refresh/reuse/delegate event records are not fully implemented.

## Deploy notes (manual)

No schema migrations were added in this phase (test-only commits). Redeploy Core/MCP jars from `c2f62a2` when ready.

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
3. Introspect with MCP SERVICE token; wrong resource must be inactive.
4. Refresh reuse must revoke the grant family.
5. MCP `tools/call` for HUMAN-required action with revoked HUMAN session must fail closed.

### Rollback

Redeploy previous jar/commit (`e9159f0` or last deployed SHA in `DEPLOYED_COMMIT.txt`). No DB migration rollback required for this phase.
