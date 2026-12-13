# ADR-0017: MCP Multi-Server Connection Identity and Token Isolation

- Status: Accepted for design
- Date: 2026-12-14
- Scope: MCP client connection management, Framework Auth, Framework MCP resource protection

## Context

One AI agent or MCP host may connect to multiple independent MCP servers at the same time. For example, the same agent may install a customer A Framework MCP server and a customer B Framework MCP server. Both servers may expose tools with identical names.

The required security property is that authorization and tool execution for one server connection must never be confused with another connection. Installing or authorizing connection B must not cause calls to B to reuse A's access token, refresh token, HUMAN session, authorization state, or tool catalog.

This is a different concern from installation isolation in ADR-0016. ADR-0016 isolates independent Framework deployments and their databases/secrets. This ADR defines the connection-level boundary inside an MCP client/host that connects to multiple servers, and the corresponding validation requirements on each Framework resource server.

Framework MCP is currently a server-side MCP endpoint. It does not own the connection registry or token cache of an external agent host. Framework must not claim that it can directly control the internal token-cache keying behavior of ChatGPT or another MCP host.

## Decisions

### 1. MCP connection identity belongs to the MCP client/host

Each configured MCP server connection is an independent security context managed by the MCP client/host.

A connection record must have a stable, locally unique connection identity and retain its own:
- canonical MCP server endpoint and protected resource URI;
- OAuth authorization-server issuer;
- OAuth client registration identity and client authentication configuration;
- redirect/callback and PKCE transaction state;
- access token and refresh token storage;
- authorization/grant status and expiry state;
- server metadata and tool catalog snapshot/cache;
- connection lifecycle state, including reconnect and revocation.

A server URL alone is not a sufficient universal key: URLs can be reconfigured, aliases can exist, and one host may support multiple registrations or accounts for the same resource. A display name or tool name is never a security identifier.

The connection identity is an MCP client/host connection-management identifier. It is not a new Framework principal type, HUMAN identity, SERVICE identity, OAuth grant, or organizational Node.

### 2. Token storage and lookup are connection-scoped

The MCP client/host must resolve credentials from the selected connection context, not from a global token slot or tool-name lookup.

The logical token binding must include, at minimum:
- connection identity;
- canonical authorization-server issuer;
- OAuth client registration identity;
- exact protected resource/audience;
- the grant/account context for that connection.

Issuer + client_id + resource are useful protocol binding dimensions, but must not be treated as a universal replacement for the host's own connection identity. In particular, two independent installations may legitimately issue the same client_id, and one host may have multiple grants for the same issuer/client/resource combination.

Access tokens, refresh tokens, PKCE verifier/state, pending authorization transactions, and cached authentication results must not be shared between connection records. Secret material must be stored using the host's secure credential-storage mechanism.

### 3. Tool discovery and invocation are connection-scoped

A tool is identified for execution by the pair (connection identity, tool identifier), not by tool name alone.

The host must:
- retain the tool catalog under the connection that discovered it;
- route a selected tool call through that exact connection;
- attach only that connection's authorization context;
- reject stale tool selections if their originating connection has been removed or replaced;
- avoid merging same-named tools in a way that loses their server provenance.

A user-facing UI may display identical tool names from different servers, but it must preserve an unambiguous server/connection association for execution.

### 4. No cross-connection fallback

If connection B has no token, an expired token, a revoked grant, a failed refresh, or an authorization error, the host must not retry B's request using connection A's token or session.

Refresh and revocation operations are scoped to the connection and grant that initiated them. A refresh failure or token-family revocation for B must not mutate A's credentials or state. Removing or disconnecting B must not revoke A.

The host must fail closed and request authorization for B again when appropriate.

### 5. Framework Auth token binding and validation

Each Framework installation remains its own issuer and security boundary as defined in ADR-0016.

Framework Auth must bind each OAuth grant and issued token to the issuing installation, OAuth client, HUMAN subject/session, exact resource/audience, scopes, and grant/token lifecycle state. Framework MCP must validate that the token:
- was issued by the configured trusted Auth issuer for this installation;
- is intended for this exact MCP protected resource;
- belongs to an active OAuth client and grant;
- is not expired or revoked;
- remains bound to an active HUMAN session where the grant policy requires it;
- carries only the scopes granted for this resource.

A token issued by customer A's Auth must not be accepted by customer B's MCP endpoint. A token for another resource under the same issuer must not be accepted merely because it is otherwise valid.

The opaque-token validation contract must return authenticated, structured claims/context. MCP must not infer issuer, subject, resource, or scopes from untrusted request headers.

### 6. Responsibilities and limits

The external MCP host owns connection identity, token cache partitioning, tool provenance, and connection-specific refresh/revocation routing.

Framework owns issuer/resource metadata correctness, OAuth client/grant/token binding, token validation, and fail-closed resource enforcement.

Framework cannot force an arbitrary third-party MCP host to implement a correct internal token cache. Therefore:
- Framework must publish standards-compliant authorization-server and protected-resource metadata;
- Framework must validate issuer and audience/resource on every protected request;
- Framework must never accept a token issued for another installation or resource;
- supported first-party MCP clients must implement the connection-scoped rules in this ADR;
- third-party host behavior must be verified through interoperability tests rather than assumed.

Do not add a server-side `connection_id` column to OAuth grants or tokens solely to represent an external host's local connection record. The host's connection ID is not inherently known to the authorization server and is not an authorization claim. Add a server-side connection binding only if a concrete protocol contract makes the connection a server-owned registered object, with a separate design and threat analysis.

### 7. Interaction with HUMAN and SERVICE

HUMAN remains the person whose identity/session authorizes delegated access.

SERVICE remains the server-side service identity used by Framework MCP to call Gate.

OAuth remains the delegated authorization protocol and grant lifecycle.

MCP connection identity identifies which remote server connection the client intends to use. It does not replace or impersonate HUMAN or SERVICE. An MCP connection must not receive a static Framework SERVICE secret.

Gate remains the final capability authorization authority. Correct connection isolation does not bypass app permissions, HUMAN role grants, action registration, or target-Node authorization.

## Acceptance tests

The design is not considered implemented until tests cover at least:

1. One MCP host connects to independent installations A and B, where both installations happen to use the same OAuth client_id. Each connection retains its own issuer, resource, grant, and tokens.
2. The host alternates calls to A and B, including same-named tools, and sends each call only through its originating connection.
3. B has no token or an expired token; B's call fails or starts B's authorization flow and never uses A's token.
4. Refresh B while A is active; only B's refresh-token family and connection state change.
5. Revoke or disconnect B; A remains authorized and callable.
6. A's token presented to B is rejected, including when the token is otherwise valid and the client_id strings happen to match.
7. A token issued for a different resource/audience under the same issuer is rejected by this MCP resource.
8. A stale tool selection from a removed/replaced connection cannot execute through another connection.
9. Invalid issuer, resource, client, grant, HUMAN session, expiry, or revocation state fails closed.

## Consequences

- Multiple MCP servers can coexist in one agent without sharing authorization state.
- Same-named tools remain distinguishable by their originating connection.
- Independent Framework installations remain isolated even when their local OAuth client identifiers collide.
- The design does not pretend that Framework server code controls a third-party host's private token cache.
- Framework Auth/MCP implementation can proceed independently of a specific host, while first-party MCP clients must implement and test the client-side connection contract.
