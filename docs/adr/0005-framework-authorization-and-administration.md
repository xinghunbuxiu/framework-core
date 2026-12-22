# ADR-0005: App Capability Declaration and Relational Framework Authorization

- Status: Accepted
- Date: 2026-12-09
- Supersedes: Earlier draft decisions in this ADR that described dedicated role membership/permission tables and annotation-based role discovery.

## Context

Framework authenticates HUMAN and SERVICE identities and routes registered Node entries through Gate. The Node Manifest currently declares entry authentication and authorization requirements, but the full App capability request, approval, grant, and runtime evaluation lifecycle is incomplete.

The platform needs a clear separation between:
- what an App says it needs;
- what the platform approves for that App;
- what a HUMAN is allowed to do;
- what action a Node actually exposes.

## Decisions

### 1. App Manifest is the capability declaration boundary

1. Each App registers a versioned App Manifest, analogous in purpose to Android's application manifest.
2. The Manifest declares exact Framework Node actions the App intends to call and the requested scope/context required for those calls.
3. A declaration is a request only. It does not create an effective grant and does not authorize a HUMAN.
4. The platform can review, approve, reject, narrow, suspend, or revoke requested capabilities.
5. App code triggers the actual call through the normal Framework invocation protocol. It does not bypass Gate/Auth by relying on its declaration.
6. An App that uses only public existing Framework capabilities does not become a Framework plugin. App registration and plugin installation are separate concepts.
7. App business roles, business authorization rules, and business data remain owned by the App.

### 2. Shared Node relation model is the relationship source of truth

Use `fw_node_relation` for relationships whose endpoints are Nodes, including:
- HUMAN `MEMBER_OF` AUTH_ROLE;
- AUTH_ROLE `GRANTS` a target Node action, with the exact action identifier carried as relation metadata;
- APP `REQUESTS` a target Node action;
- APP `GRANTED` a target Node action.

The exact relation type names and metadata schemas must be registered and validated as relation rules; the examples above describe semantics, not permission to hardcode arbitrary relation strings.

The current relation table provides relation identity, source/target Node IDs, declaring Node reference, status, validity window, revision, and timestamps, with source/target/status/type indexes. It does not yet provide a general relation-attributes field. A forward migration must add a schema-validated attributes object (including the exact action identifier for action-level relations) and an appropriate action lookup index; do not overload the existing uniqueness_key JSON solely to carry business metadata. Queries must use the existing directional indexes plus the new action index so Auth can efficiently find a HUMAN's roles, a role's grants, and an App's approved capabilities.

Do not create a second membership/grant relationship subsystem. Do not force non-Node data into Node relations: credential secrets, tokens, and sessions retain their dedicated security tables.

A relation is not automatically trusted because it exists. Creation, transition, and revocation must validate endpoint Node types and lifecycle, relation ownership, scope, actor authorization, validity, uniqueness, and optimistic revision. App request relations must never be interpreted as grant relations.

### 3. Authorization is evaluated at invocation time

For a protected action, the intended decision requires all applicable conditions:
1. The action exists and is eligible for invocation in the current Gate registration.
2. The calling App/Service principal is authenticated.
3. The App has an active platform-approved grant for that exact action and scope.
4. If the entry requires HUMAN authentication/authorization, the HUMAN identity and session are valid.
5. The HUMAN has an active role membership and that role has an active grant for the exact action, in the correct Framework scope.
6. All relevant Nodes and relations are active and within their validity windows.

A missing identity, request, grant, role, relation, action, or policy state fails closed with a typed authorization error. App grants and HUMAN role grants are independent conditions; neither substitutes for the other.

Gate only resolves and dispatches registered entries. Auth authenticates principals and evaluates authorization. The target Node still owns its business validation and execution.

### 4. Framework roles and App roles have separate ownership

Framework owns only platform roles such as Platform Administrator and Developer. These are AUTH_ROLE Nodes with their own Node IDs and the shared Node lifecycle, including archive semantics. The platform role catalog is controlled by reviewed platform configuration/release; arbitrary self-service platform role creation is not part of v1.

An App owns its business roles and business authorization. App-scoped roles cannot grant Framework platform capabilities, and Framework platform roles cannot be reused as App business roles.

A role declaration/catalog entry is not a membership or grant. Human assignment and effective permission relations are explicit, authorized, auditable operations.

#### Amendment (2026-12-22, ADR-0159)

Three distinct layers:

