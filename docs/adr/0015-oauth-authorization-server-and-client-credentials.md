# ADR-0015: Framework Auth OAuth 2.1 Authorization Server and Client Credentials

> ADR-0173 supersedes the earlier dual-principal assumption for the shared MCP catalog: it now exposes HUMAN-only actions, while the bound SERVICE authenticates the delegation transport only.

- Status: Accepted for implementation
- Date: 2026-12-13
- Scope: Framework Auth, external OAuth clients, Framework MCP resource protection

## Context

Framework already has two independent principal types:

- HUMAN: a person authenticated through the existing HUMAN credential, session, access-token, and refresh-token services.
- SERVICE: a registered application/service identity authenticated through its own client credential and short-lived SERVICE access token.

Framework MCP currently requires a SERVICE bearer token at its public Streamable HTTP endpoint. It forwards that server-side SERVICE identity to Gate and, for actions that require a HUMAN, forwards a separate HUMAN bearer token. A static SERVICE secret must never be exposed to an external OAuth client.

OAuth is an authorization protocol and client authorization mechanism. It is not a third principal type and must not create a second HUMAN account/password store.

## Decisions

### 1. Ownership and boundaries

All OAuth authorization-server capabilities belong to Framework Auth. OAuth must not become a Framework MCP subsystem.

Auth owns:
- OAuth client registration and lifecycle;
- public/confidential client classification and client authentication;
- redirect URI and grant-type validation;
- Authorization Code + PKCE (S256);
- HUMAN authentication handoff and explicit authorization/consent;
- authorization grants, access tokens, refresh-token rotation, and revocation;
- OAuth authorization-server metadata and protected-resource metadata;
- internal token validation/introspection for trusted resource servers.

HUMAN remains the source of truth for human credentials, sessions, identity status, and HUMAN identity revision. OAuth authorization binds a registered OAuth client to an already authenticated HUMAN identity and session. OAuth never creates or changes a HUMAN identity.

SERVICE remains the source of truth for service identities and SERVICE client credentials. SERVICE Client Credentials is not an OAuth grant that external clients may use to obtain Framework SERVICE authority. The existing SERVICE token endpoint remains a distinct first-party service-authentication contract.

MCP is a protected resource server. It validates an OAuth access token with Auth, obtains the delegated HUMAN principal and authorized resource/scopes, and uses only its server-side SERVICE credential when calling Gate. It never returns, forwards, or accepts a caller-supplied SERVICE secret as a substitute for OAuth authorization.

Gate remains the final Framework capability authorization boundary. OAuth consent cannot bypass App grants, HUMAN role grants, action registration, or target-Node business authorization.

### 2. Principal model

There are two principal kinds only: HUMAN and SERVICE.

An OAuth grant has a client and a HUMAN subject. The resulting delegated context preserves:
- authenticated OAuth client identity;
- HUMAN Node identity and the HUMAN session that authorized the grant;
- exact registered resource/audience;
- granted scopes;
- token and grant identifiers.

The resource server's SERVICE principal remains a separate server-side identity. At Gate, the service and delegated HUMAN principals remain distinct; neither is inferred from the other.

### 3. OAuth clients and Client Secret

An OAuth client registration is an Auth-owned client record, not a HUMAN or SERVICE identity.

- Client ID is a public identifier.
- PUBLIC clients (browser/native clients and clients that cannot keep a secret) use Authorization Code + PKCE S256 and have no Client Secret.
- CONFIDENTIAL clients may authenticate at the token endpoint using a supported secure method. Their Client Secret is shown only once at creation/rotation and stored only as a one-way hash.
- Client Secret is never used as a SERVICE credential and never grants SERVICE identity.
- Redirect URIs are exact-match validated. Wildcards and open redirects are forbidden.
- Client status, allowed grant types, response types, redirect URIs, authentication method, and allowed resources/scopes are validated server-side.
- Dynamic Client Registration is a separately controlled capability. It must not silently create privileged clients or grant access. Registration produces an untrusted/limited client until approved or otherwise policy-authorized.

### 4. Authorization Code + PKCE

The external user-delegated flow is Authorization Code with PKCE S256. Implicit and Resource Owner Password Credentials grants are not supported.

The authorization code is:
- cryptographically random and single-use;
- stored only as a hash;
- bound to client ID, exact redirect URI, HUMAN identity, HUMAN session, PKCE challenge/method, resource, and approved scopes;
- short-lived and invalidated on exchange, expiry, session revocation, or grant revocation.

The authorization endpoint requires an authenticated HUMAN browser session and an explicit authorization decision. It must reuse the existing HUMAN identity/session services. It must not accept a HUMAN identity ID supplied by the client as proof of identity.

