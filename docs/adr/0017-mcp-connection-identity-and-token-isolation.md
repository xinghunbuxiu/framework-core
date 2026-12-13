# ADR-0017: MCP Connection Identity and Cross-Server Token Isolation

- Status: Accepted
- Date: 2026-12-14
- Decision owners: Framework architecture

## Context

An agent host may connect to multiple independent MCP servers at the same time. For example, one agent may install a customer A Framework MCP endpoint and a customer B Framework MCP endpoint. The host may expose tools with identical names from both connections.

A failure in connection scoping can cause the agent host to send the token acquired for A to B, reuse A's refresh token while refreshing B, or dispatch a tool call to the wrong server connection. This is an identity-boundary failure, not merely a naming collision.

Framework controls its own authorization server and MCP resource server. It does not control the internal credential cache or tool router of every third-party agent host. The architecture must therefore enforce the server-side boundaries and publish enough standard OAuth metadata for compliant clients to keep each connection isolated. Client-host connection isolation remains an explicit integration requirement and acceptance criterion.

## Decision

### 1. Connection identity belongs to the MCP client/host

An MCP connection is a client-side relationship to one canonical MCP server resource. It is not a HUMAN identity, SERVICE identity, OAuth grant, or new Framework Auth principal type.

An MCP-capable host must maintain a distinct connection record for each configured server, containing at least:

- Stable connection identifier.
- Canonical MCP server URL and protected-resource URI.
- Authorization-server issuer discovered for that resource.
- OAuth client registration used for that connection.
- Authorization state, pending state, and PKCE verifier.
- Access-token and refresh-token storage.
- Connection-scoped tool catalog and dispatch target.

The host must not use a tool name, client ID, or display name as the sole connection key. Tool names may be identical across servers.

### 2. Credential cache and dispatch isolation

The host must scope authorization artifacts to the connection. A practical cache key includes the stable connection identity and the canonical issuer, client registration, and resource URI. At minimum, tokens must never be selected solely by client ID or tool name.

For each connection:

- Authorization codes and PKCE verifiers are single-use and connection-scoped.
- Access and refresh tokens are stored and rotated only within that connection.
- Refresh, revoke, reconnect, and logout operations target only the selected connection.
- Tool discovery and tool invocation retain the originating connection identity.
- A failed or expired token for B must never fall back to A's token.
- Identically named tools from A and B remain separate callable entries, each bound to its own connection.

### 3. Framework server-side enforcement

Each Framework installation has its own Auth database, signing keys, OAuth client registry, issuer, and protected-resource URI, as defined in ADR-0016.

Every OAuth access token is bound to its issuing installation, OAuth client, HUMAN subject/session, scopes, and exact protected-resource URI. The MCP resource server validates the token through its own installation's Auth service and requires an exact resource match before serving MCP protocol requests.

Consequences:

- A token issued by installation A is not accepted by installation B.
- A token for another resource on the same installation is not accepted by this MCP resource.
- Revocation, refresh rotation, or HUMAN session logout in A does not mutate B's independent grants or tokens.
- The MCP server's server-to-server SERVICE credential is held only by the MCP server and is never issued to or substituted for the agent host's OAuth credential.
- OAuth access tokens are not forwarded to Gate as SERVICE credentials. A trusted server-side Auth exchange creates a short-lived HUMAN assertion bound to the existing HUMAN session when a Gate action requires HUMAN authority.

### 4. Boundary of responsibility

Framework cannot force a third-party agent host to implement a correct internal connection registry or token cache. Framework must not claim otherwise.

Framework is responsible for:
- Correct OAuth authorization-server and protected-resource metadata.
- Canonical issuer and resource configuration.
- Exact resource/audience validation.
- Client, grant, HUMAN session, scope, expiry, and revocation checks.
- No cross-installation or cross-resource token acceptance.
- Keeping server SERVICE credentials server-side.

The MCP client/host is responsible for:
- Independent connection state and token stores.
- Connection-bound tool discovery and dispatch.
- No cross-connection fallback or credential reuse.

A first-party MCP client such as Lixh must implement the full host-side rules above.

## Rejected alternatives

- **Use client ID as the connection key:** client IDs are scoped to an authorization server and may be reused across independent installations.
- **Use tool name as the connection key:** tool names are not globally unique.
- **Share one token cache across all MCP servers:** this creates cross-resource and cross-installation credential confusion.
- **Add a new HUMAN or SERVICE identity type for each MCP connection:** a connection is a client-side relationship, not a principal.
- **Store third-party agent connection IDs in Framework Auth by default:** the third-party host owns those connection IDs. Framework should persist only server-side OAuth client, grant, code, token, and session records unless a future server-owned connection feature is explicitly designed.
- **Assume Framework can repair a third-party host's cache:** server-side audience validation can reject a wrong token, but it cannot control the host's internal selection algorithm.

## Verification and acceptance criteria

The following tests are required for a compliant MCP client and Framework server integration:

1. One agent connects to independent installations A and B concurrently.
2. A and B may use the same OAuth client ID string, but have different issuer and resource URIs.
3. The agent alternates calls to tools on A and B, including tools with identical names; each call reaches only its originating server.
4. A's access token presented to B is rejected; B's access token presented to A is rejected.
5. A token for a different resource on the same issuer is rejected by this MCP resource.
6. Refreshing A does not rotate or replace B's refresh token.
7. Revoking A does not revoke B; B remains usable.
8. Expiring or revoking B never causes fallback to A.
9. Logging out the HUMAN session used by A invalidates A's grant while leaving an independently authorized B session unaffected.
10. No agent-host-visible response, metadata, or tool result contains the MCP server's SERVICE client secret or SERVICE bearer token.

## Consequences

The current Framework MCP implementation must validate OAuth access tokens against the configured resource URI on every MCP transport request, including protocol session requests. Its internal SERVICE credential is separately acquired and cached by the server. The Framework MCP integration tests must verify exact resource matching and that tool calls are authorized through the per-request context.

The external host's token-cache isolation is not considered complete merely because Framework's server-side validation passes. Lixh's MCP client must implement and test the host-side connection model before claiming multi-server isolation.
