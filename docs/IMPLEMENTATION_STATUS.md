# Implementation Status

Last reconciled: 2026-12-12
Repository: xinghunbuxiu/framework-core
Branch: main

Status meanings: DONE means implementation and required tests are present and CI passed for the delivered commit. PARTIAL means some behavior exists but acceptance criteria are incomplete. NOT STARTED means no production implementation. BLOCKED means a documented dependency or decision prevents safe implementation.

## Platform foundation

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Node identity and lifecycle foundation | DONE | Node CRUD, status checks, optimistic revision, logical tombstone |
| NodeType declaration and validation | DONE | Schema versioning and live-Node validation |
| Node attributes | DONE | JSON Schema validation, versioned writes |
| Node relations | DONE | v1 relation contract: source-NodeType-scoped uniqueness/cardinality/cycle rules; directional cardinality; validity boundaries; HUMAN/SERVICE actor and HUMAN/App declarer provenance; relation mutation audit; App operational suspension relation `APP.SUSPENDED` (`MANY_TO_ONE`, `PER_SOURCE`) with actor-aware create/revoke; PostgreSQL concurrency tests verify advisory-lock lifetime and one-accepted/one-409 behavior. CI run `48837927219` passed 240 tests. |
| Node archival lifecycle | DONE | V8 migration, archive metadata, revision protection, read-only behavior, dependent checks, Gate unregister and active-state guard; restore is not supported in v1 |
| Architecture baseline | DONE | Reconciled in this documentation change |
| Engineering standards | DONE | Published; automated enforcement remains PARTIAL |