1. **Catalog reserved identity roles** (`platform-role-catalog.json`): Platform Administrator and Developer only. Developer conveys no permission until explicit grants exist.
2. **Admin-created Framework capability AUTH_ROLE Nodes** via Platform-Administrator-only `auth.role.create`: still Framework-owned relation-backed RBAC; may receive Gate grants **except** actions whose Gate target is PLATFORM / AUTH / PLUGIN / SECRET (those remain Platform-Administrator-only).
3. **App-owned business roles**: never stored as `AUTH_ROLE` or platform catalog entries; org/tenant/record authorization remains App/plugin-owned (ADR-0008 / ADR-0044).

### 5. No annotation processor in the accepted design

The experimental `FrameworkRoleDefinition` annotation and `framework-processor` module are removed. They added build complexity but did not provide App registration, complete manifest validation, role Node lifecycle, safe reconciliation, or authorization evaluation.

Do not reintroduce compile-time annotation processing as a parallel source of truth. If a typed Java API is later useful, it must serialize into the same versioned Manifest contract and pass the same scanner/validator; it must not define separate registration semantics.

### 6. Migration discipline

The existing V13 migration created dedicated role membership and permission tables. Applied Flyway migrations are immutable and must not be edited or deleted. Those tables are transitional implementation only. A forward-only migration must move the required data to `fw_node_relation`, preserve identifiers, status, validity, revision and grantor attribution, verify row counts and uniqueness, and only then retire the old tables in a later safe migration.

Before writing that migration, specify the relation metadata schema, relation type rules, grantor representation, lifecycle behavior, and rollback/backup procedure. No data migration is included in this ADR change.

## Current relation subsystem audit (2026-12-09)

The existing `fw_node_relation` implementation is a reusable foundation, but it is not yet sufficient for authorization relationships. The following are confirmed from the current source and migration:

### Existing capabilities to preserve

- Directed Node-to-Node edges with source, target, relation type, and declaring Node.
- ACTIVE/SUSPENDED/REVOKED/EXPIRED lifecycle, validity window, revision, and timestamps.
- Source/target/declarer indexes and a partial unique index over the canonical `uniqueness_key`.
- Source NodeType outgoing relation rules for target types, cardinality, uniqueness, self-edge, and acyclic behavior.
- Node endpoint and NodeType active-state checks on relation creation; activation revalidates endpoints and relation rules.

### Confirmed gaps and risks

1. **No relation attributes:** V3 stores only `uniqueness_key`; it has no independent business `attributes` field. Exact action identifiers, App capability scope, and policy metadata therefore have no valid typed storage location.
2. **Relation-rule validation is incomplete:** NodeType create/update only require `relationRules` to be a JSON object. Rule structure and values are parsed lazily by `NodeRelationService.findRule` at relation creation. Invalid declarations can be stored and only fail when used. Updating rules does not check whether existing live relations would become invalid.
3. **Cardinality is not concurrency-safe:** cardinality is checked by a read-before-write query. Concurrent transactions can both pass and insert edges that violate ONE_TO_ONE, ONE_TO_MANY, or MANY_TO_ONE. The uniqueness index protects only the generated uniqueness key, not every cardinality rule.
4. **Acyclicity is not concurrency-safe:** recursive reachability is checked before insert without serializing competing graph mutations. Concurrent opposing edges can each pass and jointly create a cycle.
5. **Authorization actor enforcement is absent at this layer:** the public relation controller exposes create/update/suspend/activate/revoke operations, while the service currently validates active Nodes and relation rules but does not establish a trusted authenticated actor or prove that the actor may mutate the specific relation. The authorization boundary must be enforced before these operations are exposed for role and App grants.
6. **Time is not injectable:** relation effective-state and validity checks call `OffsetDateTime.now()` directly. Introduce an injected `Clock` before adding security-sensitive validity semantics and deterministic tests.
7. **Declarer semantics need stronger enforcement:** `declared_by_node_id` is checked only for active Node existence (plus the SYS special case). General relation ownership must verify that the declarer is authorized by the source Node/NodeType policy to create that relation.
8. **Expiry semantics are split:** scheduled expiry changes stored status, while effective-state reads also evaluate timestamps. Preserve the distinction between persisted lifecycle status and computed effectiveness; do not treat a delayed scheduler as permission to use an expired grant.

### Required design before implementation

