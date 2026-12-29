# ADR-0012: MCP adapter and integration test console

> OAuth resource protection and built-in identity are superseded by ADR-0015/0172; shared tool exposure and HUMAN delegation semantics are superseded by ADR-0173.

- Status: Accepted
- Date: 2026-12-12
- Scope: Agent-facing protocol access and repeatable Framework integration verification

## Context

Framework Core exposes the canonical REST invocation boundary at `POST /gate/invoke`. Gate owns action resolution, input/output schema validation, principal validation, Framework authorization, Node dispatch, and authorization-decision audit.

An MCP endpoint must not become a second execution or authorization path. A browser test page must not become a production dependency or store long-lived credentials.

The current MCP specification is `2026-07-28`. It is stateless at the protocol layer: the old `initialize`/`initialized` handshake and `Mcp-Session-Id` are removed. Requests carry protocol/client metadata individually; `server/discover` is optional; Streamable HTTP uses `Mcp-Method` and `Mcp-Name` routing headers; list responses support cache hints. The adapter must implement this current protocol, not an older tutorial-era handshake.

## Decisions

### 1. MCP is a protocol adapter, not a new authorization authority

- Deliver MCP as a separately deployable adapter module named `framework-mcp`; it is not a Node, Plugin, or business feature.
- MCP tools map to stable Gate action identifiers and declared input/output schemas.
- Only active, externally exposed Gate actions may be advertised.
- Tool discovery is descriptive, not authorization. Every tool call must invoke the existing Gate boundary and pass through the complete authentication and authorization pipeline.
- MCP must never call Node handlers, repositories, or Plugin providers directly.
- The adapter forwards the SERVICE bearer credential and, when the transport supplies it, the separate HUMAN credential. It must not accept principal IDs, role names, tenant IDs, or permission flags as tool arguments.
- Framework remains the authority for token validity, exact action grants, App suspension, Node availability, schema validation, and audit.
- MCP request correlation is propagated to Gate and returned to the client. Credentials and secrets must never be logged.

### 2. Implement the current stateless Streamable HTTP protocol

- The first and only v1 transport is Streamable HTTP using MCP specification `2026-07-28`.
- Implement with the official MCP Java SDK `2.2.1`: `mcp-core` plus `mcp-json-jackson2`, pinned through `mcp-bom`. Java 17 is the minimum; use the Servlet transport hosted by the existing Spring Boot servlet container. Do not use the Jackson 3 convenience bundle or the legacy Spring AI transport.
- Keep the MCP SDK version pinned and cover the protocol boundary with SDK-client integration tests; the modern SDK API is still evolving before 3.0.
- Register `HttpServletMcpTransport` as a dedicated async-supported servlet at `/mcp`. Authentication/authorization filters run before the servlet, as required by the SDK transport contract.
- The adapter is stateless at the MCP transport layer. It does not use protocol sessions or `Mcp-Session-Id`.
- Do not implement the retired `initialize`/`initialized` exchange or legacy HTTP+SSE compatibility.
- Validate the protocol version and per-request metadata; support optional `server/discover`, `tools/list`, and `tools/call`.
- Enforce required `MCP-Protocol-Version`, `Mcp-Method`, and method-specific `Mcp-Name` routing headers and reject header/body mismatches.
- Return deterministic tool ordering and explicit cache hints for `tools/list`; cache lifetime must be bounded so action lifecycle changes do not leave stale tools advertised indefinitely.
- SERVICE tokens are obtained from Framework Auth using the existing SERVICE credential lifecycle. The adapter does not collect App client secrets as tool arguments.
- V1 uses the Framework-issued SERVICE bearer token as its Framework-specific resource credential. This does not by itself implement MCP OAuth 2.1 authorization discovery. Do not publish OAuth protected-resource metadata or claim automatic OAuth interoperability unless RFC 9728/RFC 8414 metadata, issuer/audience validation, scopes and an actual compatible authorization-server flow are implemented and tested.
- If a target MCP host requires OAuth 2.1 authorization discovery, that is a separately scoped Auth integration; do not silently fake it with the existing custom token endpoint.

### 3. Framework exposes a constrained action catalog

- Core provides a read-only catalog of active EXTERNAL actions with action identifier, input/output schemas, and declared principal requirements.
- INTERNAL actions are never returned by the catalog.
- The catalog endpoint requires a validated SERVICE principal. It does not return credentials, implementation classes, internal provider metadata, or private database details.
- Catalog visibility does not imply that the caller has a grant. Gate invocation performs the authoritative per-call authorization check.

### 4. A separate test console verifies real integration

- Deliver a static `framework-test-console` as a developer tool, outside the production runtime and Maven reactor.
- Host it as a separate Cloudflare Pages project by default; GitHub Pages is an alternative static host, not a runtime dependency.
- The console supports configured Framework REST and MCP endpoints and exercises SERVICE authentication, optional HUMAN login, action discovery, Gate invocation, MCP `server/discover`, `tools/list`, `tools/call`, negative authorization, and correlation/audit lookup where the caller is permitted.
- Credentials are held in page memory only, are never written to localStorage/sessionStorage, and are redacted from displayed request/response logs.
- Framework CORS and MCP Origin/Host validation use explicit configured allowlists. Wildcard credentialed CORS is forbidden.
- The console requires an explicitly selected test environment and does not run destructive or business-mutating checks unless the user explicitly starts them.
- A dedicated test Node/plugin supplies a harmless echo/diagnostic action. Test fixtures must not be registered in production by default.

## Consequences

- The existing REST Gate remains the canonical execution path.
- MCP adds agent interoperability without duplicating Framework security rules.
- The test console makes future App/Plugin integrations repeatable and observable without coupling those clients to Framework internals.
- MCP and the test console are required integration deliverables for the Core v1 closeout, but neither expands the Core domain model.
- No production deployment or external hosting is implied by this ADR.


## Implementation status (2026-12-12)

- framework-mcp is implemented as an independently deployable Spring Boot module using MCP Java SDK 2.2.1 and the Servlet Streamable HTTP transport.
- It serves stateless 2026-07-28 requests at /mcp, supports server/discover, tools/list and tools/call, validates Origin/Host before contacting Core, requires a valid SERVICE principal for MCP access, forwards HUMAN credentials separately only when the selected Gate action requires them, and invokes only /gate/invoke.
- The adapter does not duplicate authorization, create MCP sessions, or claim OAuth 2.1 authorization-server discovery. Tool discovery is not an authorization grant.
- SDK-client integration tests verify discovery, tool listing, invocation, correlation propagation and independent credential forwarding. Negative tests verify that a Gate 403 becomes an MCP tool error and invalid input is rejected by MCP schema validation before Gate dispatch. Filter tests verify invalid Host and invalid SERVICE token rejection.
- The static framework-test-console and explicit Core/MCP CORS allowlists are implemented. The page is designed for Cloudflare Pages and does not persist tokens.
- Exact code commit 496193a693807c49b472655d86085a2bb24cdc46 passed CI run 48951655695 with 258 tests and zero failures/errors/skips. Production deployment and external hosting remain unauthorized until the user performs deployment.
