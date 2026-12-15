# Framework Core Implementation Status

- Repository: `xinghunbuxiu/framework-core`
- Branch: `main` only
- Reconciled against code: `3d92525c22ba36738571b4e8f04f2e3f49080662`
- Reconciled on: 2026-12-15
- Latest documentation decision: ADR-0017 (MCP multi-server connection identity and token isolation)
- Production deployment: not authorized

This is the current implementation ledger. Older checkpoint prose previously appended to this file is superseded by this matrix. Accepted architecture decisions remain in `docs/adr/`; delivery sequencing remains in `docs/DELIVERY_CONTROL.md`.

Status meanings:
- **DONE**: implementation, acceptance tests, and CI are verified for the stated scope.
- **PARTIAL**: useful implementation exists, but one or more explicit acceptance conditions remain.
- **NOT STARTED**: no implementation is present.
- **BLOCKED**: implementation requires a concrete external contract or authorization not yet available.
- **OUT OF V1 SCOPE**: explicitly excluded from the v1 deliverable; not a claim that the capability exists.

## 1. Core domain

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| Node identity and CRUD | DONE | Node create/read/update/status, optimistic revision, logical tombstone and active-state checks |
| NodeType registry and validation | DONE | Versioned NodeType schemas, relation-rule validation, compatibility checks against live relations |
| Node attributes | DONE | JSON Schema validation and versioned writes |
| Node archival lifecycle | DONE | Archive metadata, revision protection, read-only behavior, dependent checks, Gate unregister and active-state guard; restore is intentionally outside v1 |
| Protected Node/NodeType/Node-attribute administration | DONE | 17 management actions are registered on `SYS/PLATFORM`; every action requires HUMAN authentication, exact Framework action authorization and an in-handler Platform Administrator check. Direct `NodeController`, `NodeTypeController`, and `NodeAttrController` routes were removed. Core administration grants are provisioned explicitly and cannot be granted to non-Platform-Administrator roles. PostgreSQL integration tests cover denial, administrator access, audit evidence and route removal. |
| Relation model | DONE | Directed relations, source-NodeType-scoped uniqueness/cardinality, directional cardinality, cycle rules, validity boundaries, actor/declarer provenance, relation mutation audit |
| Relation concurrency | DONE | PostgreSQL tests cover uniqueness, outgoing/incoming ONE_TO_ONE cardinality and reverse-edge acyclic races using transaction-scoped advisory locks |

## 2. Identity, authentication and authorization

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| HUMAN identity and credentials | PARTIAL | Normalized identity, PBKDF2 password hashing, authentication, lockout and self-service password change are implemented. Password change requires the current password, records HUMAN-attributed audit, increments credential revision and revokes all sessions, refresh tokens and session-bound OAuth grants. Administrator reset/recovery and credential suspend/revoke remain out of scope. |
| HUMAN sessions and access tokens | DONE | Online validation against current identity, credential, session and revision state; logout revokes the session |
| HUMAN refresh tokens | DONE | Opaque hashed tokens, rotation, replay detection and token-family/session revocation |
| OAuth Authorization Code + PKCE | DONE | Auth-owned client registry, exact redirect/resource binding, HUMAN consent/session binding, PKCE S256, one-time authorization-code exchange and opaque hashed access/refresh tokens |
| OAuth token introspection | DONE | Online validation checks token, grant, client, HUMAN session, credential/identity status and revisions, expiry, revocation, and exact protected-resource URI |
| OAuth token revocation (RFC 7009) | DONE | `POST /oauth/revoke` accepts token, optional client authentication and token-type hint; response is no-store and revocation is client/grant bound. Controller and PostgreSQL service behavior are covered by the current CI run |
| OAuth delegated HUMAN for MCP | PARTIAL | MCP validates OAuth access tokens and obtains delegated HUMAN context through trusted Core endpoints; the delegated assertion remains a short-lived `human_access` JWT rather than a dedicated Gate-audience-bound assertion type. |
| SERVICE credentials and tokens | DONE (runtime and credential lifecycle audit) | Platform-Administrator-only Auth Gate actions create/rotate/suspend/resume/revoke/get credentials; Client Credentials token issuance; signed 300-second SERVICE access token with online credential and identity validation. Secret is returned only on create/rotate. Create/rotate/suspend/resume/revoke and persisted expiry transitions have dedicated audit records with the validated HUMAN administrator or constrained SYSTEM actor. Failed authentication is not a credential-state mutation and remains in security/runtime evidence rather than the credential lifecycle table. |
| Dual-principal Gate authentication | DONE | SERVICE and HUMAN tokens remain independent; required principals are enforced separately and cannot substitute for one another |
| AUTH_ROLE Nodes and memberships | DONE | Protected role catalog; HUMAN membership and exact action grants use the shared Relation model |
| Framework action authorization | DONE | Exact target Node + exact action checks; App grant and HUMAN role grant are independent; current validity and Node/App lifecycle are checked; App actions additionally require the current trusted Manifest declaration and a grant bound to the same Manifest version + SHA-256 |
| Platform Administrator protection | DONE | Reserved role catalog and protected SYS/AUTH actions; first administrator provisioning is a controlled runbook, not public self-registration |
| App action request/review/grant/revoke | DONE | Gate-protected submission and administrator review; submission/review resolve the current App Manifest; request records immutable version + SHA-256; approval creates an exact action grant; rejection creates no grant; revoke closes the effective grant |
| App suspension/resume | DONE | Platform Administrator actions; suspended Apps cannot use SERVICE tokens or grants; credentials/grants are not silently destroyed |
| Canonical App Manifest version binding | PARTIAL | `framework-api` defines `AppManifestResolver`; Framework checks App identity, current version, exact action declaration and SHA-256 at request, review and runtime. Grants are ineffective when the current version/hash differs from the approved request. The production adapter to the authoritative external App registry remains unconfigured; without it App actions fail closed. |
| Legacy V13 role-permission conversion | PARTIAL | Legacy records are staged and a relation-backed conversion service exists; operator-triggered execution and full source/target reconciliation remain. This is only required when importing a database containing legacy V13 permission rows; fresh installations do not create such business grants. |

