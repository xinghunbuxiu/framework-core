# Engineering Standards

Status: mandatory project standard, 2026-12-08

These standards apply to every production and test change in Framework Core. A feature must not be marked complete while it violates a mandatory rule.

## 1. Design before implementation

Every non-trivial feature starts with a bounded responsibility and explicit owner; input/output contracts and invariants; lifecycle states and allowed transitions; failure semantics; security and trust boundaries; transaction and concurrency requirements; persistence rationale; testable acceptance criteria.

Record decisions that affect module boundaries, public contracts, persistence, security, plugin packaging, or lifecycle in docs/adr/.

Do not add abstractions speculatively. Introduce an abstraction when it removes a real dependency, isolates a changing policy, or creates a stable extension contract.

## 2. No accidental hardcoding

Forbidden:
- business IDs, tenant IDs, account IDs, Node IDs, credentials, or secrets embedded in implementation;
- environment-specific URLs, paths, passwords, signing keys, or deployment values embedded in code;
- business permissions, roles, feature switches, or policy decisions scattered as conditionals;
- hidden assumptions encoded as unexplained numeric/string literals.

Allowed:
- protocol-defined constants and stable domain codes;
- cryptographic algorithm parameters where explicitly documented and tested;
- compile-time invariants that are part of the Framework contract.

Configuration must be typed, validated at startup, and fail fast when required values are absent or invalid. Do not silently substitute a weaker value.

## 3. No implicit fallback or compatibility layer

Do not add silent default behavior for missing security or business configuration; catch-all exception handling that continues with partial state; fallback identity, fallback permission, default signing key, or anonymous access; dual-write, dual-read, alias fields, deprecated routes, or compatibility branches without an approved migration requirement; automatic coercion that hides invalid input.

A fallback is acceptable only when it is an explicit product requirement, has a documented precedence rule, is observable, and has tests for both primary and fallback paths. Security-sensitive paths default to rejection.

When a contract changes, update its callers and tests in the same change unless a separately approved migration plan requires staged rollout.

## 4. Fine-grained responsibility

- Controller: transport mapping, validation boundary, response mapping.
- Application service: one use-case orchestration and transaction boundary.
- Domain service/policy: one cohesive business invariant or decision.
- Repository: persistence operations and query mapping.
- Registry: registration/index lifecycle only; it does not become a second authorization engine.
- Validator: deterministic contract validation; it does not mutate business state.
- Scheduler: trigger a bounded application use case; it does not duplicate domain rules.

Avoid god classes, multi-purpose methods, service-to-service cycles, static mutable state, and repositories that leak persistence details into controllers.

A class or method is not required to be small by line count alone; cohesion and one reason to change are the criteria.

## 5. Explicit state and lifecycle

CRUD is not a substitute for lifecycle design. Define legal states, transitions, terminal states, side effects, concurrency rules, and retention semantics before implementing a lifecycle.

Do not physically delete records that are required for security evidence, referential history, or business retention. Do not call a record archived merely because it is soft-deleted or hidden.

## 6. Persistence and transactions

- PostgreSQL is the system of record for durable state.
- jOOQ is the persistence access layer; do not introduce MyBatis, MyBatis-Plus, or a second ORM.
- Flyway owns schema evolution. Table/column Java types are produced by jOOQ Codegen from the migrated schema (`./scripts/jooq-codegen.sh`) and committed under `io.framework.core.jooq`. Generated jOOQ tables and fields are the only static schema definitions. Do not create handwritten `*Tables` aliases, parallel `DSL.table` / `DSL.field` schema mirrors, or duplicate field-name/type declarations. Use generated table references directly, including aliased generated tables and their generated fields. `DSL.field` and `DSL.table` are permitted only for genuinely dynamic SQL expressions or derived-table/CTE columns that do not exist as persistent schema objects. After any migration that changes tables or columns, regenerate and commit the generated sources in the same change.
- Do not use database triggers or stored procedures/functions for business logic.
- Use database constraints and indexes for invariants they can enforce.
- Use optimistic revision checks for mutable aggregate state; use explicit row locking when a concurrent state transition requires serialization.
- Keep transaction boundaries at use-case level and make rollback behavior explicit.
- Do not add a table for data that is derivable and safely rebuildable unless durability, consistency, or query requirements justify it.

## 7. Security

- Never trust identity, role, scope, owner, tenant, or permission values supplied in an untrusted request body.
- Never treat authentication as authorization.
- Validate current credential/session/identity state when revocation must take effect immediately.
- Separate HUMAN, SERVICE, APP credential, and PLATFORM OPERATOR domains.
- Secrets and bearer tokens are never persisted in plaintext.
- Fail closed on unknown entries, missing policies, stale manifest projections, invalid token-use, or unsupported authentication combinations.
- Do not expose whether an account exists through login error differences.

## 8. API and schema contracts

- Validate request and response contracts at the boundary.
- Use explicit versioning for externally consumed manifests and plugin contracts.
- Reject unknown or invalid fields according to the declared schema; do not silently discard security-relevant input.
- Do not expose database table shape as a public API by default.
- Breaking changes require a decision record and a coordinated update, not an undocumented compatibility shim.

## 9. Tests and delivery

Each feature must include tests appropriate to its risk: unit tests for deterministic policy/domain logic; integration tests for database, transaction, concurrency, and security behavior; API tests for status codes and request/response contracts; negative tests for invalid state, missing configuration, unauthorized access, and replay/race cases.

Before delivery:
1. run relevant tests;
2. run full CI verification;
3. inspect the diff for accidental compatibility code, hardcoded environment/business values, broad exception swallowing, and duplicated rules;
4. update IMPLEMENTATION_STATUS.md;
5. update ADRs if a decision changed.

A commit is not complete until CI for that exact commit succeeds.

## 10. Change discipline

- Work directly on main; do not create feature branches for this project.
- One bounded feature per delivery.
- Do not mix unrelated refactors with a feature.
- Do not mark a task complete based on an attempted tool call; verify repository state and CI.
- If implementation cannot meet the design, stop and record the blocker instead of adding a shortcut.
