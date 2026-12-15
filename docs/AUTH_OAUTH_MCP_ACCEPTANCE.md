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

This section supersedes earlier baseline/HEAD, test counts, and statements that RFC 7009 or delegated HUMAN assertions are not implemented. Earlier sections remain historical evidence for their original checkpoints.

### Current code and CI evidence

- Code HEAD: `b02caec7fcb6d8c39ad19b361606c913510f3846`.
- GitHub Actions CI run #1355 / `49479423502`: SUCCESS.
- Maven Verify: 359 Core tests + 19 MCP tests = 378 total; zero failures, zero errors, zero skipped.
- Fresh PostgreSQL 16 Flyway migration through V50 and jOOQ Codegen completed successfully.
- Generated schema baseline verification/upload and diagnostic plugin JAR + SHA-256 generation completed.

### OAuth lifecycle

- RFC 7009 `POST /oauth/revoke` is implemented. Client authentication, token ownership, session-first locking, Grant revocation, token-family revocation, no-store response, and client-revocation audit are covered.
- V49 adds token-level OAuth Refresh Token `ISSUE` and `ROTATE` audit events. Events bind old/new token IDs, Grant, Client, HUMAN identity, and Session. Audit insertion is transactional with token issuance/rotation; no raw tokens are stored.
- HUMAN Refresh Token lifecycle audit remains separately implemented in V45. Do not conflate the HUMAN refresh-token and OAuth refresh-token resources.

### Gate-bound delegated HUMAN assertion — implemented

- V50 adds the persisted one-time assertion record.
- Core issues a distinct `delegated_human` JWT bound to the configured Gate audience, authenticated SERVICE identity, HUMAN identity/Session/credential revisions, OAuth Access Token, Grant, Client, and exact resource.
- Gate uses `X-Delegated-Human-Authorization`; direct HUMAN access continues through `X-Human-Authorization`. The headers are mutually exclusive; delegation requires both SERVICE and HUMAN action requirements.
- Gate revalidates the source OAuth authorization and HUMAN session state, then atomically consumes the assertion once. Session-first locking matches OAuth refresh/revocation. `REQUIRES_NEW` commits consumption before business dispatch.
- `/oauth/introspect` and `/oauth/delegate-human` are no-store.
- CI #1350 includes negative claim tests, direct-HUMAN regression, Gate dual-principal tests, sequential/concurrent replay tests, and outer-business-transaction rollback coverage. CI #1355 additionally verifies platform-owned action grant restrictions and MCP exclusion of HUMAN-only actions.
- `FRAMEWORK_AUTH_GATE_AUDIENCE_URI` is optional at startup but must be configured to enable delegated HUMAN tool calls. Missing configuration fails closed without disabling ordinary HUMAN authentication.

### Platform Administrator continuity — merged to main

- Main commit `572b882e19e5f07e5280d1391ada50f8b21d3aa4` enforces at least one active, permanent Platform Administrator membership.
- Membership mutations serialize on the reserved role Node; last-admin revocation and finite admin memberships are rejected.
- HUMAN identities with current or historical Platform Administrator membership cannot be archived or tombstoned.
- V51 adds persistent one-shot bootstrap state, records migration changes, and makes startup fail closed if a completed installation has no active permanent administrator.
- PostgreSQL concurrency, archive/delete, one-shot bootstrap, rollback/retry and startup continuity tests passed in CI run `49486339724` (366 Core + 19 MCP tests).

### HUMAN self-service password change — CI passed; PR awaiting merge

- PR `auth/human-password-change` adds HUMAN-only Gate action `auth.human.password.change`.
- The signed-in HUMAN must provide the current password; new password length is 10–256 characters and uses the existing PBKDF2-HMAC-SHA256 implementation.
- Successful change increments credential revision and transactionally revokes all active HUMAN sessions, refresh tokens and session-bound OAuth grants. The user must sign in again.
- V52 expands credential/session/refresh-token audit constraints for HUMAN-attributed password change and credential-lifecycle revocations. No raw password is logged or audited.
- Password changes do not mutate HUMAN Node or role membership. Administrator reset for another HUMAN and out-of-band password recovery remain out of scope.
- PR #2 latest head `5a4e107ce86704eeee3a8f1ade8271344a3ff015` passed GitHub Actions run `49490459749`: 373 Core tests + 19 MCP tests = 392 total, zero failures, zero errors, zero skipped. Fresh PostgreSQL migration through V52 and jOOQ Codegen passed; generated schema baseline and diagnostic plugin artifact were produced. The PR is awaiting merge; do not describe this feature as merged until main contains it.


### Remaining limitations

1. Automatic cleanup/retention for expired delegated assertion rows is not implemented. V50 has an expiry index; an explicit bounded cleanup policy is still required before high-volume production use.
2. Natural expiry without a persisted state transition is not always recorded as a lifecycle event. HUMAN Credential administrator reset, suspend/revoke, and out-of-band recovery are not implemented; self-service password change is covered by V52.
3. General audit retention/export/WORM is not implemented and is not implied by append-only application repositories.
4. MCP client/host connection identity and token-cache partitioning remain an Agent Host responsibility (ADR-0017); first-party client acceptance is still required.
5. The production App Manifest resolver adapter remains external to Framework.
6. Live browser/MCP smoke, fixture startup, Gate echo, and MCP echo have not been performed against an isolated deployed Core/MCP environment.

### Deployment status

Production deployment remains unauthorized. No server deployment or secret provisioning has been performed. The next work is the final Node/Role/Gate authorization audit, then the isolated test-environment deployment package and live acceptance. The user does not need to perform an action at this checkpoint.
