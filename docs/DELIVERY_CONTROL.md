# Framework Core Delivery Control

- Repository: `xinghunbuxiu/framework-core`
- Branch policy: `main` only; no feature branches.
- Baseline HEAD at control-plan creation: `18ec291ec68ff883d7a0ba30ba5a4ce20742a858`.
Latest code-verified commit: `a1bd28e347bd995c327041a227f4c31e35927f4e`.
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
| Relation | Directed Node relationships, cardinality, validity, actor/declarer provenance, mutation evidence | Substantial implementation; actor-aware transition API and remaining verified concurrency/CI evidence need reconciliation |
| Auth / Identity | HUMAN and SERVICE identities, credentials, sessions, tokens | Main credential and token lifecycles implemented; end-to-end combined-principal acceptance still incomplete |
| Auth / Roles | AUTH_ROLE Nodes, HUMAN membership, exact action grants | Relation-backed services and protected SYS/AUTH actions exist; platform role catalog and remaining governance need completion |
| App governance | App identity, App Manifest requests, review, grants, revocation | Request/review services and SYS/AUTH actions exist; full App Manifest registration/governance lifecycle remains incomplete |
| Gate / Manifest | Entry registration, action resolution, validation, invocation pipeline | Dispatch and policy projection exist; durable/multi-instance registration and full exposure boundary remain incomplete |
| Authorization audit | Decision write, correlation, scoped read | Write and correlation implemented; scoped read API not implemented |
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
| REL-02 | Verify relation concurrency, cardinality, cycle and validity boundaries on PostgreSQL CI | DONE | Barrier-synchronized PostgreSQL races cover global duplicate uniqueness, shared outgoing/incoming ONE_TO_ONE endpoints, and opposing edges in an acyclic graph; one accepted write and one 409 conflict per race; CI run `48826996875` passed 236 tests |
| PLAT-01 | Define and implement reviewed platform role catalog declarations | NOT STARTED | Platform Administrator/Developer catalog is deterministic, reviewed, and cannot be self-created |
| APP-01 | Complete App Manifest registration/version/edit/suspension lifecycle and governance audit | PARTIAL | Requested capabilities, approval, effective grants and revocation are distinct and tested |

### P3 — Complete extensibility and deployment architecture

| ID | Work item | Status | Acceptance evidence |
|---|---|---|---|
| GATE-01 | Complete durable registration and multi-instance consistency | PARTIAL | Defined persistence/refresh boundary and multi-instance integration tests |
| GATE-02 | Complete external/internal invocation boundary | PARTIAL | Internal entries cannot be invoked externally; explicit tests |
| PLUG-01 | Complete plugin runtime coordinator and install/enable/disable/upgrade/rollback/uninstall lifecycle | PARTIAL | Atomic lifecycle tests and failure semantics |
| PLUG-02 | Establish independently versioned and released plugin artifacts | NOT STARTED | Plugin builds against framework-api only and has independent release provenance |
| REL-03 | Define selective deployment of Core plus selected plugins | NOT STARTED | Reproducible minimal deployment and dependency resolution tests |

## 5. Immediate execution target

Work on P0 in order. Start with AUD-01, but inspect the current SQL schema, authenticated context contract, existing jOOQ conventions, and test fixtures before editing. Keep persistence queries in the repository and authorization policy in the Auth boundary. Do not add request parameters that select a HUMAN or App identity.

The audit reader contract is fixed by ADR-0009:
- Platform Administrator HUMAN: all decision events, only after `PlatformAdministratorGuard`.
- Ordinary HUMAN: rows where `human_node_id` equals the validated HUMAN Node ID.
- SERVICE/App: rows where `app_node_id` equals the App Node ID from the validated SERVICE context.
- One dual-principal event may independently match both owners.
- SQL row scope precedes pagination; ordering is `evaluated_at DESC, id DESC`; page size is bounded.
- Filters narrow an already-authorized scope and never establish authority.

## 6. Continuity protocol for every new session

1. Read this file, `docs/IMPLEMENTATION_STATUS.md`, the relevant ADRs, and the current `main` HEAD.
2. Inspect the actual code and tests for the active task. Never infer completion from this board alone.
3. Resume the first unfinished item in the ordered board unless a dependency discovered in code requires a documented reorder.
4. Do not repeat accepted architecture debates. Reopen a decision only when implementation evidence reveals a real contradiction.
5. After each coherent vertical slice: run focused tests, run the required full CI, commit to `main`, verify the exact commit's workflow result, then update this board and the implementation ledger.
6. Keep the next action concrete enough that another session can execute it without asking the user to restate the goal.
7. Report only verified facts: changed files, commit, tests, CI, blockers, and next task.

## 7. Current next action

Continue P2 with PLAT-01: inspect the reserved Platform Administrator role and current bootstrap declarations; define the smallest reviewed platform role catalog contract for Platform Administrator and Developer. Do not invent Developer permissions or allow arbitrary self-registration. Implement only after the catalog source, stable identity, and reconciliation behavior are explicit.
