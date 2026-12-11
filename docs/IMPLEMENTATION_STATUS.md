# Implementation Status

Last reconciled: 2026-12-11
Repository: xinghunbuxiu/framework-core
Branch: main

Status meanings: DONE means implementation and required tests are present and CI passed for the delivered commit. PARTIAL means some behavior exists but acceptance criteria are incomplete. NOT STARTED means no production implementation. BLOCKED means a documented dependency or decision prevents safe implementation.

## Platform foundation

| Capability | Status | Evidence / remaining work |
|---|---|---|
| Node identity and lifecycle foundation | DONE | Node CRUD, status checks, optimistic revision, logical tombstone |
| NodeType declaration and validation | DONE | Schema versioning and live-Node validation |
| Node attributes | DONE | JSON Schema validation, versioned writes |
| Node relations | PARTIAL | Directed relation lifecycle exists; V15 snapshots source NodeType and V17 backfills that identity into legacy uniqueness keys; relation identity/cardinality/cycle checks are scoped by source NodeType; directional cardinality semantics are covered; NodeType rule updates reject changes invalidating existing live relations; V16 stores typed JSONB attributes separately from uniqueness identity and validates them against each source NodeType relation schema; V18 persists the declared self-edge policy and aligns the database constraint with `allowSelf`. Deterministic transaction-scoped advisory locks now serialize relation creation/reactivation across uniqueness, outgoing/incoming cardinality and acyclic graph domains; concurrent PostgreSQL tests are committed but unverified. Relation validity/effectiveness now uses an injected Clock and one captured instant per operation; PostgreSQL boundary tests use a controllable clock. The unauthenticated generic NodeRelationController has been removed; external create derives HUMAN/SERVICE actor and HUMAN/App declarer from AuthenticatedContext, requires source=declarer and a SOURCE_OWNER v2 rule, and records successful mutations in V19 audit events. PLATFORM_ONLY rules prevent self-created HUMAN membership and require internal platform mutation for role grants. V20 migrates legacy rules to PLATFORM_ONLY and rejects live legacy relations with non-Platform declarers; V21 declares App requests, HUMAN membership and AUTH_ROLE grants; V22 separates APP.GRANTS_ACTION from AUTH_ROLE.GRANTS_ACTION and validates App grant provenance; V23 stages V13 authorization records and V24 converts memberships into relation rows. V26 includes textual actionId in canonical relation identity and preserves it during relation-rule uniqueness rewrites. Authorization decision audit is now separate from relation-mutation audit (V27); external actor-aware transition APIs remain. Verified CI remains |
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
| Framework authorization policy execution | PARTIAL | `FrameworkActionAuthorization` checks exact active target Node/action grants: HUMAN membership → AUTH_ROLE grant, and App grant → matching active App request. Both are required independently when both principals are required. Missing/expired/revoked/wrong-action/wrong-target/inactive Node grants deny. Target Node retains business-resource authorization. V27 records ALLOW/DENY decision events before dispatch; audit-write failure prevents dispatch. App request/review/grant management, denial reasons beyond the evaluator, combined-principal end-to-end coverage and verified CI remain |
| Versioned Node relation contract | PARTIAL | v2 JSON Schema requires explicit SOURCE_OWNER/PLATFORM_ONLY declarer policy; V20 converts legacy v1 rules to PLATFORM_ONLY and aborts if live legacy relations have non-Platform declarers; V21 declares APP.REQUESTS_ACTION, AUTH.MEMBER_OF and AUTH.GRANTS_ACTION with typed request/grant metadata schemas; V14/V15/V16/V17/V18/V19 foundations, scoped relation checks, rule compatibility guards and PostgreSQL migration/integration tests are committed; full CI verification, external transition APIs and protected platform grant administration remain |
| Framework AUTH_ROLE NodeType | DONE | SYS/AUTH_ROLE registered; role instances use the shared Node identity and archive lifecycle |
| HUMAN role membership management | PARTIAL | V23/V24 stage and convert V13 membership rows to HUMAN → AUTH_ROLE `AUTH.MEMBER_OF` relations, preserving legacy IDs, status, validity, revision, grantor and original row snapshot; V24 aborts on missing/mismatched identities, invalid provenance, changed staged rows or uniqueness conflicts. AuthRoleService membership create/read/revoke now uses the relation model and actor-aware audit. Role-management mutations now require an effective membership in the reserved Platform Administrator AUTH_ROLE. PlatformBootstrap creates that reserved role; the optional `framework.auth.bootstrap-administrator-human-node-id` setting performs one-time operator-controlled enrollment through the actor-aware relation service, preserving audit and never reactivating historical membership. Without configured enrollment, administration remains fail-closed. The reserved role cannot be archived through NodeService. The protected management action is not yet exposed through Gate, and successful bootstrap/admin paths still require PostgreSQL/CI verification. V13 membership table is retained as immutable migration evidence; PostgreSQL conversion and service integration tests are committed but unverified |
| Role-to-action grant management | PARTIAL | New grant/read/revoke operations now use HUMAN-audited `AUTH_ROLE → target Node` `AUTH.GRANTS_ACTION` relations. Grant creation resolves the exact target Node ID from `GateRegistry.RegisteredEntry` and accepts only Manifest actions requiring HUMAN authentication and Framework authorization. Relation identity and advisory uniqueness locks include a validated `actionId`, allowing multiple actions on one target without allowing duplicate grants for the same action. V26 migrates existing action-bearing relation keys and aborts on collisions; relation lifecycle and exact-target tests are committed but CI/PostgreSQL verification remains pending. V13 permission rows remain staged until Gate has registered the owning Node Manifest. An explicit post-registration migration service now resolves each legacy action to the exact RegisteredEntry Node ID, validates HUMAN and Framework authorization requirements, imports the original relation ID/lifecycle/revision/grantor audit, and marks only successfully imported rows CONVERTED. Unregistered actions remain PENDING with an error; actions whose current Manifest is incompatible are REJECTED. The service is deliberately not an ApplicationRunner because plugin registration order is not a reliable migration boundary. It is currently an internal service only: no operator command or protected Gate management action invokes it yet, so production conversion is not enabled. App request/review/grant administration remains unimplemented; exact-action invocation evaluation and decision audit are implemented |
| Platform role catalog declaration | NOT STARTED | Annotation processor experiment removed; use reviewed platform configuration/manifest declarations only after schema and reconciliation rules are defined |
| Framework platform role catalog | NOT STARTED | Define Platform Administrator and Developer as reviewed platform declarations; no arbitrary platform-role creation |
| App registration governance | PARTIAL | APP NodeType exists; App Manifest capability requests, review/grants, controlled edits, suspension/revocation effects, and audit history remain; V22 now provides distinct App-grant and HUMAN-role-grant relation contracts |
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
- V16 provides independent typed JSONB relation attributes; V18 aligns persisted self-edge policy with `allowSelf`; V17 normalizes legacy uniqueness keys; V20 migrates v1 relation rules to v2 with PLATFORM_ONLY defaults; V21 declares App request and platform role membership/grant rules; V22 separates App and HUMAN grant contracts; V23 stages legacy authorization rows; V24 converts role memberships and preserves original provenance. App Manifest registration/review and Auth evaluation remain outstanding;
- NodeType relationRules are validated eagerly against v2; rule updates check live target types, attributes, declarer policy, cardinality, uniqueness, self-edge and acyclic compatibility before commit;
- V15 snapshots source_node_type_id on each relation; cardinality, uniqueness identity and acyclic reachability now scope by source NodeType;
- directional cardinality semantics are implemented; deterministic advisory locks serialize create/reactivate checks across uniqueness, outgoing/incoming cardinality and acyclic graph domains;
- the generic unauthenticated NodeRelationController has been removed; external create derives HUMAN/SERVICE actor and HUMAN/App declarer from AuthenticatedContext, requires SOURCE_OWNER policy and source=declarer, and appends an audit event transactionally; PLATFORM_ONLY membership/grant rules cannot be self-declared; AuthRoleService membership mutations now use an internal actor-aware platform path and shared relation audit; general external transition APIs and denied-attempt audit remain;
- relation lifecycle, effective-state reads and expiry scheduling use injected Clock with one captured instant per operation;
- AuthRoleService membership create/read/revoke is now relation-backed with HUMAN actor and Platform declarer audit; role-to-action grants still use V13 and need Gate Manifest resolution and explicit legacy-scope policy. Denied-attempt audit and general external actor-aware transitions remain unimplemented.

