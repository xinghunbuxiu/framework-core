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

### 5. No annotation processor in the accepted design

The experimental `FrameworkRoleDefinition` annotation and `framework-processor` module are removed. They added build complexity but did not provide App registration, complete manifest validation, role Node lifecycle, safe reconciliation, or authorization evaluation.

Do not reintroduce compile-time annotation processing as a parallel source of truth. If a typed Java API is later useful, it must serialize into the same versioned Manifest contract and pass the same scanner/validator; it must not define separate registration semantics.

### 6. Migration discipline

The existing V13 migration created dedicated role membership and permission tables. Applied Flyway migrations are immutable and must not be edited or deleted. Those tables are transitional implementation only. A forward-only migration must move the required data to `fw_node_relation`, preserve identifiers, status, validity, revision and grantor attribution, verify row counts and uniqueness, and only then retire the old tables in a later safe migration.

Before writing that migration, specify the relation metadata schema, relation type rules, grantor representation, lifecycle behavior, and rollback/backup procedure. No data migration is included in this ADR change.

## Implementation order

1. Audit relation rules and generic relation service constraints against the authorization relationship requirements.
2. Define and version relation rules and the relation attributes schema; add a forward migration for validated attributes and action lookup indexing.
3. Define the App Manifest schema and registration/review lifecycle.
4. Implement forward-only V13-to-relation migration with PostgreSQL integration tests.
5. Replace transitional AuthRoleService persistence with relation-backed services; establish trusted authenticated actor context and enforce administrative authorization.
6. Implement the Auth evaluator and wire it into the Gate invocation pipeline.
7. Implement App suspension/revocation effects and audit history.
8. Add tests for App-only calls, HUMAN-only authorization, combined checks, scope isolation, revocation, expiry, archive, concurrency, and fail-closed behavior.

## Consequences

- One relation model is used to locate and manage Node-to-Node relationships.
- App declarations cannot self-grant permissions.
- App capability grants and HUMAN role permissions remain separate authorization dimensions.
- Gate and Auth responsibilities remain narrow and testable.
- The annotation processor is no longer part of the build or architecture.
- Existing V13 data is preserved until a tested forward migration is delivered.
