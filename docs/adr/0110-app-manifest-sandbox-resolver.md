# ADR-0110: App Manifest sandbox resolver for App DX

- Status: Accepted
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0010, ADR-0109, DELIVERY_CONTROL APP-01

## Context

Production App authorization requires a trusted registry-backed
`AppManifestResolver`. Until that adapter exists, App Gate paths fail closed
(`503`), which blocks newcomers and third-party App teams from completing the
APP_AUTHORING journey on isolated deployments.

An opt-in test bean already existed
(`framework.auth.test-app-manifest-resolver.enabled`) but was under-documented,
unnamed for App DX, and could not simulate **per-App permission sets** for
multi-App institutions.

## Decision

1. Treat the opt-in resolver as the **App Manifest sandbox** (dev/isolated only):
   - Primary flag: `framework.auth.app-manifest-sandbox.enabled=true`
   - Legacy alias: `framework.auth.test-app-manifest-resolver.enabled=true` (same bean)
2. Modes:
   - **Open** (default when enabled, no file): every App Node resolves to a snapshot
     whose permissions = `{auth.app-action-request.submit}` ∪ all currently registered
     EXTERNAL Gate action ids; version `sandbox-1`; fixed sandbox hash.
   - **File** (`framework.auth.app-manifest-sandbox.manifest-file`): JSON maps
     `appNodeId` → version / sha256 / permissions. Unknown App → empty (fail closed
     for that App). Optional `includeAllExternalActions` per entry or globally.
3. Startup MUST log a prominent WARN that sandbox is not production and must be off
   in prod.
4. Production remains: no bean → fail closed; never enable sandbox by default.
5. Document the path in `APP_AUTHORING.md` and `FRAMEWORK_TEST_ENVIRONMENT.md`.

## Non-goals

- Replacing the authoritative App registry
- Auto-approving `APP.GRANTS_ACTION`
- Shipping sandbox enabled in production profiles

## Consequences

- Newcomers can complete request/grant/invoke loops on isolated Core without waiting
  for `ai_business` registry.
- Multi-App permission isolation can be rehearsed via the file mode before production
  Manifests exist.