## Gate and Manifest

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Node Manifest model | PARTIAL | Node entry declaration exists; App Manifest capability requests and grant lifecycle are not implemented |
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
| Combined SERVICE + HUMAN authentication | PARTIAL | Gate accepts SERVICE bearer in `Authorization` and HUMAN bearer in `X-Human-Authorization`; each token is validated independently and the resulting context retains both identities. Credentials for unrequired principals are rejected. Exact-action Framework grants are evaluated independently for each required principal; relation mutations still require one explicit actor kind. End-to-end combined-principal coverage remains outstanding |
| Framework authorization policy execution | DONE | Exact active target Node/action checks for HUMAN membership and App request-backed grants; both are required independently for dual-principal actions. ALLOW/DENY decision audit is written before dispatch; Gate tests cover request/review/grant/revoke, wrong App/action, token revocation/expiry, and App suspension denial. CI run `48837927219` passed 240 tests. Target Nodes retain business-data authorization. |
| Versioned Node relation contract | PARTIAL | v2 JSON Schema requires explicit SOURCE_OWNER/PLATFORM_ONLY declarer policy; V20 converts legacy v1 rules to PLATFORM_ONLY and aborts if live legacy relations have non-Platform declarers; V21 declares APP.REQUESTS_ACTION, AUTH.MEMBER_OF and AUTH.GRANTS_ACTION with typed request/grant metadata schemas; V14/V15/V16/V17/V18/V19 foundations, scoped relation checks, rule compatibility guards and PostgreSQL migration/integration tests are committed; full CI verification, external transition APIs and protected platform grant administration remain |
| Framework AUTH_ROLE NodeType | DONE | SYS/AUTH_ROLE registered; role instances use the shared Node identity and archive lifecycle |
| HUMAN role membership management | PARTIAL | V23/V24 stage and convert V13 membership rows to HUMAN → AUTH_ROLE `AUTH.MEMBER_OF` relations, preserving legacy IDs, status, validity, revision, grantor and original row snapshot; V24 aborts on missing/mismatched identities, invalid provenance, changed staged rows or uniqueness conflicts. AuthRoleService membership create/read/revoke now uses the relation model and actor-aware audit. Role-management mutations now require an effective membership in the reserved Platform Administrator AUTH_ROLE. PlatformBootstrap creates that reserved role; the optional `framework.auth.bootstrap-administrator-human-node-id` setting performs one-time operator-controlled enrollment through the actor-aware relation service, preserving audit and never reactivating historical membership. Without configured enrollment, administration remains fail-closed. The reserved role cannot be archived through NodeService. The protected management action is not yet exposed through Gate, and successful bootstrap/admin paths still require PostgreSQL/CI verification. V13 membership table is retained as immutable migration evidence; PostgreSQL conversion and service integration tests are committed but unverified |
| Role-to-action grant management | PARTIAL | New grant/read/revoke operations now use HUMAN-audited `AUTH_ROLE → target Node` `AUTH.GRANTS_ACTION` relations. Grant creation resolves the exact target Node ID from `GateRegistry.RegisteredEntry` and accepts only Manifest actions requiring HUMAN authentication and Framework authorization. Relation identity and advisory uniqueness locks include a validated `actionId`, allowing multiple actions on one target without allowing duplicate grants for the same action. V26 migrates existing action-bearing relation keys and aborts on collisions; relation lifecycle and exact-target tests are committed but CI/PostgreSQL verification remains pending. V13 permission rows remain staged until Gate has registered the owning Node Manifest. An explicit post-registration migration service now resolves each legacy action to the exact RegisteredEntry Node ID, validates HUMAN and Framework authorization requirements, imports the original relation ID/lifecycle/revision/grantor audit, and marks only successfully imported rows CONVERTED. Unregistered actions remain PENDING with an error; actions whose current Manifest is incompatible are REJECTED. The service is deliberately not an ApplicationRunner because plugin registration order is not a reliable migration boundary. It is currently an internal service only: no operator command or protected Gate management action invokes it yet, so production conversion is not enabled. App request/review/grant administration remains unimplemented; exact-action invocation evaluation and decision audit are implemented |
| Platform role catalog declaration | NOT STARTED | Annotation processor experiment removed; use reviewed platform configuration/manifest declarations only after schema and reconciliation rules are defined |
| Framework platform role catalog | NOT STARTED | Define Platform Administrator and Developer as reviewed platform declarations; no arbitrary platform-role creation |
| App registration governance | PARTIAL | App SERVICE request/review/grant/revoke is Gate/PostgreSQL verified. Platform Administrator suspend/resume actions use audited `APP.SUSPENDED`; all App SERVICE tokens and Framework grants are ineffective while suspended, while credentials/grants remain unchanged and resume restores still-valid access. Canonical App Manifest binding remains pending the `ai_business` durable exact-version resolver. |
| Auth policy administration/versioning | PARTIAL | Shared relation model is the accepted target; V13 permission records remain transitional until Gate Manifest target resolution and exact-action grant migration are implemented; membership persistence now uses the shared relation model |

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
| Runtime audit/event history | PARTIAL | V19 relation audit ledger stores actor, declarer, operation, decision, context and time; insert-only repository records successful relation mutations transactionally. Denied-attempt logging, retention/integrity policy, query API and wider Framework event coverage remain |
| Release notes and artifact provenance | NOT STARTED | Add with independent release pipeline |

## Delivery rule

Only mark a row DONE when implementation, acceptance tests, and CI for the exact commit are verified. Documentation status does not imply runtime capability.


## Authorization model reconciliation

The role annotation processor experiment has been removed from the Maven reactor and API. It was not a complete registration or authorization mechanism and is not part of the accepted architecture.

The accepted direction is:
- App Manifest declares requested Framework Node actions; declaration is not authorization.
- Platform governance approves/rejects requests and persists effective grants.
- HUMAN-to-AUTH_ROLE membership and AUTH_ROLE-to-exact-action grants reuse `fw_node_relation`.
- App grants and HUMAN role permissions are separate checks at invocation time.
- Gate resolves the registered action; Auth verifies caller identity and evaluates current grants; denial is fail-closed.

The already-applied V13 migration is immutable history. V23 stages its membership/permission records and V24 converts membership rows into `AUTH.MEMBER_OF` relations. V13 permission rows remain transitional until Gate target resolution and scope semantics are defined. Do not edit or delete V13.


## Node relation subsystem audit

Audited `V3__node_relations.sql`, `NodeRelationService`, `NodeRelationRepository`, `NodeTypeService`, and PostgreSQL coverage in `NodeCrudPostgresTest`.

