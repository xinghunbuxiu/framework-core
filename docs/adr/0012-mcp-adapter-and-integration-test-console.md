# ADR-0012: MCP adapter and integration test console

- Status: Accepted
- Date: 2026-12-12
- Scope: Agent-facing protocol access and repeatable Framework integration verification

## Context

Framework Core currently exposes a REST invocation boundary at `POST /gate/invoke`. The Gate pipeline already owns action resolution, input/output schema validation, principal validation, Framework authorization, Node dispatch, and authorization-decision audit.

An MCP endpoint must not become a second execution or authorization path. A browser test page must not become a production dependency or store long-lived credentials.

The current repository has no MCP transport adapter and no repeatable external integration console.

## Decisions

### 1. MCP is a protocol adapter, not a new authorization authority

- Deliver MCP as a separately deployable adapter module named `framework-mcp`; it is not a Node, Plugin, or business feature.
- MCP tools map to stable Gate action identifiers and declared input schemas.
- Only active, externally exposed Gate actions may be advertised.
- Tool discovery is descriptive, not authorization. Every tool call must invoke the existing Gate boundary and pass through the complete current authentication and authorization pipeline.
- MCP must never call Node handlers, repositories, or Plugin providers directly.
- The adapter forwards SERVICE bearer credentials and, when supplied by the MCP client transport, the separate HUMAN credential. It must not accept principal IDs or permission flags as tool arguments.
- Framework remains the authority for token validity, exact action grants, App suspension, Node availability, schema validation, and audit.
- MCP request correlation must be propagated to Gate and returned to the client. Credentials and secrets must never be logged.

### 2. Use the deployed HTTP transport

- The first supported transport is MCP Streamable HTTP for remote agent clients.
- The adapter is stateless with respect to business identity and authorization; it does not create a parallel account, role, grant, or session store.
- SERVICE tokens are obtained from Framework Auth using the existing SERVICE credential lifecycle. The adapter does not collect App client secrets as tool input.
- Any OAuth authorization-server integration is a separate explicit capability; do not claim OAuth compatibility merely because a bearer token is accepted.
- Protocol version negotiation, initialization, tool listing, tool invocation, errors, and session behavior must conform to the MCP specification version selected by the implementation and be covered by protocol-level tests.

### 3. Framework exposes a constrained action catalog

- Core provides a read-only catalog of active EXTERNAL actions with action identifier, input schema, output schema, and declared principal requirements.
- INTERNAL actions are never returned by the catalog.
- The catalog endpoint requires a validated SERVICE principal. It does not return credentials, implementation classes, database identifiers beyond the public action contract, or internal provider metadata.
- Catalog visibility does not imply that the caller has a grant. Gate invocation performs the authoritative per-call authorization check.

### 4. A separate test console verifies real integration

- Deliver a static `framework-test-console` as a developer tool, outside the production runtime and Maven reactor.
- Host it as a separate Cloudflare Pages project by default; GitHub Pages is an alternative static host, not a runtime dependency.
- The console must support configured Framework REST and MCP endpoints and exercise SERVICE authentication, optional HUMAN login, action discovery, Gate invocation, MCP initialize/tools/list/tools/call, negative authorization, and correlation/audit lookup where the caller is permitted.
- Credentials are held in page memory only, are never written to localStorage/sessionStorage, and are redacted from displayed request/response logs.
- Framework CORS must use an explicit configured origin allowlist. Wildcard credentialed CORS is forbidden.
- The console must require an explicitly selected test environment and must not run destructive or business-mutating checks unless the user explicitly starts them.
- A dedicated test Node/plugin supplies a harmless echo/diagnostic action. Test fixtures must not be registered in production by default.

## Consequences

- The existing REST Gate remains the canonical execution path.
- MCP adds agent interoperability without duplicating Framework security rules.
- The test console makes future App/Plugin integrations repeatable and observable without coupling those clients to Framework internals.
- MCP and the test console are required integration deliverables for the Core v1 closeout, but neither expands the Core domain model.
- No production deployment or external hosting is implied by this ADR.
