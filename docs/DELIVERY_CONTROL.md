# Framework Core Delivery Control

- Repository: `xinghunbuxiu/framework-core`
- Branch policy: `main` only; no feature branches.
- Baseline HEAD at control-plan creation: `18ec291ec68ff883d7a0ba30ba5a4ce20742a858`.
Latest code-verified commit: `36120e9ba2cedadb120b8e3a7ad32c82314757ec`.
- Last reconciled: 2026-12-11.
- Production deployment: not authorized by this plan.

This file is the continuity and execution control point. Detailed design remains in `ARCHITECTURE_BASELINE.md`, accepted decisions remain in `adr/`, and capability evidence remains in `IMPLEMENTATION_STATUS.md`. Do not create overlapping status documents.

## 1. Product goal

Deliver a stable, independently extensible Framework Core for external and first-party Apps. Framework owns Node identity/lifecycle, Manifest capability declarations, Gate routing, Framework authentication, Framework-level authorization, platform governance, and security evidence. Apps own their business workflows, business RBAC, and business-data authorization.

Completion means an implemented, tested, CI-verified capability on `main`, not merely an ADR, DTO, table, stub, or successful compile.

## 2. Non-negotiable engineering rules

1. No compatibility layers, speculative fallbacks, silent defaults, or legacy architecture unless a concrete accepted requirement proves they are necessary.
2. Use Java 17, Spring Boot 3.3.5, PostgreSQL 16, Flyway, and jOOQ. Do not add another persistence framework, DB triggers/functions, or generic DB helper layer.
3. `framework-api` remains plain Java SPI/contracts; `framework-core` owns runtime, persistence, and Spring integration.
4. Gate resolves registered actions; Auth validates trusted principals and Framework grants; target Nodes enforce their own business-data rules.
5. App Manifest declaration is a request, not a grant. HUMAN role grants and App grants remain independent checks.
6. Caller-supplied IDs, role names, tenant IDs, or permission flags are never identity or authorization proof.
7. One active line of work on `main`. Finish a coherent unit, test it, commit it, verify CI, then start the next. Never create branches unless the user explicitly changes this rule.
8. Do not deploy production without explicit user authorization.
9. Stop for user input only when a real product decision, security boundary, destructive operation, or unavailable external authorization blocks safe progress.

## 3. Module map and boundaries

| Module | Owns | Current delivery position |
|---|---|---|
| Node / NodeType / Attributes | Node identity, type contracts, lifecycle, attributes | Core CRUD and archive lifecycle implemented; continue only on evidenced gaps |
| Relation | Directed Node relationships, cardinality, validity, actor/declarer provenance, mutation evidence | v1 relation contract verified: actor/declarer provenance, relation audit, cardinality/cycle/uniqueness, validity boundaries and transaction-scoped concurrency; CI 240 tests passed |
| Auth / Identity | HUMAN and SERVICE identities, credentials, sessions, tokens | HUMAN/SERVICE lifecycle, combined-principal validation, logout/revocation and expiry at protected Gate boundary verified |
| Auth / Roles | AUTH_ROLE Nodes, HUMAN membership, exact action grants | Protected SYS/AUTH role actions and reviewed Platform Administrator/Developer catalog implemented; legacy V13 permission conversion remains a separate migration task |
| App governance | App identity, App Manifest binding, exact action requests/grants, operational suspension | Request/review/grant/revoke and reversible App suspension are Gate/PostgreSQL verified; canonical Manifest binding awaits a trusted published-version resolver in `ai_business` |
| Gate / Manifest | Entry registration, action resolution, validation, invocation pipeline | Dispatch and policy projection exist; durable/multi-instance registration and full exposure boundary remain incomplete |
| Authorization audit | Decision write, correlation, scoped read | ALLOW/DENY write, correlation, scoped HUMAN/App/admin read through Gate and SQL-before-pagination isolation verified |
| Plugin delivery/runtime | Scan, validate, load, lifecycle, independent packaging/release | Scanner/provider foundations exist; coordinator, lifecycle, isolated deployment and independent release incomplete |
| Engineering/release | ADRs, migration evidence, task ledger, CI and artifact provenance | ADRs and implementation ledger exist; this delivery-control file closes continuity gap |

