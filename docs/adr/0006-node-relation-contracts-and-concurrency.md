# ADR-0006: Node Relation Contracts, Attributes, and Concurrency

- Status: Accepted
- Date: 2026-12-09
- Related: ADR-0005

## Context

The current `fw_node_relation` table is a directed edge between two Nodes. Its source NodeType owns an `outgoing` relation-rules JSON document. This is the correct architectural foundation, but the current implementation does not yet provide a safe contract for authorization relations: rules are parsed lazily; relation rows have no independent business attributes; read-before-write cardinality and cycle checks race under concurrency; actor authorization is absent at this layer; and timestamps use system time directly.

This ADR defines the contract before database or runtime changes. It does not authorize an immediate migration.

## Decisions

### 1. No separate Relation Node or global relation registry in v1

A relation is an edge, not a Node. Keep relation instances in `fw_node_relation`. The source NodeType owns its outgoing relation contracts in its existing `relationRules` document.

Do not introduce a Node per relation, a second membership/permission table, a global hardcoded Java enum of business relation names, or a separate relation-type registry duplicating NodeType ownership. A future shared catalog requires a concrete use case and a separate decision.

A relation contract is identified by source NodeType identity plus its declared relation type. Before V15, relation rows stored only the relation type string and checks could incorrectly couple different source NodeTypes. V15 now persists `source_node_type_id`, backfilled from the source Node, with a foreign key and indexes. V17 backfills the same identity into existing `uniqueness_key` JSON so duplicate detection remains continuous across the identity change. Runtime uniqueness identity, cardinality and cycle checks are scoped by `source_node_type_id + relation_type`. Node type identity is immutable for a Node, so this snapshot avoids repeated joins in hot authorization queries. The relation type string alone is not a globally trusted permission identifier. Authorization action identity is the target Node ID plus the target Node's stable action ID.

### 2. Versioned relation-rule contract

The NodeType `relationRules` document remains the source of truth. Its format must be versioned and fully validated on NodeType create/update.

Conceptual shape (illustrative, not yet the published JSON Schema):

```json
{
  "schemaVersion": 2,
  "outgoing": [
    {
      "type": "APP.REQUESTS",
      "targetTypes": ["SYS/RESOURCE"],
      "cardinality": "MANY_TO_MANY",
      "uniqueness": "GLOBAL",
      "allowSelf": false,
      "acyclic": false,
      "declarerPolicy": "SOURCE_OWNER",
      "attributesSchema": {
        "type": "object",
        "properties": {
          "actionId": { "type": "string", "minLength": 1 },
          "requestedScope": { "type": "object" }
        },
        "required": ["actionId", "requestedScope"],
        "additionalProperties": false
      }
    }
  ]
}
```

V21 initially declared `APP.REQUESTS_ACTION`, `HUMAN_IDENTITY.AUTH.MEMBER_OF`, and `AUTH_ROLE.AUTH.GRANTS_ACTION`. V22 corrects the authorization dimensions: `APP.GRANTS_ACTION` is a separate `PLATFORM_ONLY` relation with `actionId`, `approvedScope`, and required `requestRelationId`; `AUTH_ROLE.GRANTS_ACTION` contains `actionId` and `approvedScope`, with historical `requestRelationId` retained only as an optional metadata field. A HUMAN role grant must not depend on an App request. V22 preflights existing relation rows and aborts on malformed or untraceable App grants before updating the system NodeType contracts.

The published v1 JSON Schema remains the immutable pre-policy contract. V20 migrates persisted v1 declarations to v2 and assigns `PLATFORM_ONLY` to every legacy outgoing rule; it never grants legacy rows source-owner mutation rights. Before changing rules, V20 aborts if any live legacy relation is declared by a non-Platform Node, requiring explicit review instead of silently reinterpreting existing authority. New writes use `framework-core/src/main/resources/schemas/node-relation-rules-v2.schema.json`, and `NodeRelationRuleValidator` accepts only v2, including its required `declarerPolicy`. V14 first normalizes legacy rule structure; V20 then adds explicit mutation authority. `NodeTypeService` validates v2 declarations on create/update; omitted create-time rules use an explicit empty v2 document. Focused unit tests cover valid declarations, unversioned/incomplete declarations, duplicates, and invalid nested schemas. PostgreSQL migration and service integration still require CI verification. Empty `targetTypes` explicitly means any active target NodeType is allowed, matching the pre-v1 runtime behavior; callers should enumerate target identities when they need a restriction.