Required next work: implement platform-authorized HUMAN membership and AUTH_ROLE grant mutation through Gate/Auth, actor-aware external transition APIs, and independent denied-attempt audit; complete PostgreSQL concurrency verification before exposing relation mutation externally. App Manifest registration/review and invocation-time Auth evaluation remain separate follow-on work. V3 must remain immutable; all schema evolution is forward-only.


## Relation contract design checkpoint

ADR-0006 defines the accepted v2 relation contract:
- relation instances remain directed edges in `fw_node_relation`; no per-relation Node or duplicate global relation registry;
- the source NodeType owns versioned v2 outgoing relation rules, each rule's attributes schema and explicit SOURCE_OWNER/PLATFORM_ONLY declaration policy;
- APP.REQUESTS_ACTION is source-owner declared; HUMAN.MEMBER_OF and AUTH_ROLE.GRANTS_ACTION are platform-only;
- relation attributes are separate from the uniqueness key; V25 makes historical requestedScope/approvedScope metadata optional and non-authoritative for Auth;
- relation creation/reactivation use deterministic transaction-scoped advisory locks for uniqueness, directional cardinality and acyclic graph domains; concurrent PostgreSQL tests are committed but await CI execution;
- declarer identity is separate from the trusted authenticated actor;
- authorization evaluates relation effectiveness at invocation time using an injected Clock.

