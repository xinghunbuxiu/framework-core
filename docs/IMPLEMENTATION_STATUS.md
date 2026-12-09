# Implementation Status

Last reconciled: 2026-12-08
Repository: xinghunbuxiu/framework-core
Branch: main

Status meanings: DONE means implementation and required tests are present and CI passed for the delivered commit. PARTIAL means some behavior exists but acceptance criteria are incomplete. NOT STARTED means no production implementation. BLOCKED means a documented dependency or decision prevents safe implementation.

## Platform foundation

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Node identity and lifecycle foundation | DONE | Node CRUD, status checks, optimistic revision, logical tombstone |
| NodeType declaration and validation | DONE | Schema versioning and live-Node validation |
| Node attributes | DONE | JSON Schema validation, versioned writes |
| Node relations | DONE | Rules, cardinality, cycle checks, expiry, concurrency protection |
| Node archival lifecycle | DONE | V8 migration, archive metadata, revision protection, read-only behavior, dependent checks, Gate unregister and active-state guard; restore is not supported in v1 |
| Architecture baseline | DONE | Reconciled in this documentation change |
| Engineering standards | DONE | Published; automated enforcement remains PARTIAL |

## Gate and Manifest

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Node Manifest model | PARTIAL | Runtime declaration exists; complete validation/version negotiation remains |
| Gate entry registry and dispatch | DONE | Registered-entry dispatch, active-Node row lock, archived Node rejection and post-commit unregister tests |
| Auth policy projection registry | DONE | Separate runtime projection from Manifest |
| Atomic registration across registries | PARTIAL | Current in-process registration; durable/multi-instance consistency not implemented |
| External/internal entry boundary | PARTIAL | Manifest exposes exposure field; full internal invocation boundary requires tests |
| Trace/correlation propagation | PARTIAL | End-to-end propagation still needs explicit coverage |

## Auth

| Capability | Status | Evidence / remaining work |
|---|---|---|
| SERVICE credential lifecycle | DONE | Create/authenticate/rotate/suspend/resume/revoke/expiry |
| SERVICE access token | DONE | HS256 issue and online validation |
| HUMAN identity/password credential | DONE | PBKDF2, normalized identifier, lockout and lifecycle |
| HUMAN access token/session | DONE | Online session, credential, identity and revision checks |
| HUMAN refresh token | DONE | Opaque hash storage, rotation, replay-family revocation |
| HUMAN-only protected Gate invocation | DONE | CI run 59, commit c91ad589314974ff4bcbc520c482679a458ebdcd |
| Combined SERVICE + HUMAN authentication | NOT STARTED | Human login client-auth chain and dual-principal invocation context |
| Framework authorization policy execution | NOT STARTED | Required policies currently fail closed; implement policy evaluation and trusted attributes |
| Framework AUTH_ROLE NodeType | DONE | SYS/AUTH_ROLE registered; role instances use the shared Node identity and archive lifecycle |
| HUMAN role membership management | PARTIAL | V13 durable revisioned membership records and service methods exist; caller authorization, scope enforcement, lifecycle integration, and PostgreSQL service tests remain |
| Role-to-action grant management | PARTIAL | Exact-action grant records and Gate registration checks exist; declarative metadata generation and evaluator integration remain |
| Declarative role/permission discovery | NOT STARTED | Typed annotations/descriptors, scanner validation, atomic registration, and safe reconciliation are not implemented |
| Framework platform role catalog | NOT STARTED | Define Platform Administrator and Developer as reviewed platform declarations; no arbitrary platform-role creation |
| App registration governance | PARTIAL | APP NodeType exists; registration metadata governance, controlled edits, suspension/revocation effects, and audit history remain |
| Auth policy administration/versioning | PARTIAL | Membership and permission rows have revisions; full policy lifecycle and scope semantics remain |

## Plugin and release engineering

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Maven multi-module reactor | DONE | Root aggregator builds framework-api and framework-core |
| Framework API artifact | DONE | NodeManifest, NodeHandler, AuthenticatedContext and initial PluginProvider SPI; no Spring/persistence dependencies |
| Node as logical unit, separate from deployment | DONE | Architecture baseline |
| Plugin package architecture | PARTIAL | ADR-0004 accepted; API DTOs and JSON Schema exist; signed distribution and install workflow remain |
| Plugin scanner/discovery | PARTIAL | Metadata-only JAR scanner, SHA-256 sidecar, schema/API/dependency/action validation and 8 tests; lifecycle trigger integration remains |
| Plugin provider loading | PARTIAL | Dedicated classloader and provider/manifest contribution verification implemented; coordinator, provider lifecycle, and runtime registration remain |
| Plugin install/enable/disable/upgrade/rollback/uninstall | NOT STARTED | Lifecycle and atomicity design |
| Plugin runtime isolation | PARTIAL | First-party in-process classloader model accepted; provider loading, lifecycle and isolation tests remain |
| Independent plugin build/release | NOT STARTED | framework-api exists; independently versioned plugin artifact and release pipeline remain |
| Plugin runtime coordinator | NOT STARTED | Consume scan results, load providers, bind Node identities and atomically register contributions |
| Selective deployment (Core + chosen plugins) | NOT STARTED | Verify minimal deployment and dependency resolution |

## Engineering archive and traceability

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Architecture decision records | PARTIAL | ADRs introduced in this milestone; keep them current |
| Feature implementation ledger | DONE | This file; update per delivery |
| Runtime Node archive | DONE | Every Node instance, including AUTH_ROLE, is independently archived by its own Node ID/revision in the shared Node archive lifecycle; no restore in v1 |
| Runtime audit/event history | NOT STARTED | Define retention, integrity, query, and privacy requirements before implementation |
| Release notes and artifact provenance | NOT STARTED | Add with independent release pipeline |

## Delivery rule

Only mark a row DONE when implementation, acceptance tests, and CI for the exact commit are verified. Documentation status does not imply runtime capability.