The relation-rule schema is versioned independently from the Node's ordinary attributes schema. Updating it increments the NodeType revision and must not silently reinterpret existing rows. Defaults must be explicit in the published contract, not scattered runtime fallbacks. V21 initially declared `APP.REQUESTS_ACTION` with required `actionId`, `requestedScope`, and `manifestVersion`; `HUMAN_IDENTITY` exposes `AUTH.MEMBER_OF` as `PLATFORM_ONLY`; V22 adds `APP.GRANTS_ACTION` as a distinct `PLATFORM_ONLY` App grant requiring `actionId`, `approvedScope`, and `requestRelationId`. `AUTH_ROLE.AUTH.GRANTS_ACTION` requires only `actionId` and `approvedScope`; `requestRelationId` is optional historical provenance and is not an authorization dependency. Requested and approved scopes are deliberately separate schemas. Empty `targetTypes` permits any active target NodeType at the relation layer; it does not prove that `actionId` exists. Auth approval/evaluation must resolve the target Node's registered Manifest entry and validate the action ID before granting or invoking it.

### 3. Relation attributes are separate from uniqueness identity

V16 adds `attributes JSONB NOT NULL` through a forward-only migration; V3 is immutable. Existing rows are backfilled to `{}` during migration, and the database default is then removed so all new writes provide attributes explicitly. V18 persists the `allowSelf` decision on each relation row and replaces V3's unconditional self-edge check with a policy-aware database constraint.

- `uniqueness_key` is only the canonical identity for duplicate prevention.
- `attributes` stores validated business metadata. A textual `actionId` in validated relation attributes is also part of canonical relation identity and its advisory uniqueness lock; this permits multiple action grants from one source Node to one target Node while preventing duplicate grants for the same action. V26 backfills this identity and aborts if existing live relations would collide. Relation-rule uniqueness revalidation and key rewrites preserve the same action dimension.
- The source NodeType relation contract owns the attributes schema; it is not copied into every relation row.
- DTOs expose attributes as a required JSON object validated on creation. Relation attributes are immutable after creation in v1; the update API does not expose an attributes mutation path.
- If a relation rule omits `attributesSchema`, only an empty object is allowed. Arbitrary unvalidated metadata is never accepted.
- NodeType rule compatibility checks validate existing relation attributes against a proposed schema before the rule update can commit.

Authorization metadata distinguishes request intent from platform approval, but ADR-0008 narrows Framework authorization v1 to exact Node/action capability grants:

| Relation semantic | v1 authorization metadata |
| --- | --- |
| App requests action | `actionId`, App Manifest version/reference |
| App is granted action | `actionId`, required request-relation provenance |
| Role grants action | `actionId`, optional approval provenance |

Historical `requestedScope` and `approvedScope` values from V21/V22 remain optional opaque metadata during the transition. V25 makes them optional and documents that Auth does not evaluate them. New v1 grant writers omit them. REQUEST is never interpreted as GRANT; an App request never creates a grant automatically.

Framework Auth authorizes invocation of the exact registered Node/action. The target Node owns business/resource authorization such as tenant, organization, store, and record ownership. A generic cross-Node scope evaluator is not part of v1; any future Framework-owned scope model requires a separate ADR grounded in a concrete resource and trusted context contract.

Add measured indexes only after query patterns are fixed. Relation lookup/cardinality indexes must include `source_node_type_id + relation_type` where applicable. The action lookup index must support target Node, relation type, action ID, and live status. Prefer a narrow expression/composite index over a broad GIN index when it serves the actual access path.