## 3. Gate and audit

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| Gate action registration and dispatch | DONE | Registered action lookup, input/output schema validation, active Node check and fixed invocation pipeline |
| External/internal boundary | DONE | External invocation rejects INTERNAL actions before authentication |
| In-process atomic Gate/Auth publication | DONE | Immutable snapshot publication, atomic batch registration, rollback on invalid contribution |
| In-process invocation draining | DONE | Per-Node admission closure and in-flight leases; plugin provider close waits for local drain |
| Multi-instance Gate/runtime consistency | PARTIAL | Gate registry and invocation leases are process-local. No durable peer propagation, per-instance participation or distributed invocation drain. Multi-instance runtime is unsupported. |
| Authorization decision audit | DONE | ALLOW/DENY events, correlation ID, SQL-scoped HUMAN/App/admin reads, bounded pagination and stable ordering |
| Auth identity/credential lifecycle audit | PARTIAL | Dedicated append-only lifecycle records now cover SERVICE credential lifecycle (V40), OAuth authorization-code exchange (V41), OAuth Client lifecycle (V42), OAuth Grant lifecycle (V43), HUMAN Session lifecycle (V44), HUMAN Refresh Token lifecycle (V45), and HUMAN Credential lifecycle (V46). OAuth token-level refresh issuance/rotation and natural expiry without a persisted state transition still require explicit coverage; actor provenance and runtime diagnostic-event boundaries remain under audit. |
| Relation mutation audit | DONE | Successful relation mutation actor/declarer provenance is recorded transactionally |
| General audit retention/export/WORM | NOT STARTED | No general event-retention, immutable export or WORM policy. These are not implied by the current authorization-decision audit. |

## 4. Plugin and release architecture

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| framework-api public SPI | DONE | Plain Java API artifact; no Spring or persistence dependency |
| Plugin package scanner | DONE | Metadata/schema/API/dependency/provider declaration validation, SHA-256 sidecar checks and dependency ordering |
| Provider loading and classloader lifecycle | DONE | Isolated classloader and provider/manifest contribution validation; trusted first-party plugins only |
| Content-addressed artifact persistence | PARTIAL | Immutable SHA-256 artifact storage and verification exist, but the production adapter is local-filesystem based |
| Plugin installation lifecycle | DONE (single instance) | Durable installation state, Node provisioning, provider start, atomic Gate publication, disable/uninstall and local drain |
| Plugin startup recovery | DONE (single instance) | Active installations recover from verified stored artifacts; recovery fails startup rather than exposing a partial active set |
| Cross-instance plugin lifecycle | OUT OF V1 SCOPE | v1 supports one active Core instance; ADR-0013 requires distributed artifact/lifecycle/drain acceptance before horizontal scale-out |
| Independent plugin artifact example | DONE | framework-test-plugin is a separate Maven JAR depending only on framework-api; the package script creates its SHA-256 sidecar |
| General plugin release automation | PARTIAL | Production plugin release provenance and automated independent release pipeline remain |
| Selective Core + Plugin deployment | NOT STARTED | No reproducible deployment assembly and dependency-resolution acceptance suite |
| Third-party/untrusted plugin execution | OUT OF V1 SCOPE | In-process classloaders are not a security sandbox. v1 is first-party/trusted only; arbitrary third-party code requires a separate process boundary and protocol. |

