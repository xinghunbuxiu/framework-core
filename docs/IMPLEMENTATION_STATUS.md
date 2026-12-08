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
| Host operator integration | NOT STARTED | Integrate Host-owned developer/admin identity and management permissions |
| Auth policy administration/versioning | NOT STARTED | Define policy lifecycle and revision semantics |

## Plugin and release engineering

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Node as logical unit, separate from deployment | DONE | Architecture baseline |
| Plugin package contract | NOT STARTED | Define plugin manifest, artifact identity, version, dependencies and API compatibility |
| Plugin scanner/discovery | NOT STARTED | Scan install/uninstall changes and validate packages |
| Plugin install/enable/disable/upgrade/rollback/uninstall | NOT STARTED | Lifecycle and atomicity design |
| Plugin runtime isolation | NOT STARTED | Decide trusted in-process vs out-of-process execution; classloaders are not a security sandbox |
| Independent plugin build/release | NOT STARTED | Maven module/artifact and release pipeline |
| Selective deployment (Core + chosen plugins) | NOT STARTED | Verify minimal deployment and dependency resolution |

## Engineering archive and traceability

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Architecture decision records | PARTIAL | ADRs introduced in this milestone; keep them current |
| Feature implementation ledger | DONE | This file; update per delivery |
| Runtime Node archive | DONE | ARCHIVED state is separate from TOMBSTONED; no restore in v1 |
| Runtime audit/event history | NOT STARTED | Define retention, integrity, query, and privacy requirements before implementation |
| Runtime audit/event history | NOT STARTED | Define retention, integrity, query, and privacy requirements before implementation |
| Release notes and artifact provenance | NOT STARTED | Add with independent release pipeline |

## Delivery rule

Only mark a row DONE when implementation, acceptance tests, and CI for the exact commit are verified. Documentation status does not imply runtime capability.