### 4. Cardinality semantics are directional

For an edge from source to target:

- `ONE_TO_ONE`: each source has at most one outgoing edge and each target at most one incoming edge.
- `ONE_TO_MANY`: each source may have many outgoing edges; each target has at most one incoming edge.
- `MANY_TO_ONE`: each source has at most one outgoing edge; each target may have many incoming edges.
- `MANY_TO_MANY`: no endpoint cardinality restriction beyond declared uniqueness.

These meanings must be consistent in service logic and PostgreSQL tests. For v1, ACTIVE and SUSPENDED rows reserve uniqueness/cardinality until revoked or expired; a suspended grant cannot be silently replaced by an overlapping grant.

### 5. Concurrency uses transaction-scoped invariant locks

A pre-check followed by insert is not concurrency control. Every mutation that adds/re-enables a relation or otherwise reserves an invariant domain must run in a transaction, acquire all relevant transaction-scoped advisory locks in deterministic sorted order, re-read state after locking, validate, then write. Creation and activation now use this protocol. Mutations that only release a reservation or remove an active graph edge (revoke, expiry, suspension, or validity shortening) are monotonic and cannot create an invariant violation; they may cause a conservative conflict in a concurrent writer, but not an invalid committed graph. Existing rows also use optimistic revision checks.

Lock domains:
- uniqueness: canonical uniqueness identity including source NodeType identity;
- outgoing cardinality: source Node plus `source_node_type_id + relation_type`;
- incoming cardinality: target Node plus `source_node_type_id + relation_type`;
- acyclic graph: one graph-mutation lock per `source_node_type_id + relation_type`.

The acyclic lock is intentionally coarse and serializes mutations to that graph. Replace it only with a proven graph-concurrency algorithm and tests. Deterministic lock ordering prevents avoidable deadlocks. Hash collisions may add contention but must never let mutations in the same invariant domain bypass each other. Database unique constraints remain the final guard for canonical uniqueness. When a NodeType changes its uniqueness mode, the compatibility validator first checks the proposed grouping and then rebuilds live rows' canonical `uniqueness_key` in the same transaction; the key's persisted mode never drifts from the rule.

Do not claim cardinality or acyclicity is database-enforced merely because the service ran a query before insert.

### 6. NodeType rule updates are guarded

On relation-rule update, lock the NodeType; validate the complete new document; inspect all non-terminal relations from that source NodeType; reject if any existing row violates target types, cardinality, uniqueness, attributes schema, or graph policy; then persist and increment revision atomically. Relation creation and activation take a shared lock on the source NodeType row, so the exclusive update lock serializes these operations with rule validation. The compatibility validator checks target types, attributes schemas, cardinality, uniqueness and acyclic policy before the NodeType update commits.

Never silently delete, rewrite, or reinterpret existing relations. An incompatible change requires an explicit migration plan and before/after validation.

### 7. Declarer, actor, and authorization are distinct

`declared_by_node_id` identifies the Node declaring/owning the relationship under the source NodeType policy. It is not the authenticated human/operator and is not proof of permission.

Mutation boundaries must receive a trusted `AuthenticatedContext` from Gate/Auth. The caller must never supply an actor identity.

Relation rules v2 add a required per-edge `declarerPolicy`:
- `SOURCE_OWNER`: only the authenticated owner of the source Node may declare the edge.
- `PLATFORM_ONLY`: only a trusted platform mutation path may declare the edge; this is the required policy for role membership and role-to-action grants unless a future reviewed policy explicitly narrows authority.