Preserve the directed relation foundation and its lifecycle/revision/indexes. The following remaining gates block external authorization use:
- V16 provides independent typed JSONB relation attributes; V18 aligns persisted self-edge policy with `allowSelf`; V17 normalizes legacy uniqueness keys; V20 migrates v1 relation rules to v2 with PLATFORM_ONLY defaults; V21 declares App request and platform role membership/grant rules; V22 separates App and HUMAN grant contracts; V23 stages legacy authorization rows; V24 converts role memberships and preserves original provenance. App Manifest registration/version/edit/suspension remains outstanding; App request review and invocation-time Auth evaluation are now verified;
- NodeType relationRules are validated eagerly against v2; rule updates check live target types, attributes, declarer policy, cardinality, uniqueness, self-edge and acyclic compatibility before commit;
- V15 snapshots source_node_type_id on each relation; cardinality, uniqueness identity and acyclic reachability now scope by source NodeType;
- directional cardinality semantics are implemented; deterministic advisory locks serialize create/reactivate checks across uniqueness, outgoing/incoming cardinality and acyclic graph domains;
- the generic unauthenticated NodeRelationController has been removed; external create derives HUMAN/SERVICE actor and HUMAN/App declarer from AuthenticatedContext, requires SOURCE_OWNER policy and source=declarer, and appends an audit event transactionally; PLATFORM_ONLY membership/grant rules cannot be self-declared; AuthRoleService membership mutations now use an internal actor-aware platform path and shared relation audit; generic external transition endpoints are intentionally not exposed; relation-mutation denials are not written to the relation ledger, while Framework authorization DENY events are recorded separately;
- relation lifecycle, effective-state reads and expiry scheduling use injected Clock with one captured instant per operation;
- AuthRoleService membership create/read/revoke is now relation-backed with HUMAN actor and Platform declarer audit; role-to-action grants are relation-backed and Gate-managed; V13 permission rows remain staged until an explicit operator-triggered conversion. Framework authorization DENY events are recorded separately from relation-mutation audit.

Required next work: complete APP-01 App Manifest registration, versioned edits, suspension semantics and governance audit. Actor-aware relation provenance and PostgreSQL concurrency acceptance are verified; a generic unauthenticated relation mutation surface remains intentionally absent. V3 must remain immutable; all schema evolution is forward-only.


## Relation contract design checkpoint

ADR-0006 defines the accepted v2 relation contract:
- relation instances remain directed edges in `fw_node_relation`; no per-relation Node or duplicate global relation registry;
- the source NodeType owns versioned v2 outgoing relation rules, each rule's attributes schema and explicit SOURCE_OWNER/PLATFORM_ONLY declaration policy;
- APP.REQUESTS_ACTION is source-owner declared; HUMAN.MEMBER_OF and AUTH_ROLE.GRANTS_ACTION are platform-only;
- relation attributes are separate from the uniqueness key; V25 makes historical requestedScope/approvedScope metadata optional and non-authoritative for Auth;
- relation creation/reactivation use deterministic transaction-scoped advisory locks for uniqueness, directional cardinality and acyclic graph domains; concurrent PostgreSQL tests are committed but await CI execution;
- declarer identity is separate from the trusted authenticated actor;
- authorization evaluates relation effectiveness at invocation time using an injected Clock.

ADR-0006 is accepted. Implemented foundations include the v2 JSON Schema and validator with per-rule declarer policy; V14 relation-rule normalization; V20 secure v1-to-v2 migration; V21 system NodeType declarations and typed App request/role grant metadata schemas; V15 source NodeType snapshot; V16 typed immutable relation attributes; V17 legacy uniqueness-key normalization; V18 policy-aware self-edge persistence; directional cardinality and source-type-scoped uniqueness/cycle checks; existing-relation compatibility checks for NodeType rule updates; canonical uniqueness-key rewrites when uniqueness mode changes; deterministic advisory locks for create/reactivate; and injected Clock semantics for lifecycle/effectiveness/expiry. PostgreSQL coverage is committed for migrations, attributes, rule compatibility, concurrent cardinality/acyclic mutations and clock boundaries. The PostgreSQL migration and concurrency tests are CI-verified by run `48834037715` (240 tests, zero failures/errors/skips). Actor/declarer provenance, platform-only rules, validity boundaries and advisory-lock serialization are covered. Empty `targetTypes` means unrestricted targets; a missing `attributesSchema` permits only an empty attributes object.


