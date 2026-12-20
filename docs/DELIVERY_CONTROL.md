# Framework Core Delivery Control

- Repository: `xinghunbuxiu/framework-core`
- Branch policy: `main` only; no feature branches.
- Latest code-verified baseline: `3d92525c22ba36738571b4e8f04f2e3f49080662` (CI run `49472013635`, #1311: 365 tests, zero failures/errors/skips; 346 Core + 19 MCP). jOOQ Codegen, Flyway fresh-database migration through V49, schema-baseline generation, test-console/shell validation, and diagnostic plugin packaging all passed.
- Latest documentation decision: ADR-0017, MCP multi-server connection identity and token isolation.
- Reconciled: 2026-12-15.
- Production deployment: not authorized.

This is the single execution and continuity control point. Architecture contracts live in `ARCHITECTURE_BASELINE.md`, accepted decisions in `adr/`, and code/test evidence in `IMPLEMENTATION_STATUS.md`. Do not create another overlapping status document.

## 1. Product goal and v1 boundary

Deliver a stable Framework foundation for independently developed first-party and external Apps. Core owns Node identity/lifecycle, NodeType contracts, Relations, Gate routing, HUMAN/SERVICE authentication, Framework-level authorization, platform governance, and security evidence.

The target Node/App owns its business workflow, business RBAC, and business-data authorization (organization/store/tenant/record ownership). Framework exact-action grants do not replace those checks.

Core v1 closeout requires:
- stable Node/NodeType/Relation, Gate, HUMAN/SERVICE Auth, Framework authorization and audit contracts;
- a trusted App Manifest resolver port; the production adapter remains with the owning App and App actions fail closed until it is configured;
- an independently deployable MCP adapter that invokes only through Gate;
- a separate static integration console and an opt-in harmless test plugin for isolated test environments;
- an explicit supported deployment topology: one active Core instance in v1.

Multi-instance plugin lifecycle, general plugin release automation, selective deployment assembly, third-party plugin sandboxing, MCP OAuth 2.1 discovery, and general audit retention/export are post-v1 capabilities, not reasons to delay the single-instance Core handoff.

Future business capabilities are not part of this closeout merely because Framework can host them. Organization/store business workflows, billing, messaging, file management, workflow engines, search, and other product capabilities should be implemented later as Nodes/Plugins/Apps through the frozen contracts, not pulled into Core speculatively.

Completion means implementation + acceptance tests + CI on `main`, not an ADR, DTO, table, stub, successful compile, or documentation-only commit.

## 2. Non-negotiable engineering rules

1. No compatibility layers, speculative fallbacks, silent defaults, or legacy architecture without a concrete accepted requirement.
2. Java 17, Spring Boot 3.3.5, PostgreSQL 16, Flyway and jOOQ. No second persistence framework, DB triggers/functions, or generic DB helper layer.
3. `framework-api` remains plain Java SPI/contracts; `framework-core` owns Core runtime, persistence and Spring integration.
4. Gate resolves registered actions; Auth validates trusted principals and Framework grants; target Nodes enforce their own business-data rules.
5. Manifest declaration is a request, not a grant. App grants and HUMAN role grants remain independent checks.
6. Caller-supplied IDs, role names, tenant IDs, or permission flags are never identity or authorization proof.
7. One coherent unit at a time on `main`: implement, test, commit, verify exact CI, then continue. Never create branches.
8. Do not deploy production or publish a public test endpoint without explicit user authorization.
9. Do not cross into another product repository to fill a Framework contract. Define the Framework-side port; implement the adapter with the owning App when that App exists.
10. Reopen accepted architecture only when code/test evidence proves a real contradiction.

## 3. Module map

| Area | Owns | Current position |
|---|---|---|
| Node / NodeType / Attributes | Node identity, type contracts, validation, attributes and archive lifecycle | Core CRUD and archive behavior implemented |
| Relation | Directed Node relationships, cardinality, validity, actor/declarer provenance and mutation audit | v1 contract and PostgreSQL concurrency tests verified |
| Auth / Identity | HUMAN and SERVICE credentials, sessions, tokens and lifecycle | HUMAN/SERVICE lifecycle, dual-principal validation and Platform-Administrator-only SERVICE credential lifecycle Gate actions verified |
| Auth / Roles | AUTH_ROLE Nodes, HUMAN membership and exact action grants | Relation-backed grants, protected actions and platform role catalog implemented |
| App governance | App request/review/grant/revoke, suspension and trusted App Manifest binding | Request lifecycle and suspension implemented; trusted App Manifest binding remains partial |
| Gate | Action registration, schema validation, invocation, authenticated action catalog and external/internal boundary | Protected Core administration actions and active EXTERNAL action catalog implemented; distributed consistency remains partial |
| Audit | Authorization decision and relation mutation evidence | Current scoped ALLOW/DENY reads and relation mutation audit implemented; general retention/export policy not implemented |
| Plugin runtime | Package scan, provider loading, install/recovery/disable/uninstall | Single-process lifecycle implemented; distributed lifecycle remains incomplete |
| Plugin release | Independent plugin artifact build/release and selective deployment | Selective assembly DONE (ADR-0071); release-manifest DONE (ADR-0075); CI assemble smoke DONE (ADR-0077); Ed25519 publisher signature DONE (ADR-0085); publisher key lifecycle DONE (ADR-0090); filesystem registry publish/sync DONE (ADR-0091); HTTP/OCI registry protocol remains out of v1 |
| MCP adapter | Agent protocol transport mapping to Gate | Separate `framework-mcp` module implemented with MCP Java SDK 2.2.1; stateless Streamable HTTP, Gate-only invocation, independent SERVICE/HUMAN forwarding and origin/host validation tested |
| Test console | Separate static REST/MCP integration client | Cloudflare Pages production deployment successful; HUMAN login/refresh/logout, SERVICE credential provisioning/token issuance, REST/MCP calls and memory-only credential handling implemented; live browser smoke against deployed Core/MCP remains |

## 4. Ordered closeout board

Status meanings: DONE = implementation, acceptance tests and CI verified; PARTIAL = implementation exists but acceptance is incomplete; BLOCKED = a concrete external contract/authorization is unavailable; NOT STARTED = no implementation.

### P0 — Close the exposed management boundary and freeze the Core contract

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| BASE-01 | Reconcile architecture baseline, implementation ledger and delivery board against actual code | DONE | No stale contradictory status; every DONE row links to code/tests/CI; one source of truth for next action |
| SEC-01 | Remove unauthenticated direct Node/NodeType/Node-attribute management routes and expose management only through Platform-Administrator-protected Gate actions | DONE | No unauthenticated mutation or private-data read route remains; management actions require a validated single HUMAN + Platform Administrator; all operations pass Gate schema/authz/audit; negative HTTP/Gate tests prove bypass is closed |
| BASE-02 | Freeze Core v1 module ownership, public contracts, supported topology and explicit exclusions | DONE | ADR-0013 fixes the single-instance v1 topology, ownership boundaries and post-v1 exclusions; external App Manifest adapter remains an explicit fail-closed integration point |

### P1 — Close App authorization and Gate integration contracts

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| APP-01 | Bind App action requests and runtime grants to the authoritative current Manifest version and content | PARTIAL | `AppManifestResolver` and runtime enforcement are implemented. Requests and grants are bound to exact version + SHA-256; new versions make old grants ineffective. Production adapter to the authoritative external App registry is not configured; App actions fail closed until it is. Isolated/dev sandbox resolver shipped (ADR-0110) so App DX is unblocked without a production registry. |
| GATE-01 | Provide authenticated read-only catalog of active EXTERNAL Gate actions | DONE | schemaVersion 2: EXTERNAL actions + capability/nodeType + packs projection (ADR-0111); INTERNAL/provider internals never exposed; incomplete packs return empty actions |
| GATE-02 | Preserve existing external/internal invocation boundary | DONE | Gate rejects INTERNAL actions before authentication; regression tests remain green |

### P2 — Agent and developer integration path

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| MCP-01 | Implement independent `framework-mcp` Streamable HTTP adapter | DONE | MCP `2026-07-28` stateless Streamable HTTP; optional `server/discover`, `tools/list`, `tools/call`; no initialize handshake/session; validate protocol/routing headers; SERVICE and optional HUMAN credentials forwarded independently; all calls invoke `/gate/invoke`; no duplicate authorization; do not claim OAuth 2.1 discovery without a real AS flow |
| MCP-02 | Add MCP protocol and security acceptance tests | DONE | SDK-client tests cover server/discover, tools/list, tools/call, Gate denial mapped to MCP tool error, invalid input rejected before Gate dispatch, correlation and independent principals; filter tests reject invalid Host and SERVICE token |
| TEST-01 | Build static `framework-test-console` for Cloudflare Pages | PARTIAL | Production Pages deployment is successful at `https://framework-test-console.pages.dev`; HUMAN login and SERVICE credential/token workflows are implemented; catalog packs + submit-pack UI (ADR-0112); pending list + review-batch UI (ADR-0113); live browser smoke against the user's isolated Core/MCP deployment remains |
| TEST-02 | Add a harmless test Node/plugin and environment setup guide | PARTIAL | Separate framework-test-plugin builds against framework-api only; the explicit framework-test-fixture profile creates its NodeType and installs the echo action; default production profile does not register it. Startup installation and REST/MCP echo remain to be verified in the user's isolated test deployment |

### P3 — Post-v1 scale-out and release automation (not a v1 deployment blocker)

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| PLUG-01 | Complete multi-instance plugin lifecycle consistent with ADR-0011 | OUT OF V1 SCOPE | v1 is explicitly single-instance; shared artifact storage, per-instance participation, distributed leases, liveness/fencing and two-instance tests are required before horizontal scale-out |
| PLUG-02 | Establish general independently versioned plugin release automation | PARTIAL | Fixture API-only; ADR-0075/0077/0085/0090/0091 filesystem registry; HTTP/OCI remote protocol remain out of v1 |
| REL-01 | Reproducible selective deployment of Core + chosen plugins | DONE (unit) | ADR-0071; planner expands JAR deps; assembler copies + re-scans fail-closed; `scripts/assemble-selective-release.sh`; runtime install/enable still requires ACTIVE deps in-process |

### P4 — Final acceptance and v1 freeze

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| QA-01 | Run complete security, migration, concurrency, recovery and protocol acceptance suite | DONE | Exact code commit `6ee3bda58baf46e6a0d77b5a4570a96604852e1b` passed CI run `49000047511`: 268 tests, zero failures/errors/skips, including HUMAN-admin SERVICE credential provisioning, Client Credentials issuance, Gate catalog validation, immediate revocation, PostgreSQL integration and MCP negative paths |
| QA-02 | Verify install/deploy/first-admin/backup/restart/upgrade runbooks | PARTIAL | Core/MCP deployment, first-admin and isolated test-environment instructions are documented; clean external deployment and live restart/upgrade verification await user deployment |
| QA-03 | Freeze Core v1 and hand off deployment package | PARTIAL | v1 scope and deployment boundary are frozen; code and runbooks are ready for handoff; live deployment smoke test remains with the user |

## 5. Multi-instance safety contract

ADR-0011 is accepted and remains the target. PostgreSQL stores durable plugin installation state/revision; Gate handlers, classloaders, providers and local invocation leases remain process-local.

Required implementation order:
1. Shared immutable artifact-store port and production adapter; verify SHA-256 on every read.
2. Durable ordered lifecycle change records written in the same transaction as installation transitions.
3. Per-instance participation and distributed invocation leases with bounded liveness and deployment fencing.
4. Reconciliation from authoritative installation state; reject stale revisions before publication.
5. Two independently constructed runtime instances sharing PostgreSQL and the same artifact store.

Acceptance must prove install visibility on a second instance; disable closes admission on both; disable cannot complete while either instance has an in-flight call; completion occurs after both drain; restart reconciles; stale revisions cannot publish. Polling alone or a shared database flag is not sufficient. Until these tests pass, multi-instance plugin lifecycle is unsupported.

## 6. App Manifest ownership boundary

Framework must not depend on `ai_business` or another specific App repository. The App owns its canonical published Manifest and version lifecycle. Framework defines a trusted resolver port that receives the authenticated App identity and requested immutable version and returns the canonical declaration needed to validate the exact action. The adapter is implemented by the owning App/integration when that App is built. If no trusted resolver is configured, App action request submission fails closed; there is no fallback to the Gate Node Manifest version.

## 7. MCP and test-console boundary

ADR-0012 is accepted. MCP is a transport adapter, not a Node, Plugin, business feature or authorization authority. MCP tools advertise only active EXTERNAL Gate actions; discovery does not grant access. Every tool call passes through the existing Gate pipeline. The static test console is independently hosted and never required by production Core runtime. The user explicitly authorized and the assistant deployed the console to Cloudflare Pages at `https://framework-test-console.pages.dev`; this does not authorize production Core/MCP deployment.

## 8. Continuity and delivery protocol

1. Read this file, `IMPLEMENTATION_STATUS.md`, `ARCHITECTURE_BASELINE.md`, relevant ADRs and current `main` HEAD.
2. Inspect the actual implementation and tests before changing a status or starting a task.
3. Execute the first unfinished item in dependency order; reorder only when code evidence proves a dependency.
4. For each bounded slice: focused tests, full CI, commit on `main`, verify the exact commit's workflow result, update both ledgers.
5. Never mark a design-only or docs-only change as implementation completion.
6. Do not deploy production or publish the test console; the user deploys after handoff.
7. Report concise verified facts: changed paths, commit, tests, CI, blocker and next task.

## 9. Immediate next action

BASE-01, BASE-02, SEC-01, GATE-01/02 and MCP-01/02 are complete. SERVICE credential lifecycle is now exposed through HUMAN Platform-Administrator-protected Auth Gate actions; the test console can log in as HUMAN, create a SERVICE credential, exchange Client Credentials for a SERVICE token, refresh/logout HUMAN sessions, and exercise REST/MCP. Cloudflare Pages deployment is successful at https://framework-test-console.pages.dev. CI run 49000047511 passed 268 tests with zero failures/errors/skips. Remaining acceptance: deploy Core and MCP to an isolated test environment, provision the first Platform Administrator, ensure the APP / APP Instance / SERVICE Identity relation chain exists, and perform browser login, token issuance, Gate echo and MCP echo. TEST-02 live fixture startup and echo acceptance remain pending. The production App Manifest resolver adapter remains external; App actions fail closed until configured. v1 supports one active Core instance; multi-instance plugin lifecycle is deferred. After live REST/MCP acceptance, begin the next business module through the frozen Gate/API contracts. Do not duplicate the external App Manifest registry in Framework.


## 8. Current checkpoint — 2026-12-15

This section supersedes earlier verification counts and checkpoint dates in this file and older acceptance notes where they conflict.

### Verified current main

- Code HEAD: `b02caec7fcb6d8c39ad19b361606c913510f3846`.
- CI run #1355 / `49479423502`: success.
- Maven Verify: 359 Core tests + 19 MCP tests = 378; 0 failures, 0 errors, 0 skipped.
- Fresh PostgreSQL 16 Flyway migration through V50 and jOOQ Codegen passed.
- Generated schema baseline verification/upload and diagnostic plugin JAR + SHA-256 generation passed.

### Completed Auth and Gate work

- RFC 7009 OAuth token revocation is implemented and covered.
- V49 adds transactional OAuth Refresh Token issuance/rotation audit.
- V50 adds one-time Gate-bound delegated HUMAN assertions.
- MCP sends the dedicated `X-Delegated-Human-Authorization` header only for actions requiring both SERVICE and HUMAN; HUMAN-only actions are excluded from MCP tool discovery.
- Gate enforces exact audience, service binding, current OAuth/HUMAN state, one-time consumption, session-first locking, and no fallback to ordinary HUMAN token validation.
- Platform-owned Gate actions can only be granted to the reserved Platform Administrator role, independent of action-name prefix.
- Sequential replay, concurrent replay, direct HUMAN regression, wrong claims, and outer business rollback tests pass.
- Introspection and delegation endpoints return no-store responses.

### Remaining engineering work before deployment

1. Platform Administrator continuity implementation is in PR `security/platform-admin-continuity`: permanent membership, serialized last-admin checks, administrator identity retention, one-shot bootstrap marker and startup fail-closed validation. Merge only after PostgreSQL concurrency and full CI pass. Out-of-band recovery when every administrator credential is lost is deliberately not implemented; it requires a separate reviewed operator-authentication and audit design.
2. Complete the final Node/Role/Gate authorization audit, including role scope and the relationship between Framework-global roles and App-owned business roles.
3. Define bounded cleanup/retention for expired V50 delegated assertion rows before high-volume production use. General audit retention/export/WORM remains separate.
4. Self-service HUMAN password change is implemented in PR `auth/human-password-change`: current password verification, PBKDF2 rehash, credential revision increment, HUMAN-attributed audit, and revocation of all sessions/refresh tokens/session-bound OAuth grants. Administrator reset for another account, credential suspension/revocation and out-of-band recovery remain separate scope decisions.
5. Complete the external production App Manifest resolver adapter and the Agent Host multi-MCP connection/token-store acceptance (ADR-0017).
6. Prepare an isolated test-environment deployment package and perform live browser login, OAuth consent/token, REST Gate, MCP discovery/call, fixture startup, and echo acceptance.
7. Only after those checks, request approval for any deployment. Production deployment remains unauthorized.

### User action required now

None. Continue repository-side audit and implementation on `main`. Do not ask for server secrets and do not deploy production. Notify the user only when an isolated test environment is ready for explicit approval.
