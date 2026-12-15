# ADR-0008: Framework Authorization Boundary v1

- Status: Accepted
- Date: 2026-12-10
- Supersedes: ADR-0007
- Scope: Node action capability grants, App capability approval, HUMAN role authorization, Gate invocation

## Context

The Framework needs to answer a narrow security question at its invocation boundary: may this authenticated App/Service and, where required, this HUMAN principal invoke this exact registered Node action?

The previous ADR-0007 proposed per-action scope modes, JSON Schemas for approved scope, a versioned Scope Evaluator SPI, evaluator lifecycle coupling to Gate, and a separate scope-evaluation pipeline. That design assumes a general resource-scope model that the Framework does not currently own or define. No concrete resource identity, trusted resource-resolution contract, or first use case has been established. Building an evaluator registry now would create a second policy extension system before the basic exact-action authorization path works.

## Decision

### 1. Framework authorization v1 is exact-action capability authorization

A permission identifies the exact pair:
- target Node ID;
- stable action ID declared by that Node's active Manifest.

A role grant is represented by an `AUTH_ROLE` source Node and an `AUTH.GRANTS_ACTION` relation to the action-owning target Node. Relation attributes contain the stable `actionId` and optional approval provenance. The target Node ID is not inferred from the action string.

An App grant is represented separately by an `APP.GRANTS_ACTION` relation from the App Node to the same exact target Node/action. App request intent remains separate from the platform grant. An App request never creates a grant automatically. Each `APP.REQUESTS_ACTION` relation represents one exact action; its uniqueness identity includes `actionId`, allowing one App to request multiple actions on the same target Node without conflating them.

At grant creation and invocation, Auth verifies that:
- the target Node is active;
- Gate has a current registration for the target Node;
- the exact action ID is declared by that Node's active Manifest;
- the action declares Framework authorization as required where a HUMAN role grant is being evaluated;
- the relation is effective (status and validity window).

Unknown, inactive, mismatched, revoked, suspended, or expired grants deny access.

### 2. No generic scope engine in v1

New Framework action grants do not carry `requestedScope` or `approvedScope` in v1. Do not introduce a Scope Evaluator SPI, evaluator registry, evaluator versioning, or per-action scope JSON Schema at this stage.

The Framework grant answers whether a principal may invoke a capability. It does not automatically authorize access to every business record reachable through that capability.

The target Node owns business-data authorization and validates resource ownership, tenant, organization, store, and record boundaries using its own trusted business model. Caller-supplied tenant/store/resource IDs are input, not proof of authority. The Node must establish the relevant ownership and membership from its trusted data and reject unauthorized access before performing the protected operation.

This preserves the boundary:
- Gate resolves and dispatches the registered action.
- Auth verifies identities and evaluates Framework capability grants.
- The target Node enforces its business/resource authorization.

If a future Framework-owned resource requires cross-Node scoped authorization, define that resource identity, trusted context source, policy owner, and concrete use case in a separate ADR. Do not prebuild a generic policy engine based on hypothetical requirements.

### 3. Invocation authorization conditions

For an App/Service invocation, Auth requires an active platform-approved grant for the exact App-to-Node/action pair.

Where the action requires HUMAN authentication and authorization, Auth authenticates the SERVICE/App caller and HUMAN principal independently and additionally requires:
- a valid HUMAN identity/session;
- at least one effective HUMAN-to-AUTH_ROLE membership;
- an effective AUTH_ROLE-to-target-Node/action grant.

The App grant and HUMAN role grant are independent. Neither substitutes for the other. A missing required principal or grant denies invocation. The invocation context must preserve both principals as distinct identities; it must not collapse them into one actor. Relation mutations still select one explicit actor kind per operation, so a composite invocation context cannot be passed through a relation actor resolver as though it were a single HUMAN or SERVICE actor.

For an action that does not require HUMAN authorization, Auth does not invent a HUMAN role requirement. App capability approval remains independently enforced according to the App invocation contract.

#### 3.1 Dual-principal invocation credential contract

The Gate transport carries the SERVICE/App bearer credential in `Authorization` and a direct HUMAN bearer credential in `X-Human-Authorization`. Delegated HUMAN assertions use the separate `X-Delegated-Human-Authorization` header and the one-time Gate-bound contract in ADR-0020. Neither credential belongs in the business JSON body. Each principal is validated independently; supplying credentials for principals the Manifest does not require is rejected.