## 4. Ordered delivery board

Statuses: DONE = code + acceptance tests + CI for the delivered commit; IN PROGRESS = actively being implemented; PARTIAL = meaningful implementation exists but acceptance is incomplete; NOT STARTED = no production implementation.

### P0 — Close the current authorization/audit vertical slice

| ID | Work item | Status | Acceptance evidence |
|---|---|---|---|
| AUD-01 | Add jOOQ audit repository query with HUMAN/App/admin row predicates applied in SQL, stable ordering, bounded pagination, and narrowing filters | DONE | Commit `cdd6b5a`; PostgreSQL isolation/pagination/filter tests; CI run `48815869306`, 225 tests passed |
| AUD-02 | Add read authorization boundary deriving HUMAN/App identity only from validated AuthenticatedContext and using PlatformAdministratorGuard for full access | DONE | Guarded HUMAN/App scope; unit and Gate PostgreSQL tests; CI run `48817965824` passed 230 tests |
| AUD-03 | Register explicit audit-read actions under SYS/AUTH and route through Gate; no generic table/query endpoint | DONE | `auth.audit.read-human` and `auth.audit.read-app`; Manifest and Gate integration tests; CI run `48817965824` passed |
| AUD-04 | Add PostgreSQL end-to-end audit read tests | DONE | Cross-HUMAN, cross-App, dual-principal, administrator full read, and caller-supplied identity rejection verified on PostgreSQL; CI run `48817965824` passed |
| AUD-05 | Reconcile implementation ledger and CI evidence for the exact delivery commit | DONE | Ledger reconciled; code commit `aab2f3d`; CI run `48817965824`, 230 tests, 0 failures/errors/skips |

### P1 — Finish authentication and authorization acceptance

| ID | Work item | Status | Acceptance evidence |
|---|---|---|---|
| AUTH-01 | Complete the combined HUMAN + SERVICE Gate acceptance matrix | DONE | Dual-principal Gate tests now prove missing principals/grants, independent exact grants, revocation, wrong-App and wrong-action denial; CI run `48819594157`, 230 tests passed |
| AUTH-02 | Reconcile App request → review → grant → revoke lifecycle through real Gate actions | DONE | PostgreSQL Gate test covers submit, pre-approval deny, administrator approval, grant, successful invocation, revoke, post-revoke deny, rejected request and persisted review; CI run `48821563541`, 231 tests passed |
| AUTH-03 | Verify all role administration actions and administrator protection | DONE | PostgreSQL Gate test covers create/assign/grant/read/revoke; Platform Administrator succeeds, ordinary HUMAN is denied; role invocation loses access after membership revoke; CI run `48823193840`, 232 tests passed |
| AUTH-04 | Verify token/session/credential revocation and expiry at protected invocation boundary | DONE | PostgreSQL Gate test proves HUMAN logout and session expiry, SERVICE credential revocation and expiry all reject previously issued access tokens; CI run `48824162309`, 233 tests passed |

### P2 — Complete platform relationship and governance contracts

| ID | Work item | Status | Acceptance evidence |
|---|---|---|---|
| REL-01 | Finish actor-aware relation transition APIs and audit semantics | DONE | Service/HUMAN actor resolver, App-as-declarer provenance, spoofed source/declarer denial, platform-only relation denial and relation audit provenance verified in PostgreSQL; CI run `48824162309` passed 233 tests |
| REL-02 | Verify relation concurrency, cardinality, cycle and validity boundaries on PostgreSQL CI | DONE | PostgreSQL races cover GLOBAL uniqueness and outgoing/incoming ONE_TO_ONE cardinality; acyclic test holds the first transaction open, proves the graph advisory lock is occupied from a second connection, then verifies the reverse edge is denied; CI run `48834037715` passed 240 tests |
| PLAT-01 | Define and implement reviewed platform role catalog declarations | DONE | Versioned JSON catalog provisions stable Platform Administrator/Developer AUTH_ROLE Nodes; exact identity/version reconciliation, legacy Admin adoption, metadata conflict rejection, reserved Node protection, no implicit grants; CI run `48834037715` passed 240 tests |
| APP-01 | Bind App Node to the canonical A2 App Manifest, enforce exact declared permissions, and complete App operational lifecycle | PARTIAL | App suspension/resume is Gate/PostgreSQL verified with HUMAN mutation audit; Manifest binding waits for the `ai_business` durable published-version resolver; Framework will not duplicate the full asset registry |