## Authorization relation correction (2026-12-10)

V22 separates App approval from HUMAN role authorization: APP.GRANTS_ACTION is a platform-only grant linked to its matching APP.REQUESTS_ACTION; AUTH_ROLE.GRANTS_ACTION no longer requires App request linkage. Migration preflight rejects malformed or orphaned App grants. The V13 membership table is no longer an application write source; membership and exact-action evaluation are relation-backed. V13 permission records remain transitional until the explicit operator-triggered conversion is completed.


## Legacy authorization migration checkpoint (2026-12-10)

V23 adds `fw_auth_legacy_authorization_migration` as a durable conversion ledger. V24 refreshes any records written after V23, rejects changed staged membership snapshots, and converts pending role memberships to `AUTH.MEMBER_OF` relations. It preserves original membership IDs, validity, status, revision and grantor attribution; terminal source metadata remains in the full JSONB ledger and audit context. The `AuthRoleService` membership methods now read and write the relation model. The V13 membership table is retained as immutable migration evidence and is no longer the membership write path.

Role-permission conversion must resolve the legacy action through the currently registered Gate entry and use that entry's Node ID as the relation target. It must validate that the target Node Manifest still declares the exact action. V13 contains no target Node ID. Conversion must resolve the exact action through Gate and must not invent a resource scope; the accepted v1 model grants the exact action capability. Membership conversion and permission conversion must preserve legacy identifiers and grantor attribution in auditable provenance. Do not retire V13 tables until all staged rows are converted or explicitly rejected, counts and invariants are reconciled, and the new Auth evaluator no longer reads legacy tables.


## V24 membership conversion checkpoint (2026-12-10)

V24 refreshes missing V13 snapshots (including writes made after V23), rejects changed pending membership snapshots, and converts membership records to `AUTH.MEMBER_OF` relations. It requires the active Platform Node and exact v2 HUMAN_IDENTITY relation contract; it rejects missing or wrong-type endpoints/grantors, invalid source metadata, original-ID collisions and live uniqueness conflicts. The legacy membership UUID becomes the relation UUID. Legacy lifecycle status, validity, revision and timestamps are preserved; complete source JSON (including legacy `revoked_at`) remains in the migration ledger. The migration is atomic with relation audit insertion.

`AuthRoleService.assignRole`, `membership`, and `revokeMembership` now use `AuthRoleRelationStore`. New grants/revocations carry the actual HUMAN actor and Platform declarer separately in audit. The V13 membership table is no longer written by application code. New role-to-action grants use relation-backed `AUTH.GRANTS_ACTION` and protected Gate actions. V13 permission rows remain staged; the internal conversion service resolves each exact action through the registered Gate Manifest and preserves legacy provenance, but an operator command or protected conversion action remains to be added.


## Superseded scope-evaluator proposal (2026-12-10)

ADR-0007's generic GLOBAL/SCOPED evaluator design was superseded by ADR-0008 after architecture review. It is not the implementation target. Framework authorization v1 is exact Node/action capability RBAC; resource-level tenant/organization/store checks remain with the target Node. No generic Scope Evaluator SPI or Manifest v2 is planned for this baseline.


## Authorization direction review (2026-12-10)

A second architecture review rejected the premature generic scope-evaluator design in ADR-0007; ADR-0008 now defines the accepted v1 boundary. Framework authorization v1 is exact-action capability RBAC: App grants and HUMAN role grants independently identify the target Node ID plus the action ID declared by its active Gate Manifest. No generic Scope Evaluator SPI, evaluator registry, per-action scope schema, or Manifest v2 is required for this baseline. V25 and PostgreSQL migration tests are committed; CI verification is pending.

The target Node owns business/resource authorization (organization, store, tenant, record ownership) and must validate those boundaries from trusted business data before protected operations. Caller-supplied resource IDs are not authorization evidence. A future Framework-owned cross-Node scope requirement needs a concrete resource model and a separate ADR.

The existing system relation contracts contain requestedScope/approvedScope fields from V21/V22. V25 makes these fields optional legacy metadata, validates any existing values, preserves them unchanged, and explicitly excludes them from authorization decisions. New v1 grant writers omit them. V25 migration and PostgreSQL tests are committed; verification remains pending. No role/App grant relation write path is enabled until the relation-backed grant implementation is complete.