The resulting `AuthenticatedContext` retains `clientId` and `serviceNodeId` from SERVICE authentication and `humanNodeId` from HUMAN authentication. SERVICE attributes remain available to service-side routing (including App and instance identity); HUMAN token attributes are namespaced under `human.`. No identity is inferred from the other credential.

This implements the transport and identity-envelope foundation. The exact-action evaluator is implemented in `FrameworkActionAuthorization` and invoked by `RelationBasedInvocationSecurity`. HUMAN membership/role grants and App request/grant provenance are checked independently; dual-principal actions must pass both. Relation mutations still select one explicit actor kind per operation, so a composite invocation context cannot be passed through a relation actor resolver as though it were a single HUMAN or SERVICE actor.

## 4. Manifest contract

The existing Node Manifest v1 already declares:
- action identifier;
- exposure;
- client authentication requirement;
- HUMAN authentication requirement;
- Framework authorization requirement;
- input and output schemas.

That is sufficient for exact-action capability authorization v1. Do not bump the Manifest version solely to add unused scope metadata.

Gate registration remains the single publication boundary for the Node action declaration and Auth policy projection. The Auth runtime reads the same registered action identity and must not maintain a second independently editable action catalog.

### 5. Relation metadata and migration

Retain `requestedScope` and `approvedScope` only as optional legacy/request metadata fields during the transition; Auth must never read them as effective permission scope. New v1 App requests and grants omit these fields. The relation-rule schemas must no longer require them, so action-level grant creation does not need to invent `{}` values. Keep `requestRelationId` on App grants as the required link to the reviewed request; on HUMAN role grants it is optional provenance only and is not proof of authorization.

A forward-only migration updates the system NodeType relation contracts to make the scope metadata optional while preserving any existing JSON values. It must validate that any present legacy value is an object and must not rewrite or discard existing relation attributes. A later removal, if ever needed, requires a separate data review and migration.

V13 role-permission rows still require exact Gate action resolution and grantor preservation. Because they have no target Node ID, conversion must resolve the current Gate registration. Their migration must not invent resource scopes. Unresolvable or inactive actions remain staged for explicit disposition.

### 6. Grant administration

Grant creation/revocation is a privileged Auth operation. A HUMAN identity alone is not sufficient. The caller must be authorized for the corresponding administration action, or the operation must be performed through a narrowly defined trusted bootstrap/administrative path.

Package-private visibility, a caller-supplied Platform Node ID, or possession of an App request relation does not prove administrative authority.

The platform provisions one reserved `Platform Administrator` AUTH_ROLE Node with a stable platform-owned identity. Every role-management mutation requires the caller to be an active HUMAN with an effective `AUTH.MEMBER_OF` relation to that reserved role. A HUMAN identity alone is insufficient.

Initial administrator enrollment is an explicit operator-controlled bootstrap setting, `framework.auth.bootstrap-administrator-human-node-id`, which must identify an already active HUMAN Node. Bootstrap creates the ordinary HUMAN-to-role relation through the actor-aware relation service and records the HUMAN as actor and Platform as declarer. The setting is intended for first enrollment and should be removed after initialization. Bootstrap never recreates or reactivates membership when any relation history already exists; revocation therefore remains effective across restarts. If no initial administrator is configured, role administration remains closed. The reserved role Node cannot be archived through the ordinary Node lifecycle API.

Grant meaning is immutable after creation. To change a target action or grant semantics, revoke the old relation and create a newly reviewed grant. Lifecycle validity changes remain separately revisioned and audited.

## Authorization decision audit

V27 adds `fw_authz_decision_event`, separate from relation-mutation audit. The evaluator records ALLOW/DENY, exact target Node/action, principal Node IDs, client ID, a stable reason code, and evaluation time before dispatch. If writing the decision event fails, invocation fails closed and the handler is not called. V1 does not persist bearer credentials, token IDs, request bodies, or arbitrary caller attributes. This is application-level append-only behavior, not tamper-proof against privileged database operators. Authentication failures that occur before the evaluator, request correlation IDs, and retention/export policy are outside this first version.

