# Framework Core Architecture Baseline

Status: accepted baseline, 2026-12-07
Repository: xinghunbuxiu/framework-core
Development branch: main only

## 1. Purpose and boundaries

Framework Core is a lightweight platform foundation used by independently developed Apps. It provides Node identity and structure, capability/entry registration, a single Gate dispatch path, and framework-level authentication/authorization. It does not own an App's business workflows or business RBAC.

Technology baseline:
- Java 17
- Spring Boot 3.3.5
- PostgreSQL 16
- Flyway
- jOOQ
- Testcontainers for PostgreSQL integration tests

Do not introduce a second persistence framework, database triggers/functions, or parallel legacy module architecture.

## 2. Node model

A Node owns its function and business rules. It declares:
- which entries/actions it exposes;
- whether each entry is externally callable or internal-only;
- request and response schemas;
- whether client authentication, human authentication, and framework authorization are required;
- the authorization policy contract and the input attributes needed by that policy.

A Node's declaration does not grant itself permission. Auth evaluates the declared policy using verified identities and trusted context. Node remains responsible for its own business validation and execution.

Node is a logical identity/organization unit, not a deployment unit. Not every runtime step, log, credential, or bearer token is a Node.

Existing Node tables are a starting model, not a fixed table-count constraint. Add dedicated tables when a domain has independent identity, lifecycle, query, consistency, or security requirements. Do not put secrets, passwords, or bearer tokens in Node attributes.

## 3. Node Manifest and registration

Node Manifest is the versioned declaration contract shared by Node registration, Gate, and Auth. It describes Node identity/type, entries/actions, input/output schemas, exposure, authentication requirements, and authorization requirements.

Registration is validated before publication:
1. Validate manifest structure and schema versions.
2. Verify the registering Node is eligible to register the declaration.
3. Reject duplicate/conflicting entry identifiers.
4. Build the Gate entry index.
5. Register authorization declarations with Auth.
6. Publish the registration atomically; on failure, do not expose a partial registration.

The initial runtime indexes may be in-memory. Persistence is added only when restart recovery, administrative management, or cross-instance consistency requires it. Runtime registration must not create a new database table by default.

Annotation-based declarations and explicit manifest files are both allowed, but both compile to the same manifest model.

## 4. Gate

Gate is deliberately narrow:
- accept the common invocation envelope;
- look up whether the entry/action is registered and resolve its target Node handler;
- reject unknown or unavailable entries;
- dispatch through the fixed Framework invocation path.

Gate does not validate Client Secret, user credentials, business permissions, or App business rules. It does not run a workflow engine and does not let clients choose arbitrary Node handlers.

## 5. Auth Node

Auth is the single Framework security entry and service. It handles:
- App Client authentication (Client ID/Secret);
- Service/MCP caller authentication and delegated identity context;
- Human authentication (first login and subsequent token validation);
- Framework-level capability authorization;
- token issuance, refresh, rotation, revocation, and validation;
- integration with Host-managed developer/platform-administrator identity and permissions.

Identity domains remain distinct:
- APP Client ID/Secret is a Credential used to authenticate an APP caller; it is not an identity principal.
- SERVICE Identity is the machine/service principal. A successful Client Credential authentication establishes the bound SERVICE Identity.
- HUMAN identifies a person.
- PLATFORM OPERATOR identifies a Host-managed developer or administrator.

Successful Client authentication does not imply Human authentication. Human login must first authenticate the calling Client, then validate the human's login credential. The resulting context records both principals where applicable.

Auth does not own an App's business RBAC. An App remains responsible for its own users' business roles and business data scope. Host remains responsible for developer/platform-administrator management permissions; Core integrates with Host rather than silently creating a competing Host RBAC system.

## 6. Invocation pipeline

For an externally callable entry:

1. An APP caller exchanges its Client ID/Secret at `POST /auth/service/token` for a short-lived SERVICE access token.
2. The caller submits the common invocation envelope with the SERVICE Bearer token.
3. Gate checks that the entry exists and resolves its registered target.
4. Auth validates the token signature and checks the current Credential, APP, Instance, SERVICE Identity, revisions, and SYS relation chain online.
5. If the manifest requires Human authentication, Auth validates the human credential/token.
6. If the manifest requires Framework authorization, Auth evaluates the declared policy using verified principals and trusted context.
7. Framework dispatches to the target Node.
8. Node executes its own business logic and returns its declared output.
9. The runtime records trace/correlation information without turning each execution step into a Node.