Next implementation checkpoint: implement role grants through the shared relation model using exact Gate target Node ID plus action ID, then implement the exact-action Auth evaluator. Manifest v1 remains sufficient.


## Dual-principal Gate transport checkpoint (2026-12-10)

Gate invocation now carries independent SERVICE and HUMAN credentials: `Authorization` for SERVICE/App and `X-Human-Authorization` for HUMAN. Credentials remain outside the business input. `RelationBasedInvocationSecurity` validates each required token with its own token service, rejects credentials for principals not required by the Manifest, and constructs one context retaining both principal IDs without collapsing them. SERVICE attributes remain available for App/instance routing; HUMAN token attributes are namespaced under `human.`. The relation actor resolver intentionally continues to reject composite contexts for relation mutations because each mutation must record one unambiguous actor.

At this checkpoint the relation-backed action evaluator had not yet been wired; the later Relation-backed Gate authorization checkpoint below records its implementation. The controller forwarding test and Gate invocation constructor tests are committed.


## Platform role administration checkpoint (2026-12-10)

A reserved Platform Administrator role Node is now provisioned under the shared AUTH_ROLE NodeType. AuthRoleService write operations require the caller to be an active HUMAN with an effective AUTH.MEMBER_OF relation to that reserved role; merely possessing a HUMAN session is insufficient. The optional `framework.auth.bootstrap-administrator-human-node-id` setting enrolls one already-active HUMAN through NodeRelationService, recording HUMAN actor and Platform declarer in the normal relation audit. If any membership history already exists, bootstrap does not recreate or reactivate it. With no configured initial administrator, all role mutations remain denied. NodeService prevents archiving the reserved role.

PostgreSQL tests cover denial for an ordinary HUMAN, idempotent bootstrap enrollment, audit provenance, and authorized role creation. These tests are committed but not verified because GitHub Actions jobs continue to fail before runner assignment. Protected role-administration actions are now exposed through `SYS/AUTH` Gate, and the one-shot first Platform Administrator runbook is published. See the current verified delivery snapshot.


## Relation-backed Gate authorization checkpoint (2026-12-10)

The runtime evaluator is now wired into Gate's existing invocation security boundary. For an action whose Manifest declares Framework authorization as REQUIRED:

- HUMAN authorization requires an active HUMAN Node, an effective platform-declared `AUTH.MEMBER_OF` relation to an active AUTH_ROLE Node, and an effective platform-declared `AUTH.GRANTS_ACTION` relation from that role to the exact registered target Node with the exact action ID.
- SERVICE/App authorization requires the authenticated service context's App Node to be active and an effective platform-declared `APP.GRANTS_ACTION` relation to the exact target Node/action. The grant must reference an active `APP.REQUESTS_ACTION` relation matching the same App, target Node and action ID.
- An entry requiring both principals must pass both checks. Neither principal can substitute for the other. Missing, revoked, suspended, expired, not-yet-valid, wrong-target, wrong-action, inactive-Node, or missing-request grants deny invocation.
- If Framework authorization is REQUIRED but the Manifest requires neither SERVICE nor HUMAN authentication, invocation is denied. This avoids an unauthenticated authorization bypass.
- Business resource ownership and tenant/organization/store checks remain inside the target Node. No generic scope evaluator was introduced.

The implementation is `FrameworkActionAuthorization`, called by `RelationBasedInvocationSecurity`. Unit tests cover HUMAN-only and App-only grant acceptance, independent dual-principal denial, no-principal denial, and malformed App identity denial. A PostgreSQL integration coverage exercises both HUMAN membership-plus-exact-action-grant and App request-to-approved-grant linkage, including revocation of the underlying membership/grant or request. App request/review/grant/revoke is exposed through protected `SYS/AUTH` Gate actions and PostgreSQL verified. App actions requiring Framework authorization remain denied until an approved exact grant exists. The remaining App governance gap is registration and lifecycle of the App Manifest itself.


## App request identity correction (V28)

