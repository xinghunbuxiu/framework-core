# ADR-0020: Gate-bound delegated HUMAN assertions

- Status: Implemented; awaiting CI acceptance
- Date: 2026-12-15
- Scope: Framework Core Auth, Gate invocation, and Framework MCP adapter
- Supersedes: the implicit behavior where `/oauth/delegate-human` returns an ordinary `human_access` token

## Context

The current MCP adapter authenticates its OAuth access token, asks Core `POST /oauth/delegate-human` for a short-lived HUMAN bearer, and sends that bearer to Gate as `X-Human-Authorization`. Core currently mints the delegated bearer through the ordinary HUMAN access-token issuer. Consequently the token has `token_use=human_access`, has no Gate audience, and is accepted by the ordinary HUMAN validation path. The token is not distinguishable from a HUMAN browser/API bearer and its JWT `jti` does not prevent replay.

Delegation is a different security operation from a HUMAN directly presenting their own access token. It must be explicit at the transport, token, and Gate authorization boundaries.

## Decision

### 1. Dedicated assertion contract

A delegated assertion is a distinct signed JWT with:
- `iss=framework-core`;
- `token_use=delegated_human`;
- exact configured `aud` equal to `FRAMEWORK_AUTH_GATE_AUDIENCE_URI`;
- `sub` HUMAN identity Node ID and `sid` active HUMAN Session ID;
- `cid` HUMAN credential ID and the credential/identity revision snapshots;
- `service_client_id` and `service_node_id` binding the assertion to the authenticated SERVICE caller;
- `oauth_access_token_id` and `grant_id` binding it to the OAuth authorization that enabled delegation;
- `iat`, short `exp`, and random `jti`.

The Gate audience setting is optional at process startup so unrelated Framework deployments do not need delegation configured. If it is absent, delegation issuance and validation fail closed; no default audience is inferred and no wildcard is accepted.

### 2. Server-side one-time consumption

A persisted assertion record stores only the SHA-256 hash of the complete JWT plus its IDs/bindings, expiry, and consumption timestamp. It never stores the raw JWT or OAuth access-token value.

Gate validation atomically changes `consumed_at` from NULL to the current database time, conditioned on:
- matching assertion hash and JTI;
- unexpired and unconsumed state;
- configured Gate audience;
- authenticated SERVICE client ID and Node ID matching the assertion;
- assertion HUMAN, Session, OAuth access-token, and Grant bindings matching persisted records;
- the source OAuth access token, Grant, Client, HUMAN Session, credential, and identity still being active and within expiry/revision bounds.

A concurrent replay can win at most once. A `jti` claim without this persisted compare-and-set is not considered replay protection. The consume transaction commits independently before Gate invokes the business handler, so a downstream business failure cannot make the same assertion reusable. A client must request a fresh assertion for each invocation.

### 3. Separate transport and Gate contract

- MCP obtains a delegated assertion from Core and sends it only as `X-Delegated-Human-Authorization`.
- Ordinary HUMAN credentials continue to use `X-Human-Authorization` and `token_use=human_access`.
- The two HUMAN headers are mutually exclusive. Supplying both is rejected.
- A delegated assertion is accepted only when the action requires both SERVICE and HUMAN authentication. It is rejected for HUMAN-only actions and without a valid SERVICE principal.
- Direct HUMAN Gate invocations remain unchanged.
- Gate never falls back from a failed delegated assertion to ordinary HUMAN validation, or vice versa.

### 4. Source OAuth authorization remains authoritative

Issuance and Gate consumption both revalidate the source OAuth access token against its current database state and exact resource URI. Grant, OAuth Client, source access token, HUMAN Session, credential and identity must remain active and unexpired; credential and identity revisions must match the Session snapshots; the source token must still carry `mcp:tools`.

The source access-token and Grant row identifiers are included in the assertion record/claims. Raw OAuth tokens are never placed in claims, logs, or audit events.

### 5. Audit and operational behavior

Issue and successful one-time consumption are separately observable security events. Events include correlation ID, SERVICE identity, HUMAN identity, Session, OAuth Client/Grant IDs, assertion JTI, outcome, and reason code; they exclude JWT and OAuth token values/hashes. Consumption is not a business authorization grant: the existing Gate Auth policy and action authorization still run after authentication.

## Required negative and concurrency tests

1. Ordinary `human_access` cannot be submitted through the delegated header.
2. `delegated_human` cannot be submitted through the ordinary HUMAN header.
3. Wrong/missing audience, issuer, token use, signature, expiry, or JTI is rejected.
4. Wrong SERVICE client or SERVICE Node is rejected.
5. Wrong HUMAN, Session, OAuth access-token, Grant, or resource binding is rejected.
6. Revoked/expired source OAuth token, Grant, OAuth Client, Session, credential, or identity is rejected.
7. Missing `mcp:tools` scope is rejected.
8. Both HUMAN headers, neither required credential, and delegation on a HUMAN-only action are rejected.
9. A delegated assertion is accepted once; sequential and concurrent replay attempts are rejected.
10. A failed business handler does not restore the consumed assertion.
11. Ordinary direct HUMAN Gate authentication remains accepted and behaviorally unchanged.
12. With no configured Gate audience, issuance and delegated validation fail closed without preventing Framework startup or ordinary HUMAN authentication.

## Migration and compatibility

The existing `/oauth/delegate-human` endpoint and MCP transport are changed together in the same release. No compatibility fallback to ordinary HUMAN access tokens is retained. Existing clients must use the new delegated header; the MCP adapter is updated in lockstep. The new persistence table is introduced through Flyway and jOOQ Codegen; generated sources and the single schema baseline are CI-owned.

## Consequences

Delegated assertions are intentionally one-shot and require one issuance call per Gate invocation. This adds a database write/read path but provides enforceable replay protection and explicit principal binding. It does not claim to prevent replay of the underlying OAuth access token at the OAuth resource itself; it prevents reuse of the delegated Gate assertion. Existing Gate authorization remains the final business permission decision.
