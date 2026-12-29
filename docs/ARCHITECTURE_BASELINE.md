# Framework Core Architecture Baseline

- Status: accepted architecture baseline; implementation reconciliation complete
- Reconciled: 2026-12-12
- Repository: `xinghunbuxiu/framework-core`
- Development branch: `main` only

This document defines the Framework Core v1 ownership and contract boundaries. Implementation status and remaining work are recorded only in `IMPLEMENTATION_STATUS.md` and `DELIVERY_CONTROL.md`. Historical decisions remain in `adr/`.

## 1. Purpose and product boundary

Framework Core is the reusable platform foundation for independently developed first-party and external Apps. It owns:

- Node identity, type contracts, relationships and lifecycle;
- capability declarations and the Gate invocation boundary;
- HUMAN and SERVICE authentication and credential lifecycle;
- Framework-level authorization and platform governance;
- security decision and relationship mutation evidence;
- the plugin runtime contract and deployment integration boundary.

Framework does not own an App's business workflows, business RBAC, or business-data authorization. The target Node/App enforces organization, store, tenant, record ownership, and other domain rules using trusted business data.

Future capabilities such as organization/store management, billing, messaging, file management, workflow engines, search, and product-specific administration are separate Nodes, Plugins, or Apps. They are not reasons to enlarge the Core domain model speculatively.

Technology baseline:
- Java 17 and Spring Boot 3.3.5;
- Maven modules separate public API, generated schema, kernel, self-contained plugins and executable assembly;
- `framework-api` is plain Java SPI/contracts with no Spring, persistence, or database dependency;
- `framework-kernel` owns generic Node/Gate/authorization/App/Secret/plugin runtime;
- `framework-plugin-*` own domain API, implementation, configuration, workers and migrations in one installed JAR;
- `framework-persistence` contains platform table models only;
- `framework-schema-history` preserves legacy checksums and provides a platform-only fresh schema;
- `framework-core` is the runnable platform assembly; `framework-acceptance-tests` owns test-only plugin composition;
- `framework-mcp` is a separately deployable protocol adapter;
- `framework-test-plugin` is an opt-in diagnostic plugin artifact depending only on `framework-api`;
- `framework-test-console` is a static developer tool, not part of the production runtime;
- PostgreSQL 16 and Testcontainers for integration/concurrency tests.

No MyBatis/MyBatis-Plus, JdbcTemplate production logic, database triggers/functions, or generic DB helper layer.

## 2. Node model

A Node is a logical identity and capability unit, not a deployment artifact.

A Node owns its business behavior and declares its externally or internally callable actions. A NodeType defines the schema and relationship rules for Nodes of that type. Node attributes contain validated domain configuration, not secrets or bearer tokens.

The Node tree is an organizational and capability-location structure. It is not a RAG index, vector store, or substitute for domain relationships.

Node identity, NodeType, attributes, directed relations, lifecycle, and archival have independent invariants. Do not force unrelated data into a fixed table count. Add persistence only when a domain has its own identity/lifecycle, query, consistency, concurrency, or security requirements.

Node archive is terminal in v1. Restore is not supported. Archival must preserve evidence and prevent new Gate invocations after the active-state transition.

## 3. Relation model

Relations are directed, typed edges between existing Nodes. The shared relation model owns relationship identity, status, revision, validity, cardinality, uniqueness, cycle policy, source NodeType scope, attributes, and declarer provenance.

The authenticated actor and the declaring Node are separate facts:
- HUMAN or SERVICE actor is derived from validated AuthenticatedContext;
- App or Platform declarer is derived from trusted Framework rules;
- caller-supplied actor/declarer IDs are never accepted as proof.

NodeType owns versioned outgoing relation rules, including typed attributes and SOURCE_OWNER or PLATFORM_ONLY declaration policy. Authorization memberships and grants reuse this model:
- HUMAN → AUTH_ROLE via `AUTH.MEMBER_OF`;
- AUTH_ROLE → exact target Node/action via `AUTH.GRANTS_ACTION`;
- App → requested target Node/action via `APP.REQUESTS_ACTION`;
- Platform-approved App → exact target Node/action via `APP.GRANTS_ACTION`;
- Platform suspension of an App via `APP.SUSPENDED`.

