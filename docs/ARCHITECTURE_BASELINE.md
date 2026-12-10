# Framework Core Architecture Baseline

Status: accepted baseline, reconciled with implementation on 2026-12-08
Repository: xinghunbuxiu/framework-core
Development branch: main only

## 1. Purpose and boundaries

Framework Core is a platform foundation for independently developed Apps. It owns Node identity and structure, capability declaration, Gate dispatch, Framework authentication, and Framework-level authorization. It does not own an App's business workflows or business RBAC.

Technology baseline:
- Maven reactor modules: framework-api and framework-core
- framework-api is a plain-Java public SPI/contract artifact with no Spring or persistence dependency
- framework-core is the runnable application and depends on framework-api
- Java 17
- Spring Boot 3.3.5
- PostgreSQL 16
- Flyway
- jOOQ
- Testcontainers for PostgreSQL integration tests

Do not introduce another persistence framework, database triggers/functions, or a parallel legacy architecture.

## 2. Node is a logical runtime unit

A Node owns its function and business rules. It declares exposed entries/actions, external or internal exposure, input/output schemas, required caller authentication, and required Framework authorization with its policy contract.

A declaration does not grant permission. Auth evaluates policy using verified identities and trusted context. The Node remains responsible for its own business validation and execution.

A Node is a logical identity/capability unit, not a deployment package. Logs, credentials, tokens, individual execution steps, and plugin artifacts do not become Nodes merely because they are related to a Node.

Node tables are not a fixed table-count constraint. Add a dedicated table only when its domain has independent lifecycle, identity, query, consistency, concurrency, or security requirements. Secrets, passwords, and bearer tokens must not be stored in Node attributes.

## 3. Manifest and registration

Node Manifest is the versioned declaration contract shared by App registration, Node registration, Gate, and Auth. It describes Node identity/type, entries, input/output schemas, exposure, authentication requirements, and the actions the Node exposes.

An App registers its own versioned App Manifest. The App declares which Framework Node actions it intends to call, in the same spirit as an Android application manifest. The declaration is a capability request, not a permission grant. This is a request for review, not a grant. Registration, requested capabilities, platform approval, and effective grants are distinct states.

The App invokes Framework capabilities through its own application flow. At the protected invocation boundary, Gate resolves the declared action and Auth evaluates the verified App/Service caller and, when required, the authenticated HUMAN principal. A missing or revoked grant is denied with a typed authorization error. An App grant never implies that every HUMAN using that App is authorized; a HUMAN role never gives an App permission to call an action.

Registration validates schema/API versions, App ownership, exact action references, duplicate/conflicting identifiers, and scope boundaries before atomic publication. Gate owns entry lookup and dispatch; Auth owns identity verification and authorization decisions. The invocation hot path uses validated in-memory registration indexes and current durable authorization state, not repeated manifest or package scanning.

The initial implementation has only a partial Node Manifest and no complete App Manifest request/review/grant lifecycle. These are design targets, not completed features.

## 4. Plugin boundary and runtime

A Plugin is a versioned delivery unit and may contribute multiple Nodes. Node IDs are runtime identities and are never hardcoded into plugin artifacts. Plugin metadata declares contribution keys, NodeTypes, entries, schemas, authentication, and authorization requirements; the runtime binds these declarations to installed Node records.

The stable framework-api artifact owns NodeManifest, NodeHandler, AuthenticatedContext, and the initial plugin provider SPI. Plugins compile against this API artifact and never against framework-core implementation packages.

The Plugin Scanner is a dedicated discovery component. It reads package metadata, validates package identity, versions, dependencies, and API compatibility, and returns descriptors. It does not instantiate plugin code, register Gate entries, evaluate permissions, or implement business logic. Installation and uninstallation trigger a rescan; the Plugin Runtime Coordinator handles loading, draining, registration, and unloading.

Version 1 targets trusted first-party plugins built and released by the Framework maintainers. Plugins load in-process through an isolated classloader with a shared parent-loaded Framework API. Classloaders isolate dependencies but are not a security sandbox. Untrusted or third-party executable plugins require an out-of-process protocol and are not supported by this version. Scanning happens at startup and lifecycle changes, never on the invocation hot path.

## 5. Gate

Gate has a narrow responsibility: accept the common invocation envelope; resolve a registered entry/action to its target handler; reject unknown, unavailable, or non-external entries at the external boundary; invoke the fixed Framework invocation pipeline.

Gate does not authenticate Client Secrets itself, implement password verification, decide business permissions, or own App business rules. A caller cannot select an arbitrary handler or bypass the registry by supplying a target Node ID.

## 6. Auth

Auth is the Framework security authority. Its responsibilities include App Client credential authentication, SERVICE principal authentication and token validation, HUMAN credential authentication and sessions, Framework capability authorization, credential/token lifecycle, and integration points for Host-managed developer/platform-administrator identity.

Identity domains remain distinct:
- APP Client ID/Secret is a caller credential, not a principal.
- SERVICE is the machine/service principal established by a valid bound Client credential.
- HUMAN identifies a person.
- PLATFORM OPERATOR identifies a Host-managed developer or administrator.

Successful authentication does not imply authorization. Auth owns Framework-level capability authorization. Framework platform roles such as Platform Administrator and Developer are first-class AUTH_ROLE Nodes with their own identity and shared Node lifecycle; the platform role catalog is controlled by reviewed platform configuration, not arbitrary self-service creation. An App owns its business RBAC and business data scope; App business roles do not grant Framework platform capabilities.