The existing HUMAN API returns bearer tokens in JSON and does not currently establish a browser login cookie/session. Therefore, a browser-session handoff (secure HttpOnly cookie backed by the existing HUMAN session, or an equivalent first-party login UI flow) is a prerequisite for a standards-compliant interactive authorization endpoint. Do not pretend that an Authorization header supplied by an external app is a complete browser OAuth login flow. The login handoff must be designed and tested before enabling the authorization endpoint publicly.

### 5. Token lifecycle

- Access tokens are opaque, high-entropy bearer values; only token hashes are persisted.
- Access tokens are short-lived and bound to client, HUMAN session, grant, resource/audience, and scopes.
- Refresh tokens are opaque, single-use, hashed, rotated on every successful refresh, and bound to the same grant/client/session.
- Refresh-token reuse revokes the token family/grant and is audited.
- Revocation invalidates the corresponding grant/token family. HUMAN logout/session revocation also invalidates grants bound to that session.
- Token validation fails closed for unknown, expired, revoked, suspended, client-mismatched, resource-mismatched, or session-invalid tokens.
- Tokens are not interchangeable with HUMAN access tokens or SERVICE access tokens.

### 6. Discovery and protocol metadata

Auth publishes authorization-server metadata (RFC 8414) and OAuth protected-resource metadata (RFC 9728) using externally configured canonical issuer and resource URIs. MCP's public resource URI is configuration, not a hardcoded path.

Metadata advertises only implemented endpoints and supported capabilities. Do not advertise dynamic registration, PKCE methods, token authentication methods, or grant types until their implementations and tests exist.

The MCP resource metadata points to the Auth authorization server and identifies the exact MCP resource URI. MCP must not invent a second issuer or independently manage OAuth clients.

### 7. Delegated identity at Gate

An OAuth access token is not a HUMAN access token and must not be copied into `X-Human-Authorization`.

Before enabling delegated MCP actions, Auth must expose a trusted, authenticated validation/exchange contract for MCP. MCP calls that contract over its configured server-to-server channel, then supplies Gate with an Auth-issued, audience-bound delegated HUMAN assertion through a separately defined internal contract. Gate validates that assertion through Auth or a shared trusted validation service and constructs a dual-principal invocation context.

The assertion must be short-lived, audience-bound to the Framework Gate, bound to the OAuth grant/client/HUMAN session, non-user-forgeable, and not accepted from public callers. The exact Gate transport change requires its own implementation and tests. Until that contract is complete, OAuth authentication alone must not enable HUMAN-required MCP actions.

### 8. Node model

OAuth is a capability under the existing reserved Framework Auth Node. OAuth client records, grants, authorization codes, and tokens are security records, not Nodes: they are not organizational entities and do not belong in `fw_node_relation`.

If a later requirement makes an OAuth client independently ownable, archivable, or permissioned as an organizational entity, that relationship must be proposed separately. Do not create a parallel OAuth identity type now.

The implementation may expose distinct Auth actions for client registration, client rotation/revocation, authorization, token exchange, refresh, revocation, and metadata. One coherent OAuth capability Node owns the protocol lifecycle; individual HTTP endpoints are not separate Nodes.

### 9. Implementation sequence and release gates

1. Add this ADR and document the exact public issuer/resource configuration.
2. Implement OAuth client registration, secret hashing/one-time disclosure, lifecycle, and authorization-server metadata with tests.
3. Implement secure HUMAN browser-session handoff using the existing HUMAN session authority.
4. Implement Authorization Code + PKCE S256, explicit consent, code exchange, refresh rotation, and revocation with database and security tests.
5. Implement Auth token validation and RFC 9728 resource metadata.
6. Implement the trusted OAuth-to-Gate delegated HUMAN assertion contract.
7. Integrate MCP as a resource server; keep the existing SERVICE-to-Gate credential server-side.
8. Enable public OAuth only after end-to-end tests cover redirect validation, PKCE, replay, client authentication, refresh reuse, logout, revocation, audience binding, and dual-principal Gate authorization.

Each database change is a forward-only Flyway migration. Existing HUMAN and SERVICE tables, token formats, endpoints, and deployed clients remain compatible unless a separately reviewed migration explicitly changes them.

## Consequences

- HUMAN, SERVICE, and OAuth responsibilities do not conflict or duplicate one another.
- Client Secret belongs to the OAuth client registration when used by a confidential OAuth client; SERVICE client credentials remain separate.
- External MCP clients can eventually receive delegated HUMAN access without ever receiving a Framework SERVICE secret.
- OAuth consent does not become a substitute for Gate authorization.
- Public OAuth is not considered complete until the HUMAN browser login handoff and trusted delegated Gate context are implemented.
