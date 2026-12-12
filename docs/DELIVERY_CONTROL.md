# Framework Core Delivery Control

- Repository: `xinghunbuxiu/framework-core`
- Branch policy: `main` only; no feature branches.
- Latest code-verified baseline: `496193a693807c49b472655d86085a2bb24cdc46` (CI `48951655695`: 258 tests, zero failures/errors/skips; 254 Core tests + 4 MCP tests).
- Latest documentation decision: ADR-0012, MCP adapter and integration test console.
- Reconciled: 2026-12-12.
- Production deployment: not authorized.

This is the single execution and continuity control point. Architecture contracts live in `ARCHITECTURE_BASELINE.md`, accepted decisions in `adr/`, and code/test evidence in `IMPLEMENTATION_STATUS.md`. Do not create another overlapping status document.

## 1. Product goal and v1 boundary

Deliver a stable Framework foundation for independently developed first-party and external Apps. Core owns Node identity/lifecycle, NodeType contracts, Relations, Gate routing, HUMAN/SERVICE authentication, Framework-level authorization, platform governance, and security evidence.

The target Node/App owns its business workflow, business RBAC, and business-data authorization (organization/store/tenant/record ownership). Framework exact-action grants do not replace those checks.

Core v1 closeout also requires:
- a trusted App Manifest version-binding contract, without making Framework depend on a particular App repository;
- independently deployable MCP protocol adapter that invokes only through Gate;
- a separate static integration test console and a non-production test action;
- independently versioned plugin delivery and a reproducible Core + selected-plugin deployment;
- an explicit and tested runtime topology. Multi-instance support is not claimed until distributed lifecycle/drain tests pass.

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
| Auth / Identity | HUMAN and SERVICE credentials, sessions, tokens and lifecycle | HUMAN/SERVICE lifecycle and dual-principal validation verified |
| Auth / Roles | AUTH_ROLE Nodes, HUMAN membership and exact action grants | Relation-backed grants, protected actions and platform role catalog implemented |
| App governance | App request/review/grant/revoke, suspension and trusted App Manifest binding | Request lifecycle and suspension implemented; trusted App Manifest binding remains partial |
| Gate | Action registration, schema validation, invocation, authenticated action catalog and external/internal boundary | Protected Core administration actions and active EXTERNAL action catalog implemented; distributed consistency remains partial |
| Audit | Authorization decision and relation mutation evidence | Current scoped ALLOW/DENY reads and relation mutation audit implemented; general retention/export policy not implemented |
| Plugin runtime | Package scan, provider loading, install/recovery/disable/uninstall | Single-process lifecycle implemented; distributed lifecycle remains incomplete |
| Plugin release | Independent plugin artifact build/release and selective deployment | Not started |
| MCP adapter | Agent protocol transport mapping to Gate | Separate `framework-mcp` module implemented with MCP Java SDK 2.2.1; stateless Streamable HTTP, Gate-only invocation, independent SERVICE/HUMAN forwarding and origin/host validation tested |
| Test console | Separate static REST/MCP integration client | Static `framework-test-console` and explicit Core/MCP CORS allowlists implemented; deployment and live smoke test remain |

## 4. Ordered closeout board

Status meanings: DONE = implementation, acceptance tests and CI verified; PARTIAL = implementation exists but acceptance is incomplete; BLOCKED = a concrete external contract/authorization is unavailable; NOT STARTED = no implementation.

### P0 — Close the exposed management boundary and freeze the Core contract

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| BASE-01 | Reconcile architecture baseline, implementation ledger and delivery board against actual code | DONE | No stale contradictory status; every DONE row links to code/tests/CI; one source of truth for next action |
| SEC-01 | Remove unauthenticated direct Node/NodeType/Node-attribute management routes and expose management only through Platform-Administrator-protected Gate actions | DONE | No unauthenticated mutation or private-data read route remains; management actions require a validated single HUMAN + Platform Administrator; all operations pass Gate schema/authz/audit; negative HTTP/Gate tests prove bypass is closed |
| BASE-02 | Freeze Core v1 module ownership, public contracts, dependencies and explicit exclusions | NOT STARTED | Reviewed dependency map and v1 acceptance matrix; no unresolved ownership overlap |

### P1 — Close App authorization and Gate integration contracts

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| APP-01 | Bind App action requests and runtime grants to the authoritative current Manifest version and content | PARTIAL | `AppManifestResolver` and runtime enforcement are implemented. Requests and grants are bound to exact version + SHA-256; new versions make old grants ineffective. Production adapter to the authoritative external App registry is not configured; App actions fail closed until it is. |
| GATE-01 | Provide authenticated read-only catalog of active EXTERNAL Gate actions | DONE | Only EXTERNAL actions and public schemas are returned to a validated SERVICE principal; INTERNAL actions and provider internals are never exposed |
| GATE-02 | Preserve existing external/internal invocation boundary | DONE | Gate rejects INTERNAL actions before authentication; regression tests remain green |