Relationships between HUMAN and AUTH_ROLE, and between AUTH_ROLE and the exact Node action it is granted, use the shared fw_node_relation model. The relationship row carries relationship identity, status, validity, revision, and declaring/granting Node reference; relationship-specific metadata identifies the exact action where the target is a Node exposing multiple actions. App capability requests and approved grants are represented distinctly and must never be conflated. Framework authorization v1 grants exact Node/action capabilities; the target Node owns business-data authorization such as organization, store, tenant, and record ownership. A generic scope evaluator is not part of v1. The shared relation model is the source of truth; Auth queries it using indexed source/target/relation dimensions.

## 7. Invocation pipeline

The intended protected invocation pipeline is:
1. The caller obtains the required credential/token from Auth.
2. The caller submits the common invocation envelope.
3. Gate resolves the registered entry and target handler.
4. Auth validates the presented principal(s), credential/session state, revisions, and relevant relations.
5. Auth evaluates the entry's declared Framework authorization policy.
6. Framework dispatches to the target Node only after all required checks pass.
7. The Node executes its own business rules and returns its declared output.

The login endpoint is a special authentication operation: it validates the submitted Human credential and issues a Human token pair. Client authentication before Human login is part of the intended complete flow, but the current HUMAN login integration test does not yet prove the combined Client-plus-Human authentication chain.

Unregistered entries are denied by default. Caller-supplied Node IDs, user IDs, tenant IDs, merchant IDs, role names, or authorization booleans are not proof of identity or permission.

## 8. Credentials and tokens

- Client Secrets, Human passwords, Access Tokens, and Refresh Tokens are never stored in plaintext.
- Human passwords use salted PBKDF2-HMAC-SHA256.
- Human Access Tokens are short-lived; Human Refresh Tokens are opaque, stored as hashes, rotated on use, and bound to a session.
- Reuse of a previously rotated refresh token revokes the associated session/token family.
- SERVICE and HUMAN tokens have separate token-use domains and validators.
- SERVICE JWT signing material is supplied through environment configuration; production must not use a default signing secret.
- Online validation checks current persisted credential, identity, session, revision, and relevant relation state where implemented. A token signature alone is not sufficient authorization.
- Authentication success never implies Framework authorization success.

Exact cryptographic parameters and token claims are defined by the implementation and its tests. Any change requires a security-focused design record and regression tests.

## 9. Data-model policy

The Node foundation currently uses fw_node, fw_node_type, fw_node_attr, and fw_node_relation. Authorization relationships reuse fw_node_relation; do not create parallel membership/grant relationship tables unless a documented lifecycle or consistency requirement proves the shared relation model insufficient.

Auth has separate credential/session/refresh-token tables because those domains have independent security and lifecycle requirements. The total table count is not frozen.

Before adding a table, document the domain responsibility and lifecycle; why the data cannot safely live in an existing table or runtime index; uniqueness, revocation, expiry, concurrency, and query requirements; migration, rollback considerations, and integration-test coverage.

Do not merge distinct identity credential domains into one generic table merely to reduce table count. Do not add a table for a transient in-memory index without a demonstrated persistence requirement.

## 10. Current implementation boundary

Implemented with automated PostgreSQL integration coverage:
- Node, NodeType, attributes, and directed Node relations, including validation, lifecycle constraints, optimistic concurrency, and relation integrity.
- SERVICE Client Credential lifecycle and SERVICE token issuance/online validation.
- HUMAN identity creation, password credential verification, failure lockout, and identity/credential lifecycle operations.
- HUMAN Access Token issuance and online validation against current session, credential, and identity state.
- HUMAN opaque Refresh Token rotation, replay detection, and token-family/session revocation.
- Separate SERVICE and HUMAN token-use validation.
- Node Manifest projection into Gate routing and Auth policy registries.
- Gate invocation authentication and dispatch for the tested HUMAN-authenticated business-entry path.
- Node archival with archive metadata, active-dependent protection, post-commit Gate unregister, and transactional active-Node locking at invocation.

The latest verified integration commit is c91ad589314974ff4bcbc520c482679a458ebdcd; CI run 59 succeeded.

Implemented limitations that remain explicit:
- Framework authorization with real policy evaluation is not implemented. Entries declaring required Framework authorization are denied rather than implicitly allowed.
- Combined SERVICE Client authentication plus HUMAN authentication in one invocation context is not implemented and must not be inferred from the HUMAN-only Gate integration test.
- Plugin package discovery, installation, isolation, lifecycle, and independent release are not implemented.
- Node archival is implemented as a revision-protected ARCHIVED lifecycle state. Archived Nodes remain readable, are immutable through ordinary Node/attribute writes, and cannot be invoked through Gate. Restore is not supported in the first lifecycle version.
- Durable manifest persistence and multi-instance registry consistency are not implemented.
- Host developer/platform-administrator identity integration is not implemented.

## 11. Feature completion rule

A feature is complete only when its responsibility and boundaries are documented; data and API contracts are explicit; lifecycle and failure semantics are defined; security and concurrency behavior are considered; unit and integration tests cover success and rejection paths; migrations are tested where applicable; CI passes on main; implementation status and decision records are updated.

A table, DTO, controller, stub, or successful compilation alone is not feature completion.