- Add a versioned, schema-validated `attributes JSONB NOT NULL DEFAULT '{}'` field distinct from `uniqueness_key`.
- Define relation-type-specific attribute schemas and validation at NodeType registration/update time, not only at edge creation.
- Define exact-action identity as a stable action identifier plus target Node ID; define App requested scope separately from approved scope.
- Define whether a relation's declarer is source owner, platform authority, or another explicitly authorized Node, with actor attribution retained separately where needed.
- Specify database-enforced cardinality and concurrency strategy. Candidate approaches include normalized endpoint lock ordering/advisory transaction locks plus rechecking under lock, or specialized partial unique indexes for fixed relation types. Do not assume a pre-check is sufficient.
- Serialize graph mutations for acyclic relation types, or remove the acyclic promise where safe enforcement cannot be guaranteed.
- Make NodeType relation-rule updates revisioned and validate all existing non-terminal relations against the proposed rules before accepting the update.
- Add PostgreSQL concurrency tests for duplicate creation, each cardinality mode, opposing cycle creation, rule updates, expiry boundaries, and revoked/suspended grant behavior.
- Inject `Clock` and use it consistently for create, update, activation, effective reads, and tests.

No schema or runtime changes are included in this audit commit. V3 remains immutable; attributes and any supporting indexes must be added through a new forward-only migration after the metadata and locking design is approved.

## Implementation order

1. Audit relation rules and generic relation service constraints against the authorization relationship requirements.
2. Define and version relation rules and the relation attributes schema; add a forward migration for validated attributes and action lookup indexing.
3. Define the App Manifest schema and registration/review lifecycle.
4. Implement forward-only V13-to-relation migration with PostgreSQL integration tests.
5. Replace transitional AuthRoleService persistence with relation-backed services; establish trusted authenticated actor context and enforce administrative authorization.
6. Implement the Auth evaluator and wire it into the Gate invocation pipeline.
7. Implement App suspension/revocation effects and audit history.
8. Add tests for App-only calls, HUMAN-only authorization, combined checks, exact Node/action matching, dual-principal invocation, revocation, expiry, archive, concurrency, and fail-closed behavior.

## Consequences

- One relation model is used to locate and manage Node-to-Node relationships.
- App declarations cannot self-grant permissions.
- App capability grants and HUMAN role permissions remain separate authorization dimensions.
- Gate and Auth responsibilities remain narrow and testable.
- The annotation processor is no longer part of the build or architecture.
- Existing V13 data is preserved until a tested forward migration is delivered.


## Authorization model correction (2026-12-10)

The current V22 relation contract makes the distinction explicit: `APP.REQUESTS_ACTION` is App-owned intent; `APP.GRANTS_ACTION` is a platform-only grant linked to the exact request relation; `AUTH_ROLE.GRANTS_ACTION` is a platform-only HUMAN-role grant and does not require an App request link. At invocation time, App grant and HUMAN role grant are independently evaluated. The optional historical `requestRelationId` property on an existing role grant is retained as provenance only and is not required or interpreted as the authorization basis.


## Legacy data migration checkpoint (2026-12-10)

V23 implements the lossless staging layer for V13 membership and permission rows in `fw_auth_legacy_authorization_migration`, keyed by original record type and ID. V24 converts membership rows and `AuthRoleService` membership create/read/revoke now uses the relation model. V13 permission rows remain staged and permission management remains on the legacy table pending Gate target resolution and relation-backed exact-action grant implementation.

The second stage must convert memberships to HUMAN `AUTH.MEMBER_OF` relations and permissions to AUTH_ROLE `AUTH.GRANTS_ACTION` relations. Permission conversion must resolve each legacy action through a registered Gate entry and verify the target Node Manifest action. V13 did not store a target Node ID; migration must resolve the action through the current Gate registration. ADR-0008 defines exact-action capability grants and defers generic resource scopes to the target Node. Preserve original record IDs and grantor attribution in migration provenance/audit. V13 retirement is prohibited until every staged record is converted or explicitly rejected, source/target counts reconcile, and all Auth reads and writes use the shared relation model.


## V24 membership migration and service cutover (2026-12-10)

V24 performs the membership half of the V13 migration. It re-stages any V13 membership rows not present in the V23 ledger, verifies that staged rows have not changed, validates HUMAN_IDENTITY/AUTH_ROLE endpoint types, grantor identity, the active Platform Node and the exact `AUTH.MEMBER_OF` v2 contract, then inserts relation rows using the original membership UUID as the relation UUID. Status, validity, revision and timestamps are retained; full original row JSON remains in the migration ledger, including the legacy `revoked_at` value not represented by the relation schema. The audit event attributes the historical grant to its HUMAN grantor while the relation declarer remains the Platform Node.

`AuthRoleService` membership create/read/revoke now uses `AuthRoleRelationStore` and the shared relation lifecycle. New revocations record the authenticated HUMAN actor and Platform declarer. The V13 membership table is retained as immutable migration evidence, not as a runtime write source. V13 permission records remain staged and permission management remains on the legacy table until Gate Manifest target resolution and a reviewed scope migration policy are implemented.


## V24 membership conversion and service cutover (2026-12-10)