## Legacy role permission migration

V13 role permission rows store an action identifier but no target Node ID. SQL startup migrations cannot infer the target: the authoritative mapping exists only in the active Gate registration. Therefore migration is an explicit post-registration operation, not an ApplicationRunner.

The migration service resolves each action through the current GateRegistry RegisteredEntry, rechecks that registration inside the transaction, and imports the exact registered Node ID. It requires both HUMAN authentication and Framework authorization, preserves the legacy relation ID, role, status, validity, revision, timestamps and grantor provenance, and updates the staging ledger atomically. An action not currently registered remains PENDING with a diagnostic. A registered action with incompatible security requirements is REJECTED for operator review. No action string is mapped by guesswork.

## Implementation sequence

1. Add a forward migration that makes legacy scope metadata optional and explicitly non-authoritative, preserving existing values and validating their shape. (V25 implemented; PostgreSQL verification pending.)
2. Implement relation-backed AUTH_ROLE action grant create/read/revoke using the exact Gate target Node ID and action ID. (Implemented in AuthRoleService/NodeRelationService; V26 adds action-aware relation identity. PostgreSQL/CI verification pending.)
3. Implement App request/review/grant lifecycle with request and grant kept distinct. (V28 makes request identity action-specific; V29 adds a one-time review decision record; AppAuthorizationService now validates the current Gate Manifest, requires a Platform Administrator HUMAN, and creates an APP.GRANTS_ACTION relation atomically with APPROVED. REJECTED records do not create grants. Protected Gate management entry and request-submission API remain outstanding.)
4. Define the dual-principal invocation credential envelope for actions requiring both App/Service and HUMAN authentication.
5. Implement Auth invocation evaluation using effective HUMAN membership, role grants, App grants, active Nodes, and current Gate registration. (Exact relation-backed evaluator implemented.)
6. Wire the evaluator into Gate's existing invocation security boundary; keep all checks fail-closed. (Implemented through RelationBasedInvocationSecurity.)
7. Add PostgreSQL integration tests for App-only, HUMAN-required, dual-principal, missing/expired/revoked grant, exact target Node/action matching, archive/unregister, and administrative grant controls. (HUMAN membership/grant and App request/grant linkage with revocation are covered; dual-principal end-to-end and exact validity-boundary PostgreSQL coverage are complete. Archive/unregister and administration coverage remain.)
8. Record every completed authorization decision before dispatch; audit persistence failure must deny invocation. (V27 event table and evaluator integration implemented; PostgreSQL assertions cover ALLOW/DENY counts and reason codes.)
9. Only after this baseline works, evaluate whether a concrete Framework-owned resource requires a separate scoped authorization design.

## App request review lifecycle (2026-12-10)

V29 adds `fw_app_action_request_review`, a one-decision-per-request record. The decision is either APPROVED or REJECTED; an APPROVED decision must reference its resulting `APP.GRANTS_ACTION` relation, while a REJECTED decision cannot reference a grant. A rejected request is closed through the normal terminal relation lifecycle transition so the App can submit a new request for the same action later. The separate review record preserves the semantic decision as REJECTED, and the relation-mutation audit records the HUMAN administrator who closed it. REVOKED alone is never interpreted as the review decision.

`AppAuthorizationService` locks the request relation before review, requires an active HUMAN with effective membership in the reserved Platform Administrator role, verifies that the request is active/effective, checks its Manifest version against Gate, and resolves the exact action to the same target Node. It only approves actions whose Manifest requires client authentication and Framework authorization. Approval creates the platform-declared grant linked to the exact request and inserts the review decision in the same transaction. Rejection closes the request relation with an actor-attributed lifecycle audit and inserts only the REJECTED decision; it creates no grant. The closed request no longer occupies the live uniqueness key, so the App can submit a fresh request for the same action. The shared PlatformAdministratorGuard is also used by AuthRoleService so both privileged authorization-management services enforce the same administrator boundary.

The review record is application-level append-only: the service exposes insert/read, not update/delete. This is not protection against privileged database operators. Revocation is restricted to grants referenced by an APPROVED review record. It revokes the grant and closes its originating request in one transaction, with HUMAN actor audit events for both relations; this frees the App/target/action identity for a later fresh request. The service remains internal; no unprotected HTTP endpoint or management Gate action is added. A protected administrative Node entry and an App request submission entry are still required before exposing this workflow to external callers.