`APP.REQUESTS_ACTION` uniqueness now includes the declared `actionId`, matching the fact that each request relation represents one exact action. This permits a single App to request multiple actions on the same target Node while preserving duplicate-request prevention for the same App/target/action tuple. V28 backfills action-aware keys for existing live requests and aborts on malformed metadata or collisions. Runtime key generation, invariant locking, NodeType uniqueness validation, and uniqueness-key rewrites use the same action identity. This does not grant permissions; App approval and `APP.GRANTS_ACTION` remain separate platform-controlled operations.

## App action request review service (V29)

App action request review is now implemented as an internal service. `AppAuthorizationService` requires the shared Platform Administrator HUMAN guard, locks the exact `APP.REQUESTS_ACTION` relation, rejects inactive/ineffective or already-reviewed requests, checks the stored Manifest version against Gate, and confirms that the exact action is still registered by the request's target Node. Only actions requiring both client authentication and Framework authorization can receive App grants.

An APPROVED decision creates an `APP.GRANTS_ACTION` relation from the requesting App to the exact target Node/action, linked to the originating request, then stores the review decision in the same transaction. A REJECTED decision closes the request relation through an actor-attributed terminal lifecycle transition, then stores the reviewer, time and optional reason without creating a grant. The distinct review decision preserves rejection semantics, and the closed relation frees the App/target/action live uniqueness key for a later fresh request. V29 enforces one review record per request and the decision/grant nullability invariant. The review repository has no update/delete operation; this is application-level append-only, not tamper-proof against database administrators.

The Platform Administrator check was extracted into `PlatformAdministratorGuard` and reused by AuthRoleService. The App relation store exposes only the narrow platform grant operation; ordinary App relation creation remains source-owned. Unit tests cover approval, rejection, unsupported Manifest version and duplicate decisions. Revocation is available only for grants linked to an APPROVED review record; it revokes the grant and closes the originating request atomically, recording HUMAN actor audit events for both relations. The service is exposed through protected `SYS/AUTH` Gate actions; PostgreSQL tests verify submission, approval, rejection, grant creation and revocation. CI run `48834037715` passed 240 tests.

## Authorization decision audit (V27)

`fw_authz_decision_event` records one event for each completed Framework action authorization decision: ALLOW or DENY, target Node, stable action ID, SERVICE identity Node, App Node, HUMAN Node, client ID, stable reason code and evaluation timestamp. The evaluator writes the event before Gate dispatch; if the audit write fails, the request does not proceed. The table is separate from relation-mutation audit because invocation decisions are not relation lifecycle operations.

This is application-level append-only behavior, not a tamper-proof audit system: no database trigger prevents privileged database operators from modifying rows. V1 does not store bearer tokens, token IDs, request bodies, or arbitrary caller attributes. Authentication failures occurring before the authorization evaluator (for example, invalid tokens) are not represented in this table. Correlation IDs are now propagated into Gate authorization decisions and audit reads. Retention/export policy remains future work and requires an explicit threat model and retention decision.


## Delivery-control reconciliation (2026-12-11)

The current delivery sequence and cross-module task ownership are maintained in `docs/DELIVERY_CONTROL.md`. This control document does not replace the detailed capability evidence in this ledger.

The latest implementation includes the reserved `SYS/AUTH` Gate Node with App action-request submit/review/revoke/read-review actions and seven exact role administration actions; the one-shot first Platform Administrator provisioner; combined HUMAN+SERVICE authorization; correlated ALLOW/DENY decision events; and scoped HUMAN/App/administrator audit reads through Gate. The App request/review/grant/revoke lifecycle is end-to-end verified. The remaining App governance gap is the versioned App Manifest registration/edit/suspension lifecycle.

Authorization-decision audit read access is implemented: SQL predicates enforce HUMAN/App scope before pagination, Platform Administrator full access is guarded by `PlatformAdministratorGuard`, and caller-supplied identity selectors are rejected. ADR-0009 remains the governing contract.


## Authorization decision audit read implementation (2026-12-11)