V24 converts the membership dimension of V13. It refreshes missing ledger snapshots, rejects changed pending records, verifies HUMAN_IDENTITY/AUTH_ROLE endpoints, grantor identity, the active Platform Node and the exact v2 `AUTH.MEMBER_OF` contract, then inserts relations using original membership UUIDs. Lifecycle status, validity, revision and timestamps are retained; the full original row remains in the ledger, including `revoked_at`, which is not a relation column. Audit records preserve the historical HUMAN grantor separately from the Platform declarer.

`AuthRoleService` membership create/read/revoke now uses `AuthRoleRelationStore` and the shared relation lifecycle. New revocations record the authenticated HUMAN actor and Platform declarer. The V13 membership table remains immutable migration evidence and is no longer the application write path. V13 permission records remain staged and permission methods remain on the legacy table until Gate Manifest target resolution and a reviewed legacy-scope policy are implemented.


## Node lifecycle ownership correction (2026-12-11)

Node creation always produces a PENDING Node. Activation is a Node lifecycle transition owned by NodeService, not a direct status update in identity- or role-specific services. `NodeService.activatePending(id, expectedRevision)` locks the Node, requires PENDING state and the exact revision, revalidates the active NodeType and active owner/parent Nodes, then performs the revisioned transition to ACTIVE. HumanIdentityService and AuthRoleService use this operation instead of updating `fw_node.status` themselves. The transition remains an internal service operation; no generic public activation endpoint is added.


## Reviewed platform role catalog (2026-12-12)

The built-in Framework role catalog is a reviewed release artifact at `framework-core/src/main/resources/platform-role-catalog.json`. Catalog schema version 1 declares exactly two Framework-owned AUTH_ROLE Nodes: Platform Administrator and Developer, each with a stable Node ID and an independent catalog version. The declaration contains identity and descriptive metadata only; it contains no permission list, action grant, membership, or implied authorization.

Bootstrap reconciliation follows these rules:

1. Reconciliation acquires one PostgreSQL transaction-scoped advisory lock, so concurrent Framework instances cannot race catalog creation.
2. A missing catalog Node is created through the NodeService PENDING → ACTIVE lifecycle using its declared stable Node ID.
3. An existing Node at a reserved ID is accepted only when its NodeType, name, description, owner, parent, and ACTIVE state exactly match the reviewed declaration. Conflicting identity or metadata fails startup; it is never overwritten. The exact pre-catalog Platform Administrator Node may be adopted without changing its existing grant relations.
4. `fw_platform_role_catalog_entry` records the role key, stable Node ID, and catalog version. Key/Node remapping, stale registered entries, or version drift fails startup and requires an explicit reviewed migration.
5. Catalog-managed role Nodes cannot be updated, deleted, or archived through ordinary Node lifecycle APIs.
6. Reconciliation never creates, changes, or removes `AUTH.MEMBER_OF` or `AUTH.GRANTS_ACTION` relations. Platform Administrator's administrative grants remain a separate, explicit Auth registration responsibility. Developer currently has no grants; its existence conveys no permission.
7. App business roles remain App-owned and are not entries in the Framework platform catalog.

This registry is declaration provenance, not a second role or permission store. The shared Node and relation models remain authoritative for role identity, membership, grants, and lifecycle evidence.


## Development schema convergence: retire legacy role tables (2026-12-14)

The previous V13/V23/V24 migration checkpoint described a lossless legacy-data migration path. The development project has since explicitly chosen a clean database rebuild instead of carrying old development authorization records forward. This decision is limited to rebuildable development databases; it is not a production data migration strategy.

The active authorization model is now exclusively NodeRelation:

- HUMAN → AUTH_ROLE membership: `AUTH.MEMBER_OF`.
- AUTH_ROLE → target Node Action grant: `AUTH.GRANTS_ACTION`.
- `AuthRoleService` reads and writes these relations through `AuthRoleRelationStore`.
- `NodeRelationAuditRepository.findTerminalAt` reads only `fw_node_relation_audit_event`; it no longer queries the legacy migration ledger.

V38 drops `fw_auth_role_membership`, `fw_auth_role_permission`, and `fw_auth_legacy_authorization_migration`. The legacy Permission importer and migration status service have been removed. New development databases start without legacy role rows; role Nodes, memberships and grants are created through the current Node/NodeRelation lifecycle. Any environment containing role records that must be retained must not apply V38 without a separately reviewed export/import plan.

The historical V13/V23/V24 migration files remain temporarily so the current Flyway chain can still build a fresh database through V38. They will be removed only as part of the planned migration-chain squash after the generated Schema baseline is verified.