### P3 — Complete extensibility and deployment architecture

| ID | Work item | Status | Acceptance evidence |
|---|---|---|---|
| GATE-01 | Complete durable registration and multi-instance consistency | PARTIAL | Defined persistence/refresh boundary and multi-instance integration tests |
| GATE-02 | Complete external/internal invocation boundary | PARTIAL | Internal entries cannot be invoked externally; explicit tests |
| PLUG-01 | Complete plugin runtime coordinator and install/enable/disable/upgrade/rollback/uninstall lifecycle | PARTIAL | Atomic lifecycle tests and failure semantics |
| PLUG-02 | Establish independently versioned and released plugin artifacts | NOT STARTED | Plugin builds against framework-api only and has independent release provenance |
| REL-03 | Define selective deployment of Core plus selected plugins | NOT STARTED | Reproducible minimal deployment and dependency resolution tests |

## 5. Immediate execution target

Continue APP-01 through the external ownership boundary defined in ADR-0010. The canonical App Manifest schema is in `a2-protocol`; the full asset/version registry is owned by `ai_business`. Its current AssetRegistry is in-memory and it has no production PostgreSQL AssetRepository or exact published-version read API. Do not create a second Manifest registry in Framework. Next, make the runtime registry durable and expose a trusted exact-version read contract; then implement the Framework resolver/binding and replace the current Gate-Manifest-version placeholder. Keep permissions as exact Gate action IDs; declaration is not grant; Platform Administrator approval remains required.

## 6. Continuity protocol for every new session

1. Read this file, `docs/IMPLEMENTATION_STATUS.md`, the relevant ADRs, and the current `main` HEAD.
2. Inspect the actual code and tests for the active task. Never infer completion from this board alone.
3. Resume the first unfinished item in the ordered board unless a dependency discovered in code requires a documented reorder.
4. Do not repeat accepted architecture debates. Reopen a decision only when implementation evidence reveals a real contradiction.
5. After each coherent vertical slice: run focused tests, run the required full CI, commit to `main`, verify the exact commit's workflow result, then update this board and the implementation ledger.
6. Keep the next action concrete enough that another session can execute it without asking the user to restate the goal.
7. Report only verified facts: changed files, commit, tests, CI, blockers, and next task.

## 7. Current next action

Continue APP-01 with the canonical registry dependency. Implement the production AssetRepository and exact published-version read API in `ai_business`; then add the Framework-side trusted resolver and bind App Nodes to immutable Manifest versions. The App suspension sub-slice is complete and CI-verified. Do not add a parallel Manifest store or accept caller-supplied permissions as trusted data.


## External protocol dependency

- Canonical App Manifest schema: `xinghunbuxiu/a2-protocol`, `protocols/app-manifest/1.0.0/schema.json`.
- Full App Manifest asset/version lifecycle: `xinghunbuxiu/ai_business`.
- Current `ai_business` state: in-memory `AssetRegistry`; PostgreSQL schema and `AssetRepository` port exist, but no production PostgreSQL repository or exact published-version read API.
- Framework must not duplicate the full Manifest registry. It will consume a trusted exact-version result and keep only the authorization binding/projection required for Gate checks.
- The current App request `manifestVersion` check still conflates the Gate Node Manifest version with the App Manifest semantic version; ADR-0010 records this as an open correction.