The scoped repository query is implemented in `AuthorizationDecisionAuditRepository`: HUMAN and App predicates are part of the SQL condition before count/pagination; Platform Administrator has a separate full-query method intended to be called only after the Auth guard; ordering is `evaluated_at DESC, id DESC`; page size is capped at 100; filters only narrow the selected scope. PostgreSQL tests prove HUMAN/App isolation, dual-principal event visibility, filtering, and scope-before-pagination. CI run `48815869306` passed 225 tests for commit `cdd6b5a`.

The audit read vertical slice is implemented and CI-verified on commit `aab2f3d` (run `48817965824`): HUMAN readers are scoped to themselves unless `PlatformAdministratorGuard` verifies platform membership; SERVICE readers derive App Node ID from the validated SERVICE token context; the Gate exposes separate `auth.audit.read-human` and `auth.audit.read-app` actions. The Manifest input contract rejects caller-supplied HUMAN/App identity selectors. PostgreSQL Gate integration tests cover cross-HUMAN isolation, cross-App isolation, dual-principal event visibility, administrator full access, and identity-selector rejection. CI passed 230 tests with zero failures, errors, or skips. Gate Manifest contract violations now map to HTTP 400.


## Dual-principal exact-scope acceptance (2026-12-11)

The PostgreSQL-backed Gate integration test now also proves that an App B SERVICE token cannot use App A's approved grant even when App B has requested the same target/action, and that App A's grant for one action does not authorize another action on the same target Node. The test verifies the corresponding correlated DENY audit reasons. CI run `48819594157` passed 230 tests for commit `a22f3a6`.


## App action request/review/grant/revoke Gate lifecycle (2026-12-11)

The App authorization lifecycle is now verified end-to-end through Gate on PostgreSQL: App SERVICE submits an action request; an authenticated Platform Administrator reviews it; approval creates the exact App action grant; invocation is denied before approval and allowed after approval; revocation immediately denies invocation; rejection creates no grant and records a terminal relation audit event; the review remains queryable. The relation audit operation column now uses the constrained generic `REVOKE` operation while the decision context preserves semantic causes such as `REJECT_REQUEST` and `CLOSE_AFTER_GRANT_REVOCATION`. Integration test cleanup deletes review rows before referenced relation rows. CI run `48821563541` passed 231 tests for commit `cd7adbc`.


## Role administration Gate acceptance (2026-12-11)

All seven role administration actions are now exercised through the real `SYS/AUTH` Gate: create role, assign membership, grant action, read membership, read permission, revoke membership, and revoke action grant. A non-administrator HUMAN is denied; the Platform Administrator can administer; the assigned HUMAN can invoke the protected action; revoking membership removes that access. CI run `48823193840` passed 232 tests for commit `afbf994`.

The test exposed a transaction contract defect: role read methods joined a read-only transaction while the relation reader used `SELECT ... FOR SHARE` to stabilize Node endpoints. The service and relation read methods now use a transaction that permits those locks; the lock was retained.


## Authentication revocation and expiry at Gate (2026-12-11)

The PostgreSQL Gate integration test proves that an already-issued HUMAN access token is rejected after logout and after its session expiry, and an already-issued SERVICE access token is rejected immediately after credential revocation and after credential expiry. These checks execute through protected Gate actions, not only token-service unit tests. CI run `48824162309` passed 233 tests for commit `967e810`.


## Relation actor and declarer provenance reconciliation (2026-12-11)

The current relation mutation boundary is verified: `RelationActorResolver` accepts exactly one validated HUMAN or SERVICE principal; SERVICE actor identity is the service identity while the declarer is the App bound into the validated token context. `NodeRelationService.create` requires both source and declared-by Node to match that authenticated declarer. PostgreSQL tests verify App source/declarer spoofing is rejected, HUMAN cannot create platform-only membership relations, and successful App relation creation records SERVICE actor plus App declarer provenance. Platform-managed and SYS relation creation paths are package-private trusted Framework operations; ordinary update/suspend/activate/revoke paths are not exposed as external controller actions. Existing test evidence is covered by CI run `48824162309` (233 tests passed).


## Relation concurrency acceptance (2026-12-11)