## Consequences

- The first complete authorization path is ordinary capability-based RBAC, not a generic policy engine.
- Node Manifest v1 remains sufficient for this stage.
- The Framework does not duplicate App business RBAC or resource ownership rules.
- Scope semantics are deferred, not guessed or silently treated as global.
- The App and HUMAN authorization dimensions remain independent and auditable.


## Runtime evaluation implementation note (2026-12-10)

The exact-action evaluator now runs after token authentication and before handler dispatch. HUMAN membership and role action grants are joined as separate effective relations, with active HUMAN/role/target Nodes and platform declarer checks. SERVICE/App authorization resolves the App Node from the authenticated service-token attributes and requires an active App grant linked by `requestRelationId` to a matching active App request. Both queries enforce relation lifecycle validity at the injected Framework clock.

Dual-principal Manifest entries require both query paths to succeed. The evaluator does not infer a principal from the other principal's token, and does not interpret legacy requestedScope/approvedScope metadata. If no principal is required while Framework authorization is REQUIRED, the request is denied. The target Node remains responsible for business-resource authorization.

Remaining work: audit retention/export. The first-administrator enrollment runbook and one-shot operator provisioning path are documented in `docs/runbooks/FIRST_PLATFORM_ADMINISTRATOR.md`. App authorization intentionally remains deny-by-default until a platform-approved App grant is present.

### Authorization audit retention and export boundary

The Framework currently has no automatic retention expiry, purge scheduler, or application-level delete operation for `fw_authz_decision_event`. No retention duration is assumed. Authorization decisions must not be deleted merely to control table growth; any future retention period requires an explicit operational/legal policy, ownership, and approved disposal process before implementation.

The current repository also has no supported application query/export interface for authorization decision events. The table and indexes support direct database inspection, but that is not a user-facing audit export contract. Do not add a generic audit API or background export job without a concrete operator workflow and an authorization model for who may inspect which principals/actions.

The event table is append-only by application convention: the evaluator only inserts events and there is no application update/delete path. This is not database-enforced immutability and does not protect against a database owner or privileged operator. No claim of tamper-proof/WORM storage is made. A future integrity requirement must define the threat model and operational control (for example, independently controlled archival storage) before adding hash chains or external replication.

Correlation is available for requests that reach Gate invocation and produce an evaluator decision. Authentication failures before evaluation and requests rejected before the controller method are outside this event stream. Relation mutation audit remains a separate record type and must not be conflated with authorization decision audit.


## Framework Auth Gate Node implementation (2026-12-11)

The Framework provisions a reserved `SYS/AUTH` Node as the owner of Auth administration entries. It is a Framework core Node, not a Plugin and not the Platform Root. Its lifecycle is protected from ordinary Node update, deletion, and archive operations.

The Auth Manifest exposes four narrow actions:
- `auth.app-action-request.submit`: SERVICE required; no HUMAN principal and no Framework authorization requirement. The App identity and declarer are derived from the authenticated SERVICE context. The handler accepts only action ID and Manifest version; it creates an App-owned request relation after checking the current Gate declaration.
- `auth.app-action-request.review`: HUMAN required and Framework authorization required.
- `auth.app-action-grant.revoke`: HUMAN required and Framework authorization required.
- `auth.app-action-request.get-review`: HUMAN required and Framework authorization required.

The reserved Platform Administrator role receives explicit, platform-declared exact-action grants for the three administrative actions. The Gate evaluator authorizes the action before the handler runs; the handler additionally checks effective membership in the reserved administrator role. The grants are provisioned idempotently after Gate registration. Reserved administrator grants cannot be updated, suspended, or revoked through ordinary relation lifecycle operations; existing non-active grant history causes startup to fail rather than silently restoring the privilege. No generic relation endpoint is restored, and the existing AppAuthorizationService remains the single review lifecycle implementation.


## Auth role administration Gate entries (2026-12-11)