ADR-0006 is accepted. Implemented foundations include the v2 JSON Schema and validator with per-rule declarer policy; V14 relation-rule normalization; V20 secure v1-to-v2 migration; V21 system NodeType declarations and typed App request/role grant metadata schemas; V15 source NodeType snapshot; V16 typed immutable relation attributes; V17 legacy uniqueness-key normalization; V18 policy-aware self-edge persistence; directional cardinality and source-type-scoped uniqueness/cycle checks; existing-relation compatibility checks for NodeType rule updates; canonical uniqueness-key rewrites when uniqueness mode changes; deterministic advisory locks for create/reactivate; and injected Clock semantics for lifecycle/effectiveness/expiry. PostgreSQL coverage is committed for migrations, attributes, rule compatibility, concurrent cardinality/acyclic mutations and clock boundaries. These tests remain unverified: GitHub Actions jobs are failing before runner assignment (`runner_id=0`, empty steps, no downloadable logs), so no Maven test result is available. Keep this capability PARTIAL. Remaining gates: platform grant authorization, actor-aware external transitions, denied-attempt audit, full CI verification and broader concurrency coverage. Empty `targetTypes` means unrestricted targets; a missing `attributesSchema` permits only an empty attributes object.


## Authorization relation correction (2026-12-10)

V22 separates App approval from HUMAN role authorization: APP.GRANTS_ACTION is a platform-only grant linked to its matching APP.REQUESTS_ACTION; AUTH_ROLE.GRANTS_ACTION no longer requires App request linkage. Migration preflight rejects malformed or orphaned App grants. The V13 membership table is no longer an application write source; V13 permission records remain transitional. AuthRoleService membership persistence is relation-backed; the evaluator and permission conversion remain outstanding.


## Legacy authorization migration checkpoint (2026-12-10)

V23 adds `fw_auth_legacy_authorization_migration` as a durable conversion ledger. V24 refreshes any records written after V23, rejects changed staged membership snapshots, and converts pending role memberships to `AUTH.MEMBER_OF` relations. It preserves original membership IDs, validity, status, revision and grantor attribution; terminal source metadata remains in the full JSONB ledger and audit context. The `AuthRoleService` membership methods now read and write the relation model. The V13 membership table is retained as immutable migration evidence and is no longer the membership write path.