## 5. Agent integration and developer verification

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| REST Gate invocation | DONE | `POST /gate/invoke` is the canonical protected invocation boundary; optional UUID `X-Correlation-ID` is validated and propagated into the authorization audit record |
| Authenticated external Gate action catalog | DONE | `GET /gate/catalog` validates a SERVICE token and returns stable-sorted active EXTERNAL action IDs and schemas only; response is `no-store`; INTERNAL actions and inactive Nodes are excluded |
| Direct Core management HTTP boundary | DONE | Direct Node/NodeType/Node-attribute management controllers are removed. The only supported management path is the protected Gate action set; unauthenticated direct-route regression tests return 404. |
| Platform administrator continuity | DONE (code; live deployment acceptance pending) | Main commit `572b882e19e5f07e5280d1391ada50f8b21d3aa4` enforces serialized last-administrator protection, permanent-only administrator memberships, permanent retention of any HUMAN identity with administrator history, persistent one-shot bootstrap state shared by both bootstrap paths, and startup fail-closed validation. PostgreSQL concurrency and lifecycle acceptance tests pass. Production deployment remains unauthorized pending isolated live acceptance. |
| MCP Streamable HTTP adapter | DONE (server code; live acceptance pending) | Separate framework-mcp Spring Boot module uses Java MCP SDK 2.2.1, stateless Streamable HTTP, explicit origin/host validation, exact-resource OAuth introspection, `mcp:tools` scope enforcement, server-side SERVICE identity, and one-time Gate-audience-bound `delegated_human` assertions through `X-Delegated-Human-Authorization` for actions requiring both SERVICE and HUMAN. Direct HUMAN Gate authentication remains unchanged. Live deployed browser/MCP smoke remains pending. |
| MCP protocol/security acceptance | DONE | SDK-client tests cover discovery/list/call, Gate 403 mapping to MCP tool error, invalid input rejected before Gate dispatch, correlation and principal forwarding; invalid Host/SERVICE token filter tests pass |
| Static integration test console | PARTIAL | Cloudflare Pages production deployment is successful. Console supports HUMAN login/refresh/logout, Platform-Administrator SERVICE credential provisioning, SERVICE token issuance, REST Gate and MCP calls; credentials remain in page memory and test-environment confirmation is required. Live browser smoke against the user's deployed Core/MCP remains. |
| Dedicated test Node/plugin | PARTIAL | framework-test-plugin is a separate API-only Maven artifact and the framework-test-fixture profile creates its NodeType and installs framework.test.echo at startup. Package/checksum generation is CI-verified; live profile startup and echo invocation remain for isolated deployment acceptance. |
| CORS origin policy for test console | DONE | Core CORS uses an explicit configured HTTP(S) origin allowlist with wildcard origins rejected; MCP requires explicit origins and allowed hosts, validates Host/Origin before calling Core, and exposes correlation IDs. Core preflight allow/deny integration tests pass. |

## 6. Verification baseline

- Current code commit `b02caec7fcb6d8c39ad19b361606c913510f3846`: GitHub Actions CI run #1355 / `49479423502` succeeded on 2026-12-15. Maven Verify reported 359 Core tests + 19 MCP tests = 378 total, zero failures, zero errors, zero skipped.
- The run regenerated jOOQ from a fresh PostgreSQL 16 database using Flyway migrations through V50, verified the generated schema baseline, uploaded the schema/jOOQ artifact, and built the diagnostic plugin JAR plus SHA-256 sidecar.
- OAuth Token PostgreSQL tests cover V49 OAuth Refresh Token lifecycle audit, V50 delegated assertion persistence, sequential/concurrent replay, and independent consumption surviving an outer business rollback.
- Gate/MCP regression tests verify platform-owned actions cannot be granted to non-administrator roles and HUMAN-only actions are omitted from MCP tool discovery.
- CI workflow also validates the test-console JavaScript and shell scripts.
- ADR-0011 records the distributed consistency contract; ADR-0013 freezes the supported v1 topology as single-instance and defers scale-out.
- ADR-0012 records the MCP and test-console integration boundary.

A successful build does not complete a row unless the stated acceptance behavior is tested. An ADR or interface definition alone is not implementation evidence.