Do not create a parallel generic membership/grant table or a generic scope evaluator for v1. Relation mutations use explicit actor-aware use cases and append relation mutation evidence transactionally. PostgreSQL constraints and transaction-scoped advisory locks enforce the required concurrent uniqueness/cardinality/acyclic invariants.

## 4. Manifest ownership and capability declaration

### 4.1 Node Manifest

The Node Manifest is the versioned declaration of a Node's Gate actions. It includes Node identity/type, action identifier, exposure, required SERVICE/HUMAN principals, Framework authorization requirement, and input/output JSON Schemas.

The Gate registry validates the manifest and exact handler set before publication. The same declaration projects into the Auth policy registry. Registration is atomic within one process.

### 4.2 App Manifest

The App owns its canonical published App Manifest and immutable version lifecycle. It declares which Framework actions that App intends to call. This is analogous to an application permission declaration: a declaration is a request, not a grant.

Framework must not depend on a specific App repository or duplicate the App's asset/manifest registry. Framework defines a trusted App Manifest version resolver contract. Given the authenticated App identity and exact requested version, the resolver must return the canonical declaration and prove that the requested action is declared by that App/version. A caller-supplied version string alone is not trusted. If no trusted resolver is configured, App action request submission fails closed.

Platform governance reviews requests and creates or rejects effective grants. Revocation and App suspension take effect at invocation time. A future App integration supplies the resolver adapter against that App's published manifest source.

## 5. Identity, authentication and authorization

Identity domains remain distinct:
- HUMAN is a person with Framework credentials, sessions and access tokens.
- SERVICE is a machine identity bound to an App/instance credential and SERVICE token.
- App Client ID/Secret is a credential, not a principal.
- Platform Administrator and Developer are protected AUTH_ROLE Nodes assigned to HUMAN identities through explicit membership relations.

Auth validates current persisted credential, identity, session, revision, expiry and lifecycle state where required. Tokens are not sufficient authorization proof by themselves.

Framework authorization v1 is exact capability authorization:
- App grants identify the exact target Node ID and action ID;
- HUMAN authorization independently requires a valid membership path to a role and that role's exact target Node/action grant;
- when an action requires both principals, both checks must pass independently;
- App grants do not imply that every HUMAN using the App is authorized;
- HUMAN role grants do not authorize an App to call a Framework action.

The target Node remains responsible for resource-level authorization. No generic Framework scope evaluator is part of v1.

## 6. Gate invocation

Gate is the only supported protected action execution boundary.

The canonical invocation envelope contains action identifier, JSON input, optional SERVICE bearer credential, optional separate HUMAN bearer credential, and correlation ID. Credentials are transport headers, never business input fields.

The protected pipeline is:
1. Resolve an active registered action; unknown actions are denied.
2. Reject INTERNAL actions at the external boundary.
3. Validate input against the declared JSON Schema.
4. Validate each required principal independently using Auth.
5. Evaluate current exact Framework grants for every required principal.
6. Record ALLOW/DENY authorization evidence with correlation ID.
7. Invoke the target Node handler.
8. Validate output against the declared JSON Schema.

Gate does not accept caller-selected handler/Node IDs as dispatch authority. Gate does not implement App business logic or business-data authorization.

In-process Gate/Auth publication uses one immutable runtime snapshot. Local invocation leases close admission and drain in-flight calls during unregister. These are process-local guarantees, not multi-instance guarantees.

Core exposes `GET /gate/catalog` (schemaVersion 2), which requires a validated SERVICE principal and returns active EXTERNAL action IDs with capability/nodeType, input/output schemas, principal requirements, and frozen capability `packs` (incomplete packs expose no actions). INTERNAL actions and inactive Nodes are excluded. The response is `no-store`. Catalog visibility is not a grant; every invocation is authorized again by Gate.