Role-permission conversion must resolve the legacy action through the currently registered Gate entry and use that entry's Node ID as the relation target. It must validate that the target Node Manifest still declares the exact action. V13 contains no target Node ID. Conversion must resolve the exact action through Gate and must not invent a resource scope; the accepted v1 model grants the exact action capability. Membership conversion and permission conversion must preserve legacy identifiers and grantor attribution in auditable provenance. Do not retire V13 tables until all staged rows are converted or explicitly rejected, counts and invariants are reconciled, and the new Auth evaluator no longer reads legacy tables.


## V24 membership conversion checkpoint (2026-12-10)

V24 refreshes missing V13 snapshots (including writes made after V23), rejects changed pending membership snapshots, and converts membership records to `AUTH.MEMBER_OF` relations. It requires the active Platform Node and exact v2 HUMAN_IDENTITY relation contract; it rejects missing or wrong-type endpoints/grantors, invalid source metadata, original-ID collisions and live uniqueness conflicts. The legacy membership UUID becomes the relation UUID. Legacy lifecycle status, validity, revision and timestamps are preserved; complete source JSON (including legacy `revoked_at`) remains in the migration ledger. The migration is atomic with relation audit insertion.

`AuthRoleService.assignRole`, `membership`, and `revokeMembership` now use `AuthRoleRelationStore`. New grants/revocations carry the actual HUMAN actor and Platform declarer separately in audit. The V13 membership table is no longer written by application code. V13 permission rows remain staged and the role-to-action methods still use the legacy permission table pending exact Gate Manifest target resolution and relation-backed grant implementation. Migration and service tests are committed but remain unverified because CI jobs do not reach a runner.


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

PostgreSQL tests cover denial for an ordinary HUMAN, idempotent bootstrap enrollment, audit provenance, and authorized role creation. These tests are committed but not verified because GitHub Actions jobs continue to fail before runner assignment. The administrative Gate entry and an operational first-admin runbook remain outstanding; do not expose role-management APIs until those are complete.


## Relation-backed Gate authorization checkpoint (2026-12-10)

The runtime evaluator is now wired into Gate's existing invocation security boundary. For an action whose Manifest declares Framework authorization as REQUIRED:

- HUMAN authorization requires an active HUMAN Node, an effective platform-declared `AUTH.MEMBER_OF` relation to an active AUTH_ROLE Node, and an effective platform-declared `AUTH.GRANTS_ACTION` relation from that role to the exact registered target Node with the exact action ID.
- SERVICE/App authorization requires the authenticated service context's App Node to be active and an effective platform-declared `APP.GRANTS_ACTION` relation to the exact target Node/action. The grant must reference an active `APP.REQUESTS_ACTION` relation matching the same App, target Node and action ID.
- An entry requiring both principals must pass both checks. Neither principal can substitute for the other. Missing, revoked, suspended, expired, not-yet-valid, wrong-target, wrong-action, inactive-Node, or missing-request grants deny invocation.
- If Framework authorization is REQUIRED but the Manifest requires neither SERVICE nor HUMAN authentication, invocation is denied. This avoids an unauthenticated authorization bypass.
- Business resource ownership and tenant/organization/store checks remain inside the target Node. No generic scope evaluator was introduced.

The implementation is `FrameworkActionAuthorization`, called by `RelationBasedInvocationSecurity`. Unit tests cover HUMAN-only and App-only grant acceptance, independent dual-principal denial, no-principal denial, and malformed App identity denial. A PostgreSQL integration coverage exercises both HUMAN membership-plus-exact-action-grant and App request-to-approved-grant linkage, including revocation of the underlying membership/grant or request. The App request/review/grant administration service is now implemented internally; App actions requiring Framework authorization still remain denied until a platform-approved grant exists. Protected Gate entries for request submission and administrator review are not yet exposed. The evaluator and tests are committed; execution remains unverified pending a working CI runner or local Maven run.


## App request identity correction (V28)

