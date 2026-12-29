# ADR-0013: Core v1 supported topology and deferred capabilities

> MCP OAuth discovery and delegation statements in this historical topology decision are superseded by ADR-0015, ADR-0172 and ADR-0173.

- Status: Accepted
- Date: 2026-12-12
- Scope: Core v1 deployment and closeout boundary

## Context

The Core domain and public contracts are sufficiently implemented for a first deployment. The remaining multi-instance plugin lifecycle work requires shared immutable artifact storage, durable ordered lifecycle changes, per-instance participation, distributed invocation leases, liveness/fencing and two-instance PostgreSQL acceptance. That work is materially larger than the initial deployment and is not required to validate the Core's Node, Relation, Auth, Gate, authorization, audit or MCP contracts on one instance.

The repository already uses process-local Gate registrations, provider instances and invocation leases, plus a local persistent artifact store. Claiming horizontal scalability before distributed lifecycle acceptance would be incorrect.

## Decisions

1. Core v1 supports one active Framework Core instance. Do not run multiple active replicas behind a load balancer while dynamic plugin lifecycle is enabled.
2. PostgreSQL is the durable source of truth for Core domain and plugin installation records. Plugin artifacts must remain on persistent local storage across restarts and upgrades.
3. Gate handlers, plugin providers, classloaders and invocation leases are process-local in v1. Multi-instance lifecycle, scale-out and distributed draining are deferred until ADR-0011 acceptance tests pass.
4. v1 plugins are trusted first-party artifacts built against framework-api. A checksum proves artifact integrity, not publisher identity. Arbitrary third-party plugin code is not sandboxed and is not supported.
5. MCP remains a separately deployable adapter and invokes only through Gate. v1 uses Framework SERVICE bearer tokens; MCP OAuth 2.1 authorization-server discovery is not claimed.
6. Framework owns the AppManifestResolver contract and exact version/hash authorization binding. The authoritative Manifest registry and production adapter belong to the owning App system. Until configured, App action requests and invocations fail closed.
7. The harmless framework-test-plugin is an opt-in test-only artifact. Its NodeType and action are installed only when the explicit framework-test-fixture profile and enablement property are active. It is absent from normal production startup.
8. General plugin release automation, selective Core-plus-plugin deployment assembly, multi-instance plugin lifecycle, arbitrary third-party plugin isolation, MCP OAuth discovery, general audit retention/export/WORM, and business-specific modules are post-v1 work.

## Consequences

- Core v1 can be deployed and validated as a single-instance service without pretending that multi-instance plugin lifecycle is complete.
- The user can deploy Core, the MCP adapter and the static test console independently, then use framework.test.echo in an isolated test deployment to prove REST and MCP connectivity.
- A new App or Plugin should integrate through framework-api, the Gate action catalog/invocation contract, and the trusted App Manifest resolver port; it must not call Core repositories or plugin internals directly.
- Horizontal scale-out remains prohibited until shared artifact, lifecycle propagation, fencing and distributed drain tests are implemented and pass.
- No production deployment or external hosting is performed by this decision.
