# ADR-0007: Action Authorization Scope Contract

- Status: Superseded by ADR-0008
- Superseded date: 2026-12-10
- Date: 2026-12-10
- Scope: Node Manifest, Gate registration, Auth role grants, App grants, invocation-time authorization

## Context

Gate resolves an action to a concrete registered Node and Manifest Entry. The current Entry declares authentication and whether authorization is required, but it does not define the meaning of an authorization scope. Relation metadata already separates App `requestedScope` from platform-approved `approvedScope`, yet an object-shaped JSON value alone is not an authorization policy.

JSON Schema validates structure and value constraints. It does not determine whether a caller may access a tenant, organization, record, or other resource. Treating an empty object as global access, or interpreting a missing legacy scope as unrestricted, would silently widen authority.

## Decision

### 1. Scope policy is part of the action's versioned Node Manifest contract

Every action with `authorization=REQUIRED` must declare exactly one scope mode:

- `GLOBAL`: the action is intentionally global. Its approved scope is the canonical empty object. This is an explicit declaration, never an implicit default.
- `SCOPED`: the action declares a JSON Schema for approved scope and a stable scope-evaluator identifier. The schema validates the stored grant; the evaluator defines the authorization semantics.

An action with `authorization=NOT_REQUIRED` does not accept role grants. Auth must reject a grant targeting such an action.

The Manifest version must be advanced when this contract is introduced. Do not silently reinterpret existing version-1 manifests or use nullable fields as a compatibility fallback. Gate must validate the complete contract before publishing the action.

### 2. Schema validation and authorization evaluation are separate

For `GLOBAL`, Auth accepts only the canonical empty object and grants the declared global action.

For `SCOPED`, Auth validates `approvedScope` against the action's declared schema and invokes the registered evaluator. The evaluator receives:
- the immutable approved scope from the grant relation;
- the authenticated HUMAN identity and its effective role context;
- the trusted invocation context, including the exact registered action and target Node identity.

The evaluator returns an explicit allow/deny decision. Missing evaluator registration, evaluator failure, malformed scope, unsupported policy version, or missing trusted invocation context is a denial. There is no generic fallback evaluator.

The evaluator must not treat arbitrary caller-supplied fields as trusted identity or tenancy context. Any resource/tenant selector used for the decision must be extracted and validated by the action's trusted contract. Business input validation remains the target Node's responsibility; authorization evaluation must happen before handler execution.

### 3. Evaluator ownership and registration

Scope evaluators are trusted Framework/plugin contributions, registered with the same lifecycle as their Node action. They are not executable expressions stored in JSON, SQL, or App-supplied Manifest data.

Each evaluator has a stable identifier and an explicit implementation version. Gate publication is atomic: an action cannot become visible unless its declared evaluator is available and its schema is valid. Unregistering or archiving a Node removes its action and evaluator contribution from the active runtime snapshot. In-flight invocation leases must drain according to the existing Gate lifecycle contract.

The evaluator API is narrow and side-effect-free. It must not perform business mutations, issue grants, or call the target handler. Grant administration and audit remain Auth responsibilities.

### 4. Grant identity and relation metadata

A HUMAN role grant is the tuple:
- source: AUTH_ROLE Node;
- relation type: `AUTH.GRANTS_ACTION`;
- target: exact action-owning Node ID from Gate's registered entry;
- attributes: exact `actionId`, validated `approvedScope`, and optional provenance such as `requestRelationId`.

The action identifier alone is not a globally unique target. Auth must verify that the target Node's active Manifest declares that exact action ID at grant creation and again at invocation.

App approval remains a separate relation and authorization dimension. App `requestedScope` is untrusted requested intent; App `approvedScope` is platform-reviewed effective scope. A HUMAN role grant never substitutes for an App grant, and vice versa.

### 5. Grant mutation and immutability

Creating or changing a grant is a platform-authorized administrative operation. An authenticated HUMAN actor is necessary but not sufficient: the actor must also pass the administrative authorization policy for the grant-management action. Internal package visibility is not itself an authorization proof.

Grant meaning is immutable after creation. To change action target or scope, revoke the old relation and create a newly reviewed relation. Validity changes remain separate revisioned operations and cannot widen the approved scope.

### 6. Legacy V13 permission rows

V13 stores an action string but no approved scope and no target Node ID. Migration must:
1. resolve the action against a currently registered Gate entry;
2. verify the target Node's Manifest still declares the exact action and requires authorization;
3. apply an explicit reviewed legacy policy for the scope;
4. preserve the original permission ID and grantor provenance;
5. reject and stage unresolved, ambiguous, inactive, or policy-incompatible rows for manual disposition.

No automatic `{}`, global, or unrestricted scope is inferred. If the legacy policy cannot safely determine a scope, the row remains pending/rejected and is not effective.

## Consequences

- Manifest validation, Gate publication, Auth grant management, and invocation evaluation share one explicit action contract.
- Global access is possible only when the action owner explicitly declares it.
- Scoped authorization requires both structural validation and a trusted semantic evaluator.
- Existing v1 manifests and V13 permissions cannot be silently upgraded into broader authority.
- The next implementation sequence is: version the Manifest contract; register and validate scope evaluators; implement relation-backed grant administration; implement invocation-time evaluation; then migrate only legacy permissions covered by a reviewed policy.