`APP.REQUESTS_ACTION` uniqueness now includes the declared `actionId`, matching the fact that each request relation represents one exact action. This permits a single App to request multiple actions on the same target Node while preserving duplicate-request prevention for the same App/target/action tuple. V28 backfills action-aware keys for existing live requests and aborts on malformed metadata or collisions. Runtime key generation, invariant locking, NodeType uniqueness validation, and uniqueness-key rewrites use the same action identity. This does not grant permissions; App approval and `APP.GRANTS_ACTION` remain separate platform-controlled operations.

## App action request review service (V29)

App action request review is now implemented as an internal service. `AppAuthorizationService` requires the shared Platform Administrator HUMAN guard, locks the exact `APP.REQUESTS_ACTION` relation, rejects inactive/ineffective or already-reviewed requests, checks the stored Manifest version against Gate, and confirms that the exact action is still registered by the request's target Node. Only actions requiring both client authentication and Framework authorization can receive App grants.

An APPROVED decision creates an `APP.GRANTS_ACTION` relation from the requesting App to the exact target Node/action, linked to the originating request, then stores the review decision in the same transaction. A REJECTED decision closes the request relation through an actor-attributed terminal lifecycle transition, then stores the reviewer, time and optional reason without creating a grant. The distinct review decision preserves rejection semantics, and the closed relation frees the App/target/action live uniqueness key for a later fresh request. V29 enforces one review record per request and the decision/grant nullability invariant. The review repository has no update/delete operation; this is application-level append-only, not tamper-proof against database administrators.

The Platform Administrator check was extracted into `PlatformAdministratorGuard` and reused by AuthRoleService. The App relation store exposes only the narrow platform grant operation; ordinary App relation creation remains source-owned. Unit tests cover approval, rejection, unsupported Manifest version and duplicate decisions. Revocation is available only for grants linked to an APPROVED review record; it revokes the grant and closes the originating request atomically, recording HUMAN actor audit events for both relations. The service is not yet exposed through Gate: protected administrative review actions and the App request-submission entry remain outstanding. CI execution remains unverified.

## Authorization decision audit (V27)

`fw_authz_decision_event` records one event for each completed Framework action authorization decision: ALLOW or DENY, target Node, stable action ID, SERVICE identity Node, App Node, HUMAN Node, client ID, stable reason code and evaluation timestamp. The evaluator writes the event before Gate dispatch; if the audit write fails, the request does not proceed. The table is separate from relation-mutation audit because invocation decisions are not relation lifecycle operations.

This is application-level append-only behavior, not a tamper-proof audit system: no database trigger prevents privileged database operators from modifying rows. V1 does not store bearer tokens, token IDs, request bodies, or arbitrary caller attributes. Authentication failures occurring before the authorization evaluator (for example, invalid tokens) are not represented in this table. Correlation/request IDs and retention/export policy remain future work.


## Delivery-control reconciliation (2026-12-11)

The current delivery sequence and cross-module task ownership are maintained in `docs/DELIVERY_CONTROL.md`. This control document does not replace the detailed capability evidence in this ledger.

The latest implementation includes the reserved `SYS/AUTH` Gate Node with App action-request submit/review/revoke/read-review actions and seven exact role administration actions. It also includes the one-shot first Platform Administrator provisioner, dual HUMAN+SERVICE authorization evaluation, and correlated ALLOW/DENY decision events. These implementations do not mean the App Manifest registration lifecycle, full combined-principal acceptance matrix, or audit read API is complete.

Authorization-decision audit read access is NOT STARTED as an application feature: there is no scoped repository query, reader authorization service, Gate action, or PostgreSQL read-isolation test. ADR-0009 is the accepted contract for that work.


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

The PostgreSQL concurrency suite now executes three barrier-synchronized competing-write scenarios through the production relation service inside independent transactions: (1) identical GLOBAL uniqueness identity, (2) two writes sharing a ONE_TO_ONE outgoing source and then a shared incoming target, and (3) opposing edges in an acyclic relation graph. Each race asserts exactly one committed relation and one HTTP 409 domain conflict; persisted row counts and the successful mutation audit are checked. The tests exercise the transaction-scoped PostgreSQL advisory locks, not mocks. CI run `48826996875` for commit `a1bd28e` passed 236 tests, zero failures/errors/skips.