Core Node/NodeType/Node-attribute administration is exposed only as 17 HUMAN-authenticated, exact-action-authorized Gate actions on `SYS/PLATFORM`, with an additional Platform Administrator guard in every handler. The former direct `/api/core/nodes`, `/api/core/node-types`, and `/api/core/nodes/{id}/attributes` controllers are removed; there is no parallel unauthenticated management API.

The built-in `framework-mcp` identity is a transport and HUMAN-delegation identity, not a business App. Its shared MCP catalog exposes only HUMAN-only actions. SERVICE-only and dual-principal actions require a concrete target App SERVICE context and must never execute as `framework.mcp` (ADR-0173).

## 7. Audit and security evidence

Two distinct evidence domains exist:
- relation mutation audit records successful relationship changes with actor, declarer, operation, context and time;
- authorization decision audit records ALLOW/DENY decisions, target Node/action, principals, reason code, evaluation time and correlation ID.

Audit reads derive reader scope from validated AuthenticatedContext. HUMAN readers see their own records unless they are Platform Administrators; SERVICE readers see their App records; Platform Administrators may read all records through explicit protected actions. SQL applies reader scope before pagination.

The current implementation does not imply a general event bus, WORM archive, retention/export service, or audit coverage for every business event. Those require separate concrete requirements and decisions.

## 8. Plugin boundary and runtime

A Plugin is a versioned internal delivery unit that may contribute multiple Nodes. Plugins depend on `framework-api`, never on `framework-core` implementation packages.

Each plugin is self-contained. Its installed JAR declares runtime configuration, service exports and lifecycle
hooks through platform SPI. The kernel creates a child container, runs the JAR's bounded SQL migrations with
an independent history, and publishes services and Gate entries only on activation. Disable quiesces and drains
requests and workers before releasing exports and the classloader; failed cleanup is retained for retry.
Business API is owned by its plugin; version-matched DTOs can cross classloaders without a companion contract JAR.
Fresh Core creates only platform tables. Legacy databases continue their unchanged migration chain before
plugin schema adoption. Company plugins are trusted in-process code, not an adversarial sandbox.
Capability pack recipes belong to deployment resources under META-INF/framework/capability-packs.json.

The enforceable baseline is [CODE_BASELINE.md](../CODE_BASELINE.md), per-module baselines,
[AI coding standards](engineering/CODE_STANDARDS.md), and the checked dependency policy.

A plugin package declares:
- versioned `META-INF/framework/plugin.json`;
- exactly one `FrameworkPluginProvider` service declaration;
- artifact SHA-256 sidecar and declared Framework API compatibility/dependencies.

The scanner validates metadata, schema, API compatibility, dependencies, provider declaration, duplicate IDs/actions, and dependency order without loading provider classes. Runtime provisions stable Node identities, loads providers, starts them outside database transactions, and publishes all contributions atomically to Gate/Auth.

Disable/uninstall first removes new-call visibility, drains admitted calls, then stops providers and transitions lifecycle. Startup recovery uses durable ACTIVE installation records and verified immutable artifacts. A failed recovery prevents the application from exposing a partial active plugin set.

v1 supports trusted first-party plugins only. SHA-256 verifies artifact integrity; it does not authenticate a publisher. In-process classloaders are not a security sandbox. Arbitrary third-party executable plugins require a separate process boundary and protocol.

The current artifact store and invocation leases are process-local. ADR-0011 defines the future shared immutable artifact store, durable lifecycle propagation, per-instance participation, distributed invocation leases, liveness/fencing and two-instance acceptance. ADR-0013 explicitly limits v1 to one active Core instance; do not horizontally scale while dynamic plugin lifecycle is enabled.

framework-test-plugin demonstrates a separately packaged first-party artifact that depends only on framework-api; its echo action is installed only when the explicit framework-test-fixture profile and enablement property are supplied. General release automation and selective deployment assembly remain post-v1 work.

Plugins must be trusted first-party artifacts in v1. The SHA-256 sidecar verifies integrity, not publisher identity; arbitrary third-party plugin execution is not supported.

## 9. MCP and developer integration

MCP is a separate protocol adapter, not a Node, Plugin, business feature, or authorization authority.