The same `SYS/AUTH` Node also exposes the existing AuthRoleService operations through seven exact actions: `auth.role.create`, `auth.role.membership.assign`, `auth.role.action.grant`, `auth.role.membership.revoke`, `auth.role.action.revoke`, `auth.role.membership.get`, and `auth.role.action.get`. Every action requires HUMAN authentication and Framework authorization. The reserved Platform Administrator role receives explicit exact-action grants for all seven. Read operations also require the administrator guard inside AuthRoleService; they are not exposed as unguarded repository lookups.

The role actions delegate to AuthRoleService and AuthRoleRelationStore. They do not expose generic NodeRelation CRUD, do not accept caller-supplied declarer identities, and preserve the separation between HUMAN role grants and App capability grants.


## First Platform Administrator provisioning (2026-12-11)

A one-shot, operator-enabled startup provisioner now creates a HUMAN identity and PASSWORD credential through the existing HumanIdentityService, then creates the platform-managed membership in the reserved Platform Administrator role. The three writes participate in one transaction. It is not a public registration endpoint and is disabled unless `FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED=true`.

The operator must remove the temporary environment variables immediately after the successful startup. The provisioner is intentionally non-idempotent: leaving it enabled causes a duplicate-identifier failure on a later startup rather than selecting or creating another privileged identity. The existing `framework.auth.bootstrap-administrator-human-node-id` remains an enrollment path for an already-created HUMAN Node; it does not create credentials. See `docs/runbooks/FIRST_PLATFORM_ADMINISTRATOR.md` for the exact operation and verification steps.


## Dual-principal Gate integration coverage (2026-12-11)

The PostgreSQL-backed `HumanGateIntegrationTest` exercises the real HUMAN and SERVICE login endpoints and `POST /gate/invoke` with a Manifest requiring both principals and Framework authorization. It proves that valid tokens without either principal's exact grant are denied, both grants together allow dispatch, either missing token is rejected, and revoking the App grant denies the same invocation. The companion HUMAN authorization test proves that revoking the HUMAN role grant also denies invocation. Expiry-boundary cases remain separate follow-up coverage.


## Authorization validity-boundary PostgreSQL coverage (2026-12-11)

`NodeCrudPostgresTest.frameworkAuthorizationHonorsExactValidityBoundariesForHumanAndAppGrants` exercises the production `FrameworkActionAuthorization` evaluator against PostgreSQL with the injected Framework clock. It independently proves for HUMAN role grants and App grants that an invocation is denied before `validFrom`, allowed exactly at `validFrom`, and denied exactly at `validUntil`. The test supplies a complete authenticated SERVICE context, including App and App Instance identity; no production validation was weakened to accommodate the test.

CI on commit `adbbbef` completed successfully: 222 tests, zero failures/errors/skips, Maven BUILD SUCCESS.


## Gate invocation correlation ID (2026-12-11)

The HTTP Gate controller generates a server-side UUID for each invocation that reaches the controller and returns it in the `X-Correlation-ID` response header. The value is carried in the internal `InvocationRequest`, passed by `RelationBasedInvocationSecurity` to `FrameworkActionAuthorization`, and persisted as `correlation_id` on the corresponding `fw_authz_decision_event` row by V30. Client-supplied correlation headers are not trusted or reused.

The PostgreSQL-backed dual-principal Gate integration test verifies that the response header contains a UUID and that the ALLOW authorization event for the same target Node/action stores that exact UUID. Gate controller unit coverage verifies propagation into the invocation envelope. The correlation ID is for request-to-audit traceability; it is not an identity credential or authorization input. Requests rejected before the controller method is entered, and authentication failures that occur before the authorization evaluator, are not represented as authorization-decision events in this version.


## Authorization decision denial correlation coverage (2026-12-11)

The PostgreSQL-backed dual-principal Gate integration test now verifies denied decision events for three distinct cases: missing HUMAN role action grant, missing App action grant, and revoked App action grant. Each assertion obtains the server-generated `X-Correlation-ID` from that denied HTTP response and verifies exactly one matching DENY event for the same target Node/action, HUMAN identity, App identity, and expected reason code. This complements the existing ALLOW correlation assertion. The application does not trust a caller-provided correlation ID.

The audit stream remains deliberately limited to authorization decisions made by the evaluator. It is not a complete authentication/security event log. Retention and export are still policy and operations work, not implemented product capabilities.