The actor/declarer mapping for the currently supported single-principal invocation modes is:
- HUMAN invocation: the authenticated `humanNodeId` is the actor and, for ordinary self-declared relations, the declarer.
- SERVICE invocation: the authenticated `serviceNodeId` is the actor; the App Node ID in the validated context attributes (`appNodeId`) is the declarer. The service identity is not substituted for the App.
- A SERVICE invocation may create an ordinary relation only from the App Node represented by its authenticated `appNodeId`; a HUMAN invocation may create an ordinary self-declared relation only from that HUMAN Node. This prevents a valid principal from writing edges on behalf of an unrelated source Node.
- The request's `declaredByNodeId` is not an authority input. For external invocation it must be derived from AuthenticatedContext; preferably remove it from the external request DTO. Internal platform operations may supply a declarer only through a non-public trusted method.
- Platform-managed relations, including role-to-action grants, are not self-declared by the source role. They require an explicitly authorized platform actor and a separate internal/admin mutation path. Do not grant this capability merely because a caller can name the Platform Node.
- `SYS.*` relations remain restricted to trusted Framework bootstrap/system services, independently of ordinary relation authorization.

The current Auth invocation implementation rejects combined HUMAN+SERVICE authentication, so the mapping above is intentionally single-principal. If combined authentication is introduced later, it requires a new explicit principal model and must not be inferred by merging fields.

V19 adds `fw_node_relation_audit_event` with actor kind/Node, declarer Node, relation reference, operation, ALLOW/DENY decision, structured decision context, and occurrence time. `NodeRelationAuditRepository` exposes insert only; successful create, validity update, suspend, activate, revoke, and expiry transitions append an ALLOW event in the same transaction as the mutation, so an audit write failure rolls back the mutation. External create events retain the authenticated SERVICE identity or HUMAN as actor and the derived App/HUMAN as declarer; internal platform operations are marked FRAMEWORK. The current application API is append-only, not tamper-proof against a database owner; no trigger-based enforcement is introduced. Denied-attempt recording in an independent transaction and external actor-aware transition APIs remain outstanding. The relation row's `declared_by_node_id` records declarer only; it is not the authenticated actor and is not proof of permission. Do not put a HUMAN actor in relation endpoint columns or trust caller-supplied actor/declarer IDs as authentication. Public mutation endpoints must not be exposed for ordinary callers before actor derivation, source ownership checks, audit recording, and Auth authorization all exist.

### 8. Time and effective state

Inject `java.time.Clock` and use one captured instant per relation operation, passing that instant into repository predicates and lifecycle writes. The expiry scheduler uses the same clock abstraction. Node relation integration tests use a controllable clock to verify validity boundaries.

Persisted status and effective state differ:
- persisted status represents lifecycle transitions;
- effective state is computed from status, validity window, and endpoint lifecycle at evaluation time.

Authorization checks effective state at invocation time; it does not depend on the expiry scheduler. The scheduler is housekeeping, not an authorization control. An expired relation cannot become effective because its stored status has not yet transitioned to EXPIRED. REVOKED and EXPIRED rows remain immutable.

### 9. Authorization metadata is immutable in v1

Metadata that changes grant meaning (action ID, approved scope, request linkage, approval provenance) is immutable after creation. To change a grant, revoke the old relation and create a newly reviewed grant. Validity extension may remain a separately revisioned operation only if the actor is authorized and policy permits it. This prevents silent widening of grants through JSON edits.

## Required verification

PostgreSQL integration tests must cover:
1. relation-rule validation on NodeType create/update;
2. duplicate relation types and unsupported schema versions;
3. attributes validation and rejection of unknown fields;
4. REQUEST/GRANT scope separation;
5. action lookup by target Node ID plus action ID;
6. every directional cardinality mode;
7. concurrent duplicate creation;
8. concurrent mutations sharing a source;
9. concurrent mutations sharing a target;
10. concurrent opposing edges for an acyclic contract;
11. rejection of rule updates invalidating existing relations;
12. suspended, revoked, and expired effectiveness;
13. validity boundaries using injected Clock;
14. HUMAN self-declaration, SERVICE-to-App declarer derivation, unauthorized source ownership, platform-managed grant authorization, and trusted system mutation;
15. audit provenance for actor, declarer, mutation, and authorization decision, including failed attempts;
16. v2 declarer policy enforcement and V20 legacy migration to PLATFORM_ONLY;
17. V21 system NodeType declarations for App requests, HUMAN membership and AUTH_ROLE grants, including distinct request/grant metadata schemas;
15. optimistic revision conflicts and deadlock-safe lock ordering.