Login is a special entry in the same pipeline: Client authentication is required; a pre-existing Human access token is not required. Auth then validates the submitted Human login credential and issues the Human token pair.

Unregistered entries are denied by default. A client-supplied Node ID, user ID, tenant ID, merchant ID, or 'authorized=true' is never trusted as proof of identity or authorization.

## 7. Token and credential principles

- Client Secret, Human password, Access Token, and Refresh Token are never stored in plaintext.
- Client credential is separate from Node attributes and is bound to its application instance and Service identity.
- Human identity and login credentials are separate from Node attributes.
- Human sessions use short-lived Access Tokens and rotating Refresh Tokens.
- Refresh-token reuse/replay revokes the affected token family.
- Service credentials and Human refresh sessions have separate lifecycles.
- SERVICE access tokens are HS256 JWTs with a five-minute lifetime. The signing key is supplied by `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET` and must be at least 32 bytes; there is no production default key.
- SERVICE token claims include SERVICE Identity (`sub`), APP (`app`), APP Instance (`iid`), Credential (`cid`), all relevant revisions, issuer, token-use, issue/expiry times, and a unique token ID.
- Every SERVICE token validation checks the persisted Credential state/revision and revalidates the current APP / Instance / SERVICE Identity relation chain. Suspension, rotation, revocation, expiry, node revision changes, or relation invalidation therefore invalidate existing tokens immediately.
- Token claims identify the principal(s); authorization is evaluated against current status/policy, not inferred solely from caller-supplied fields.

## 8. Data-model policy

The current four Node tables (fw_node, fw_node_type, fw_node_attr, fw_node_relation) remain the Node foundation. The existing planned Client credential table remains a separate Auth-domain table, not a Node table.

The total number of tables is not frozen. Before adding a table, document:
- the domain responsibility and lifecycle it owns;
- why the data cannot safely live in an existing table or runtime index;
- uniqueness, revocation, expiry, concurrency, and query requirements;
- migration and integration-test coverage.

Do not create a single generic credential table that mixes Client, Service, Human, and Host identities merely to reduce table count.

## 9. Login vertical-slice acceptance

Login is complete only when automated integration tests demonstrate:
1. a registered Login entry is discovered by Gate;
2. an unknown entry is rejected;
3. missing/invalid Client credentials are rejected before Human credential validation;
4. valid Client credentials can invoke Login without an existing Human token;
5. invalid, disabled, or unknown Human credentials are rejected without account enumeration;
6. valid Human credentials produce an Access Token and Refresh Token;
7. Access Token can authenticate a protected entry;
8. Refresh Token rotates successfully and the previous token cannot be reused;
9. replaying an old Refresh Token revokes the token family;
10. revoked/expired Client credentials and disabled Human identities are rejected;
11. trace/correlation identifiers survive Gate -> Auth -> target Node;
12. database migrations and the full CI test suite pass.

No feature is considered complete merely because a table, DTO, or controller exists.


## 10. Current implementation boundary

Implemented and covered by PostgreSQL integration tests:
- SERVICE Client Credential creation, authentication, rotation, suspension, resumption, revocation, and expiry.
- SERVICE access-token issuance at `POST /auth/service/token`.
- HS256 signature verification and online validation against current Credential and Node/relation state.
- Gate exposes `POST /gate/invoke`; it reads SERVICE credentials only from the HTTP `Authorization: Bearer` header, never from the business JSON body.\n- Gate routing and Auth policy requirements are held in separate immutable runtime indexes, both projected from the same validated Node Manifest and registered/unregistered together.\n- SERVICE token validation checks active APP, Instance, SERVICE Identity, Owner, Parent, revisions, Credential, and SYS relation chain. Entries requiring unsupported HUMAN authentication or Framework authorization remain denied.

Not yet implemented:
- HUMAN Identity login, Access/Refresh Token lifecycle, refresh replay detection.
- Manifest-to-Auth policy registration as an independent registry.
- A public HTTP Gate invocation endpoint and extraction of the Bearer token from the HTTP Authorization header.
- Full Owner/Parent invariant validation in the APP principal guard.
