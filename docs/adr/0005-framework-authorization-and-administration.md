# ADR-0005: Framework Authorization and Platform Administration

- Status: Accepted for version 1
- Date: 2026-12-09

## Context

Framework already authenticates HUMAN and SERVICE identities and routes declared Node entries through Gate. Node manifests distinguish authentication requirements from an authorization requirement, but the authorization requirement has no policy evaluator yet. Plugin service grants are a separate capability boundary and must not be conflated with HUMAN permissions.

Platform administration must be protected by the same Auth path as every other Node entry. Controllers must not contain role checks, and a HUMAN identity must not become an administrator merely because it can authenticate.

## Decision

### 1. Permission ownership

1. A Node owns its own permission surface. Its declared action identifier is the permission identifier; the Node decides which entries require authorization in its manifest.
2. `authorization=NOT_REQUIRED` means no HUMAN permission decision is requested by that entry. It does not bypass any required client or HUMAN authentication.
3. `authorization=REQUIRED` means Auth must evaluate whether the authenticated HUMAN principal has an active grant for the exact action. Missing subject, missing policy data, unknown action, or unavailable authorization state fails closed.
4. Gate remains responsible only for locating and dispatching an existing entry. Auth owns authentication and authorization decisions.
5. Authorization is not inferred from Node type, URL, controller, client ID, or a user-supplied attribute.

### 2. Role-based assignment model

Version 1 uses RBAC as the policy administration mechanism:

- A role is a first-class platform Node, not a Java enum or hardcoded application constant.
- A HUMAN identity can be assigned one or more roles through durable, revisioned membership records.
- A role can be granted exact action identifiers through durable, revisioned permission records.
- Authorization is allowed when at least one active role membership grants the exact action to the HUMAN identity.
- Revoked/expired membership or permission grants are ignored immediately by subsequent authorization checks.
- SERVICE identity authentication does not imply HUMAN role membership. Service-to-service permissions remain a separate policy scope and are not implicitly granted by HUMAN roles.

The initial schema uses dedicated Auth tables for membership and permission grants while referencing Node UUIDs. It does not introduce database foreign keys or triggers; integrity and lifecycle checks remain in application services and tests.

### 3. Platform administration

1. Administrative operations are ordinary INTERNAL/EXTERNAL Node entries with `authorization=REQUIRED`.
2. The Auth Node owns role membership and role-permission management operations. The Plugin management Node owns plugin install/disable/uninstall and plugin-service grant operations.
3. No controller or service method is an authorization bypass. Management services are called only after Gate/Auth has established the required principal and permission.
4. The first platform administrator must be provisioned through an explicit, operator-controlled bootstrap procedure. There is no default username, password, or automatic promotion of the first HUMAN account.
5. Bootstrap is one-time, auditable, concurrency-safe, and disabled after successful completion. Recovery must require an explicit operator procedure, not an unauthenticated API.

### 4. Evaluation semantics

- The authorization evaluator receives the authenticated HUMAN identity UUID and the exact registered action identifier from Gate's immutable registration snapshot.
- It queries current durable membership and permission state; decisions are not trusted from JWT claims or caller-provided attributes.
- Revocation takes effect on the next invocation.
- Authorization evaluation is deny-by-default. The evaluator does not support wildcard grants in v1.
- The permission grant must refer to a currently registered action; retirement/removal of an action makes it non-authorizable.
- Grant and revoke operations use expected revisions and explicit lifecycle transitions.

### 5. Separation from plugin service grants

Plugin service grants authorize a plugin package to resolve a Framework API service. They do not authorize a HUMAN to invoke a Node action. These are separate subjects, resources, and policy paths and must remain separate in schema, services, and tests.

## Implementation plan

1. Implement durable role membership and role-permission grant records, plus application-level lifecycle validation.
2. Implement Auth-owned role and grant services with optimistic concurrency and immediate revocation.
3. Implement the authorization evaluator and wire it into the existing invocation security pipeline. Until then, entries requiring authorization continue to be rejected.
4. Declare Auth and Plugin management Node entries for administrative operations; protect them through the evaluator.
5. Implement explicit one-time operator bootstrap for the first platform administrator.
6. Add PostgreSQL integration tests for allow/deny, multiple roles, exact-action matching, revocation, stale revisions, missing/archived Nodes, and bootstrap concurrency.

## Consequences

- Authentication alone never grants platform administration.
- Nodes own their permission surface; Auth owns policy evaluation.
- No default admin account or implicit privilege escalation exists.
- The first administrator setup is an explicit deployment operation.
- Plugin service authorization remains independent of HUMAN RBAC.
