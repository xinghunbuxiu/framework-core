# ADR-0023: Deployment-bound SERVICE token audience

- Status: Accepted; implementation pending
- Date: 2026-12-15
- Scope: Framework Core SERVICE access tokens and Gate authentication boundary
- Related: ADR-0020 (Gate-bound delegated HUMAN assertions)

## Context

Framework SERVICE access tokens are signed JWTs carrying the SERVICE credential, App, App Instance, Service Identity, and revision bindings. Validation checks the signature, issuer, token-use, time claims, and current database-backed credential/principal state.

The current SERVICE token contract does not carry or validate an `aud` claim. Consequently, if two independently deployed Framework Core environments are mistakenly configured with the same HMAC signing secret, a still-valid SERVICE token minted by one deployment is not cryptographically distinguished from a token intended for the other deployment. Database-backed credential checks reduce the practical impact, but they are not a substitute for an explicit deployment boundary.

ADR-0020 already established `FRAMEWORK_AUTH_GATE_AUDIENCE_URI` as the exact audience for delegated HUMAN assertions. Creating a second audience setting for SERVICE tokens would duplicate the deployment identity and risk inconsistent configuration between the two Gate authentication paths.

## Decision

1. Every SERVICE access token MUST include an `aud` claim whose value is exactly the configured `framework.auth.gate-audience-uri` (`FRAMEWORK_AUTH_GATE_AUDIENCE_URI`).
2. SERVICE token validation MUST require the configured audience and compare the token audience exactly. Missing configuration, blank configuration, missing `aud`, malformed audience, or any mismatch MUST fail closed. No wildcard, inferred default, or compatibility fallback is permitted.
3. The existing `FRAMEWORK_AUTH_GATE_AUDIENCE_URI` setting is shared by SERVICE access tokens and delegated HUMAN assertions. It becomes required configuration for a running Framework Core deployment; invalid or absent configuration MUST prevent startup rather than leaving one authentication path partially configured.
4. Each independent Framework Core deployment MUST use its own stable, canonical audience URI. Two deployments MUST NOT share an audience value. The value identifies the intended Gate deployment; it is not an OAuth resource URI and must not be silently derived from a request Host header.
5. Each deployment MUST also use its own high-entropy SERVICE token signing secret. Audience validation is defense in depth and does not replace key separation or secure secret management.
6. Existing SERVICE tokens without an `aud` claim are invalid under the new contract. The current SERVICE token lifetime is short (300 seconds); after rollout, clients must obtain new tokens. No legacy-token acceptance window or dual-validation mode will be introduced.
7. Existing online validation remains mandatory after JWT validation: Core must continue to re-check the current credential, App, App Instance, Service Identity, relation bindings, lifecycle state, and relevant revisions. Audience validation supplements but does not replace these checks.
8. Issuer remains the fixed Framework Core issuer (`framework-core`). It is not made deployment-configurable as a substitute for audience validation.

## Implementation requirements

The implementation change MUST:

- Add the configured exact audience to newly issued SERVICE JWTs.
- Reject tokens with absent, non-matching, or invalid audience values before accepting the SERVICE principal.
- Fail application startup when `FRAMEWORK_AUTH_GATE_AUDIENCE_URI` is absent or blank, and update every affected Spring test context with an explicit test audience.
- Add regression coverage for correct audience acceptance, missing audience rejection, wrong audience rejection, and configuration validation.
- Add a cross-deployment regression test in which two SERVICE token validators share the same test signing key but have different configured audiences; a token issued for deployment A MUST be rejected by deployment B.
- Preserve and rerun existing credential revocation, App suspension, relation removal, and revision invalidation tests.
- Update the Core deployment runbook, root README, and Framework MCP deployment documentation to explain the required per-deployment audience and independent signing-secret requirements.
- Avoid database migrations: this is a JWT contract and configuration validation change, not a persisted data-model change.

## Rollout and compatibility

This change is intentionally fail-closed. Before upgrading a deployment, its operator must configure a stable unique `FRAMEWORK_AUTH_GATE_AUDIENCE_URI` and an independent SERVICE token signing secret. On upgrade, previously issued SERVICE tokens without `aud` will be rejected; MCP or other SERVICE clients must request fresh tokens. No database data migration is required.

The supported v1 topology currently deploys one active Core instance. This ADR does not authorize horizontal Core scale-out; it defines the deployment identity boundary needed when separate independent Core deployments exist.

## Acceptance

- Every issued SERVICE token contains the exact configured Gate audience.
- Only a token whose audience exactly matches the receiving deployment can pass JWT audience validation.
- A token from deployment A is rejected by deployment B even when both test validators intentionally share the same HMAC key.
- Missing or blank audience configuration prevents Core startup.
- Tokens without an audience and tokens with a wrong audience are rejected without fallback.
- Existing online credential/principal/revision checks and their lifecycle regression tests remain intact.
- CI verifies fresh PostgreSQL migration/code generation and the complete Core and MCP test suites; no production deployment is implied by merge.