The PostgreSQL concurrency suite verifies (1) identical GLOBAL uniqueness identity, (2) competing writes sharing ONE_TO_ONE outgoing and incoming endpoints, and (3) an acyclic graph mutation with a deliberately held first transaction. For the graph case, a second connection verifies the transaction-scoped advisory graph lock remains occupied before the first transaction commits; the reverse-edge request is then denied after the first commit. Each invariant accepts one relation and returns one HTTP 409 conflict. CI run `48834037715` for commit `550c7cf` passed 240 tests, zero failures/errors/skips.


## Reviewed platform role catalog (2026-12-12)

Commit `56c46cf` introduced the reviewed catalog and the latest verified code commit is `550c7cf` (CI run `48834037715`, 240 tests passed). The resource declares exactly Platform Administrator and Developer. Catalog declarations contain identity and descriptive metadata only; they do not contain permissions or create membership/grant relations. Reconciliation is serialized by a PostgreSQL transaction-scoped advisory lock, records key/Node/version in `fw_platform_role_catalog_entry`, creates missing Nodes through the shared NodeService lifecycle, and rejects stale entries, identity remapping, version drift, or metadata drift. The existing Platform Administrator Node can be adopted only when its complete declaration matches; existing grants are preserved. Catalog-managed roles cannot be updated, deleted, or archived through ordinary Node lifecycle APIs. Developer currently has no grants.


## Current verified delivery snapshot (2026-12-12)

Latest code commit: `36120e9ba2cedadb120b8e3a7ad32c82314757ec`. CI run `48837927219`: 240 tests, zero failures, zero errors, zero skips. No production deployment was performed.

Completed P0/P1 and P2 items: scoped authorization-decision audit read through Gate; combined HUMAN+SERVICE authorization; App action request/review/grant/revoke lifecycle; seven protected role administration actions; token/session/credential revocation and expiry at Gate; relation actor/declarer provenance; relation concurrency/cardinality/cycle acceptance; reviewed Platform Administrator/Developer role catalog; and reversible App suspension/resume with HUMAN mutation audit.

APP-01 remains partial only at the Manifest integration boundary. The canonical full Manifest registry belongs to `ai_business`; its current in-memory registry has no production PostgreSQL repository or exact published-version read API. Framework will not duplicate that registry. The current App request `manifestVersion` field still uses the Gate Node Manifest version as a placeholder and must be replaced with a server-derived App Manifest binding before the permission-declaration contract is complete.

Next execution target: make the `ai_business` asset registry durable and expose a trusted exact-version read contract; then implement the Framework resolver/binding. ADR-0010 defines the boundary and App suspension semantics.


## App operational suspension acceptance (2026-12-12)

Commit `36120e9` implements protected `auth.app.suspend` and `auth.app.resume` actions. Suspension is an active `APP.SUSPENDED` relation from the App Node to the Platform Node, with `MANY_TO_ONE` cardinality and one active relation per App. The reason is required. Platform Administrator authorization is checked in the service, and the relation audit event records the actual HUMAN actor for create and revoke.

While suspended, `AppPrincipalGuard` rejects SERVICE token validation and `FrameworkActionAuthorization` independently denies App grants. The credential and grant rows are not cascaded or rewritten; resuming the App makes only still-valid, non-revoked credentials and grants usable again. PostgreSQL Gate integration tests cover suspend, token denial, preserved credential/grant state, resume, same-token revalidation, HUMAN audit, and two Apps suspended independently. CI run `48837927219` passed 240 tests with zero failures/errors/skips.


## App Manifest ownership and integration dependency (2026-12-12)

ADR-0010 records the cross-project boundary. `a2-protocol` owns the canonical App Manifest schema; `ai_business` owns the full asset registry and immutable Manifest versions. The current `ai_business` repository uses an in-memory `AssetRegistry`; it has a PostgreSQL schema and `AssetRepository` interface but no production PostgreSQL implementation or exact published-version read API. Framework must not add a parallel full Manifest registry.

The Framework adapter contract will interpret each Manifest `permissions` item as one exact Gate action ID (no wildcard/prefix). Declaration is not authorization: each requested action still requires Platform Administrator approval and an effective `APP.GRANTS_ACTION` relation. A request/grant is bound to the active App Manifest version; activating a new version invalidates old-version grants until reapproval. The current `AppAuthorizationService` still conflates its `manifestVersion` input with the Gate Node Manifest version; this remains open until the trusted resolver/binding is implemented.