### P2 — Agent and developer integration path

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| MCP-01 | Implement independent `framework-mcp` Streamable HTTP adapter | DONE | MCP `2026-07-28` stateless Streamable HTTP; optional `server/discover`, `tools/list`, `tools/call`; no initialize handshake/session; validate protocol/routing headers; SERVICE and optional HUMAN credentials forwarded independently; all calls invoke `/gate/invoke`; no duplicate authorization; do not claim OAuth 2.1 discovery without a real AS flow |
| MCP-02 | Add MCP protocol and security acceptance tests | PARTIAL | SDK-client integration proves server/discover, tools/list and tools/call; filter tests reject invalid host and SERVICE token; GateClient test proves independent principal forwarding. Explicit MCP-level denied-action and invalid-input schema cases remain. |
| TEST-01 | Build static `framework-test-console` for Cloudflare Pages | PARTIAL | Static page, memory-only credentials, REST/MCP calls, protocol metadata, request correlation display, Core CORS allowlist and MCP CORS/host allowlist are implemented and CI-verified. Cloudflare Pages deployment and live browser smoke test remain. | REST + MCP endpoint configuration; explicit Core/MCP CORS allowlists; SERVICE auth, optional HUMAN login, catalog, invocation, negative tests and correlation display; current stateless protocol checks; no persistent browser credential storage |
| TEST-02 | Add a harmless test Node/plugin and environment setup guide | NOT STARTED | Positive/negative integration path works in a test deployment; fixture is never registered in production by default; explicit CORS origin allowlist |

### P3 — Complete plugin and deployment guarantees

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| PLUG-01 | Complete multi-instance plugin lifecycle consistent with ADR-0011 | PARTIAL | Shared immutable artifact storage with SHA-256 verification; durable ordered lifecycle changes; per-instance participation and distributed invocation leases; explicit liveness/fencing; two-instance PostgreSQL tests |
| PLUG-02 | Establish independently versioned and released plugin artifacts | NOT STARTED | Plugin builds against `framework-api` only; independent version/release provenance; no dependency on Core implementation packages |
| REL-01 | Reproducible selective deployment of Core + chosen plugins | NOT STARTED | Minimal deployment resolves declared plugin dependencies and starts/recoveries deterministically; missing/incompatible artifacts fail closed |

### P4 — Final acceptance and v1 freeze

| ID | Work item | Status | Acceptance |
|---|---|---|---|
| QA-01 | Run complete security, migration, concurrency, recovery and protocol acceptance suite | NOT STARTED | Full CI passes on exact final commit; no skipped required tests; negative paths included |
| QA-02 | Verify install/deploy/first-admin/backup/restart/upgrade runbooks | NOT STARTED | Clean environment can be deployed and operated using documented steps |
| QA-03 | Freeze Core v1 and hand off deployment package | NOT STARTED | All v1 rows DONE; known limitations explicit; user receives exact commit, CI evidence and deployment instructions |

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

ADR-0012 is accepted. MCP is a transport adapter, not a Node, Plugin, business feature or authorization authority. MCP tools advertise only active EXTERNAL Gate actions; discovery does not grant access. Every tool call passes through the existing Gate pipeline. The static test console is independently hosted and never required by production Core runtime. Use Cloudflare Pages by default; GitHub Pages is only an alternate static host. Do not publish either endpoint without user authorization.

## 8. Continuity and delivery protocol

1. Read this file, `IMPLEMENTATION_STATUS.md`, `ARCHITECTURE_BASELINE.md`, relevant ADRs and current `main` HEAD.
2. Inspect the actual implementation and tests before changing a status or starting a task.
3. Execute the first unfinished item in dependency order; reorder only when code evidence proves a dependency.
4. For each bounded slice: focused tests, full CI, commit on `main`, verify the exact commit's workflow result, update both ledgers.
5. Never mark a design-only or docs-only change as implementation completion.
6. Do not deploy production or publish the test console; the user deploys after handoff.
7. Report concise verified facts: changed paths, commit, tests, CI, blocker and next task.

## 9. Immediate next action

BASE-01, SEC-01 and GATE-01 are complete. The App Manifest resolver contract and version/hash enforcement are implemented; its production adapter remains an external App integration. MCP-01 is implemented and MCP protocol tests are partially complete. The static test console and explicit Core/MCP CORS boundaries are implemented; deployment and live browser smoke testing remain. Latest exact code commit `496193a` passed CI run `48951655695` with 258 tests and no failures, errors or skips. The 17 Core registry management actions run through Gate with Platform Administrator enforcement; `/gate/catalog` exposes only active EXTERNAL actions. Next: begin PLUG-01 at step 1 by reviewing the existing artifact-store port and local adapter, then implement shared immutable artifact storage. Do not duplicate the external App Manifest registry in Framework. No new business modules until Core v1 is frozen.