Concurrency tests must run against PostgreSQL, not only unit mocks.

## Implementation sequence

1. Publish and unit-test the versioned relation-rule JSON Schema and validator. (Implemented.)
2. Normalize legacy declarations with V14 and validate create/update through NodeTypeService. (Implemented; CI verification pending.)
3. Snapshot source NodeType identity with V15, normalize legacy uniqueness keys with V17, and scope relation identity, directional cardinality and cycle checks accordingly. (Implemented; PostgreSQL migration coverage committed, CI verification pending.)
4. Guard NodeType relation-rule updates by checking every existing non-terminal relation against the proposed rules. (Implemented; PostgreSQL coverage committed, CI verification pending.)
5. Add typed relation attributes, immutable create-time validation, compatibility checks and the forward-only V16 migration. (Implemented; PostgreSQL coverage committed, CI verification pending.)
6. Align database self-edge enforcement with the versioned `allowSelf` rule using V18. (Implemented; PostgreSQL coverage committed, CI verification pending.)
7. Implement deterministic transaction-scoped advisory locks for relation creation/reactivation across uniqueness, outgoing/incoming cardinality and acyclic graph domains. (Implemented; concurrent PostgreSQL coverage committed, CI verification pending.)
8. Replace direct wall-clock reads with injected Clock and captured operation time. (Implemented; controllable-clock PostgreSQL test committed, CI verification pending.)
9. Add the measured action lookup index, based on the final Auth query shape.
10. Add trusted actor derivation from AuthenticatedContext, source/declarer ownership checks, and audit provenance. V19 audit ledger and insert-only repository are implemented; successful relation mutations append audit events transactionally.
11. Add per-rule declarerPolicy in relation contract v2; V20 migrates all existing v1 rules to PLATFORM_ONLY. New source-owner declarations require an explicit SOURCE_OWNER rule. The generic unauthenticated relation controller is removed; external mutation must be exposed only through Gate/Auth. Denied-attempt recording and external actor-aware transition APIs remain.
12. Declare APP.REQUESTS_ACTION, HUMAN AUTH.MEMBER_OF, and AUTH_ROLE AUTH.GRANTS_ACTION through V21; V22 adds APP.GRANTS_ACTION and removes mandatory App request linkage from role grants. (Implemented; PostgreSQL migration coverage committed, CI verification pending.)
13. Add the separate platform-authorized mutation path for privileged relations such as AUTH_ROLE grants; it must check platform authorization, not merely trust an internal caller-supplied Node ID.
14. Migrate transitional role data only after relation and audit semantics are proven.
15. Implement Auth evaluator and App Manifest request/approval lifecycle against this contract.

## Consequences

NodeType remains the owner of outgoing relationship policy; relation rows remain edges, not Nodes; App intent and platform approval remain distinct. V14/V15 and the relation-rule/runtime changes implement the initial contract foundations; remaining runtime work and verification are tracked in `docs/IMPLEMENTATION_STATUS.md`.


## V24 membership conversion details (2026-12-10)

V24 converts only `ROLE_MEMBERSHIP` staged rows to `AUTH.MEMBER_OF` edges. The original legacy UUID is reused as the relation UUID; source/target NodeTypes, grantor identity, relation rule, Platform declarer and uniqueness are checked before insertion. Legacy status, validity, revision and timestamps are retained, with the complete original row retained in the migration ledger for fields (such as `revoked_at`) not represented by the relation schema. The relation insert, migration audit event and ledger state transition run in the same Flyway transaction. V24 refreshes missing V23 snapshots and aborts if a staged row changed in the interim.

The application membership path now uses `AuthRoleRelationStore`; creation and revocation record a HUMAN actor separately from the Platform declarer. Role-to-action permission migration is intentionally not included: legacy action identifiers must resolve through Gate to a concrete target Node, and V13 has no approved scope. No unrestricted scope may be inferred.
