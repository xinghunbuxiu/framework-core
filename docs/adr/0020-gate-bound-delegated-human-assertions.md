# ADR-0020: Gate-bound delegated HUMAN assertions

- Status: Implemented; CI #1350 passed
- Date: 2026-12-15
- Scope: Framework Core Auth, Gate invocation, and Framework MCP adapter
- Replaces: the former behavior where `/oauth/delegate-human` returned an ordinary `human_access` token

## Context

The former MCP handoff minted an ordinary HUMAN access JWT and sent it through `X-Human-Authorization`. That erased the distinction between a HUMAN directly authenticating and a trusted SERVICE acting under an OAuth-authorized HUMAN session. A JWT `jti` alone did not prevent replay.

Delegation is now an explicit transport, token, and Gate authentication contract. It does not replace the Gate action authorization decision.

## Decision and implementation

### 1. Dedicated assertion contract

Core issues a signed JWT with:
- `iss=framework-core`;
- `token_use=delegated_human`;
- exact `aud` equal to `FRAMEWORK_AUTH_GATE_AUDIENCE_URI`;
- `sub` HUMAN identity Node ID and `sid` HUMAN Session ID;
- `cid` HUMAN credential ID, `cr` credential revision, and `hr` identity revision;
- `service_client_id` and `service_node_id` binding it to the authenticated SERVICE caller;
- `oauth_access_token_id`, `grant_id`, `oauth_client_id`, and exact `resource` binding it to the source OAuth authorization;
- `iat`, 30-second `exp`, and UUID `jti`.

The Gate audience setting is optional at startup. If absent or blank, assertion issuance and consumption fail closed with HTTP 503; Core startup and ordinary HUMAN authentication remain available. No default or wildcard audience is inferred.

### 2. Persisted one-time consumption

Migration V50 adds `fw_auth_gate_delegated_human_assertion`. It stores the SHA-256 hash of the complete assertion and its identifiers/bindings, issue/expiry timestamps, correlation ID, and `consumed_at`. It never stores the raw JWT or OAuth access-token value.

Gate consumption performs an atomic compare-and-set update requiring the matching assertion hash/JTI, audience, SERVICE client/Node, HUMAN identity/Session/credential, OAuth Access Token/Grant/Client, unexpired state, and `consumed_at IS NULL`. Before consumption, Core revalidates the source OAuth authorization, exact resource, `mcp:tools` scope, HUMAN Session, credential, and identity revision state.

The source HUMAN Session is locked before the OAuth access-token row, matching the session-first lock order used by OAuth refresh and revocation. The atomic update allows at most one concurrent consumer. `consume` uses `REQUIRES_NEW`, so its successful consumption commits before the Gate business handler runs. A downstream business rollback cannot restore the assertion.

### 3. Transport and Gate boundary

- MCP sends delegated assertions only as `X-Delegated-Human-Authorization`.
- Direct HUMAN credentials continue to use `X-Human-Authorization` and `token_use=human_access`.
- Both HUMAN headers together are rejected.
- Delegated assertions are accepted only for actions requiring both SERVICE and HUMAN authentication and only with a valid matching SERVICE principal.
- Delegation is rejected for HUMAN-only actions.
- There is no fallback between the two token types.
- Direct HUMAN Gate authentication remains unchanged.

### 4. Cache and secret handling

`/oauth/introspect` and `/oauth/delegate-human` return `Cache-Control: no-store` and `Pragma: no-cache`. Assertions and OAuth token values are not written to application logs or persisted in raw form. The assertion is signed with the Core token-signing key and distinguished by its dedicated token-use claim and validation path.

### 5. Runtime authorization and audit boundary

The V50 assertion row is the operational lifecycle record: it contains JTI, principal/source bindings, correlation ID, issue/expiry times, and the successful consumption timestamp. Gate's existing runtime security-decision event records accepted/rejected authentication decisions with request correlation and action context. Runtime events do not contain JTI, assertion hashes, or token values.

This is not a WORM audit system. Automatic expiry-row cleanup/retention is not implemented yet; the expiry index supports a future bounded cleanup operation. General audit retention/export/WORM remains separate.

## CI evidence

GitHub Actions run #1350 / `49477010764` passed on 2026-12-15:
- 358 Core tests + 19 MCP tests = 377 total;
- zero failures, zero errors, zero skipped;
- Flyway migration through V50 and jOOQ Codegen from fresh PostgreSQL 16;
- generated schema baseline verification/upload and diagnostic plugin packaging;
- PostgreSQL tests cover sequential and concurrent replay (exactly one winner), wrong SERVICE binding, and consumption surviving an outer business-transaction rollback;
- unit/security tests cover wrong audience, issuer, token use, signature, expiry, malformed JTI, missing audience configuration, dual HUMAN headers, HUMAN-only action rejection, and preservation of direct HUMAN authentication.

## Remaining acceptance

1. Live browser + MCP + Gate smoke against an isolated deployed Core/MCP environment has not been performed.
2. Automatic cleanup/retention for expired assertion rows is not implemented.
3. The assertion prevents replay of the delegated Gate assertion; it does not claim to prevent replay of the underlying OAuth access token at the OAuth resource.
4. General audit retention/export/WORM remains out of scope for this ADR.

## Consequences

A new assertion must be issued for each HUMAN-required MCP invocation. This adds a database write/read path but makes delegated identity explicit, binds it to the authenticated SERVICE and current OAuth/HUMAN state, and enforces one-time consumption. Existing Gate policy and action authorization remain the final business permission checks.