The independently deployable `framework-mcp` adapter implements the stateless MCP Streamable HTTP protocol version `2026-07-28`. It has no protocol handshake or session ID; it supports optional `server/discover`, `tools/list`, and `tools/call`, validates per-request protocol metadata and required routing headers, and returns deterministic tool lists. It maps HUMAN-only active EXTERNAL Gate actions to tools and invokes only the existing Gate endpoint with a one-time delegated HUMAN assertion. It never calls handlers, repositories, or plugin providers directly. Tool discovery does not grant permission; Gate authorizes every call. The adapter's stable `PLATFORM_SERVICE` identity and owner-only credential-file bootstrap are defined by ADR-0172; this internal identity authenticates delegation transport only, is excluded from Studio's business App list, and receives no implicit action grants. SERVICE and dual-principal actions stay outside this shared catalog until a concrete target App context is designed (ADR-0173).

The static framework-test-console is a separate developer tool, not part of production Core runtime. It can be hosted on Cloudflare Pages and tests REST and MCP connectivity, authentication, action discovery, invocation, negative authorization, correlation and audit visibility. Browser credentials remain in memory only, and the page requires an explicit test-environment confirmation before making requests. Framework CORS uses an explicit origin allowlist. The harmless framework.test.echo plugin is installed only in the opt-in test-fixture profile.

These contracts are recorded in ADR-0012. The separate Java 17 `framework-mcp` module uses MCP Java SDK 2.2.1 (`mcp-core` + `mcp-json-jackson2`) and its Servlet transport; SDK-client integration tests verify discovery, tool listing and invocation. The static `framework-test-console` and explicit CORS allowlists are also implemented. Cloudflare Pages deployment and live browser smoke testing remain.

## 10. Explicit v1 exclusions

The following are not Core v1 requirements unless a concrete product decision adds them:
- App-owned business workflows, business RBAC, organization/store/tenant record permissions;
- a generic cross-Node scope evaluator;
- RAG/vector search or knowledge retrieval;
- arbitrary third-party/untrusted in-process plugins;
- generic workflow, billing, messaging, file storage, search, or product administration;
- Node restore, general WORM audit, or speculative compatibility layers.

Future features should be added as independently owned Nodes/Plugins/Apps through the accepted contracts. Do not enlarge Core to absorb every future business feature.

## 11. Data and engineering rules

- PostgreSQL is the durable source of truth.
- jOOQ is the persistence access layer; Flyway owns forward-only schema evolution.
- Secrets and bearer tokens are never stored in Node attributes or plaintext database columns.
- No database triggers/functions for business behavior.
- No caller-supplied identity, owner, tenant, role or permission values are trusted.
- No silent fallback, default signing key, or partial startup when required security configuration is absent.
- Every non-trivial lifecycle defines states, legal transitions, transaction boundaries, concurrency behavior and failure semantics.
- Every security-sensitive path has positive and negative tests; concurrency and persistence invariants are tested against PostgreSQL.

## 12. Invocation sequence

```text
App / Agent
    |
    | REST or MCP (MCP is only a transport adapter)
    v
Gate invocation boundary
    |
    +--> resolve active EXTERNAL action
    +--> reject INTERNAL / unknown action
    +--> validate input schema
    +--> Auth validates SERVICE and/or HUMAN independently
    +--> Framework checks exact App grant and/or HUMAN role grant
    +--> authorization audit (correlation ID)
    v
Target Node handler
    |
    +--> business validation
    +--> business-data authorization
    +--> execute business operation
    v
Validate output schema and return result
```

## Authentication ownership

Authentication is a required startup plugin, delivered as one separate JAR through LOADER_PATH.
Core depends only on generic identity-validation/provisioning interfaces and retains authorization/App isolation.
Credentials, sessions, tokens, OAuth, CAPTCHA, login-method SPI and fw_auth_* models/migrations belong to the authentication JAR.
The published fw_identity_state read/lock projection preserves current identity/revision checks; plugins cannot mutate it.
The startup schema barrier runs after platform migrations. SystemNodeContribution combines declarations before atomic Gate publication.
Absence of authentication fails startup. Password is the built-in login method; company email/SMS/SSO providers use the plugin-owned SPI.
