# AI Development Contract — Plugin Runtime Administration

This file is a mandatory handoff contract for any AI or engineer modifying Plugin Runtime Administration.

## Purpose
Maintain a secure, predictable administrator-facing lifecycle surface over the existing first-party Plugin Runtime.

## Responsibility
Own the `SYS/PLUGIN` Gate administration actions for installation reads, enable, disable, cleanup retry and uninstall; coordinate existing installation, artifact, provider, Node lifecycle and Gate services.

Do not own the plugin package scanner, general Gate authorization engine, SYS/AUTH, publisher trust, third-party plugin sandboxing, upgrade/rollback, artifact GC, or multi-instance coordination.

## Architecture
- `framework-api` contains public plugin SPI/DTO contracts only.
- `framework-core` owns runtime implementation and persistence.
- `SYS/PLUGIN` is the only Framework-owned plugin administration Node.
- `PluginRuntimeCoordinator` orchestrates lifecycle; it must not become an HTTP controller or duplicate authorization policy.
- `PluginInstallationService` owns durable installation records and revision-guarded transitions.
- `PluginArtifactPipeline` / `PluginArtifactStore` / `PluginScanner` / `PluginProviderLoader` own immutable artifact verification and loading.
- `PluginNodeProvisioningService` and `PluginNodeLifecycleService` own stable contribution bindings and complete-set Node transitions.
- Gate and Auth publish/withdraw plugin contributions atomically within the process.
- PostgreSQL is durable source of truth; runtime handles, classloaders, Gate entries and invocation leases are process-local.

## Dependencies
Use existing Framework services and contracts. Do not introduce a second plugin registry, authorization engine, admin controller, event bus, scheduler, or generic workflow engine without a separate accepted ADR.

## Domain Rules
- A manifest declaration is not a service grant.
- Artifact SHA-256 proves integrity, not publisher identity.
- v1 accepts trusted first-party artifacts only.
- Artifacts are immutable and content-addressed; disable/uninstall never delete them.
- Installation records remain as audit history after uninstall.
- Every plugin contribution must be validated and published as a complete batch.
- Node lifecycle operations must target the complete bound Node set.
- A live external dependent blocks Node archival.
- ACTIVE durable state does not mean a runtime exists in this process; recovery is process-local.
- DISABLING is incomplete until Gate withdrawal, invocation drain, Node disable and provider close have succeeded.
- DISABLED means cleanup is complete.
- UNINSTALLING is retryable until Node archival and binding release are complete.
- After UNINSTALLING, the same pluginId may be restaged to STAGED for reinstall; stable Node IDs are reused.
- A timeout is pending, never success.
- Missing process-local runtime state is not proof that an operation completed.

## Security Rules
- Every external admin action is HUMAN-only, Framework-authorized and guarded again by `PlatformAdministratorGuard` in its handler.
- Privileged service methods also validate the authenticated context.
- Never accept actor identity, role ID, permission claims, arbitrary URL, local path, JAR bytes or artifact-store key from a request.
- Every mutation accepts expectedRevision and checks it before any side effect.
- Fail closed on stale revision, missing runtime evidence, dependency mismatch or partial state.
- Do not expose artifactKey, local filesystem paths, provider class names, classloader data or process-local runtime maps.
- Classloaders are not security sandboxes. Never claim third-party isolation.

## Implementation Guide
1. Read this contract, the module design and ADR-0004/0011/0013/0024/0025 before changing code.
2. Inspect the current coordinator, status transition map, installation persistence, Gate registrar, Node lifecycle and PostgreSQL tests.
3. Fix lifecycle correctness before exposing more actions.
4. Use per-plugin operation serialization; never hold a database transaction open during drain or classloader close.
5. Persist intent before external side effects; re-read and validate durable state after side-effect boundaries.
6. Keep Gate withdrawal before drain and provider close after successful drain.
7. Keep Node disable/archive complete-set and transactional.
8. Make retry and startup reconciliation idempotent.
9. Update action IDs, schemas, bootstrap grants, ADR and tests together.
10. Run targeted PostgreSQL integration tests and then the full Maven CI suite.

## Prohibited Patterns
- No arbitrary JAR upload or caller-controlled artifact locator.
- No direct status update to ACTIVE to implement enable.
- No reuse of startup recovery as a shortcut for enable without dependency checks.
- No provider close before invocation drain.
- No Node archival while durable ACTIVE runtime may still be callable.
- No swallowing cleanup exceptions or dropping a live RuntimeHandle after close failure.
- No global coordinator lock held across long drain waits.
- No actor identity supplied by caller.
- No broad compatibility wrappers, reflection-based escape hatches, hardcoded duplicate status/action catalogs, or new generic framework layers.
- No migrations unless a documented, tested requirement proves they are necessary.

## Test Strategy
- PostgreSQL integration tests for state/revision/concurrency and Node/binding atomicity.
- Gate tests for HUMAN requirement, Framework authorization, Platform Administrator guard and strict schemas.
- Runtime tests for atomic publication/withdrawal, drain timeout, close failure, retry and compensation.
- Restart tests for DISABLING and UNINSTALLING reconciliation.
- Dependency tests for enable order, missing/incompatible dependencies and full-set scan.
- Negative tests proving stale revisions cause zero side effects and missing runtime evidence fails closed.
- Full Maven test suite in CI after module-level tests pass.

## Completion Criteria
- Lifecycle Gate actions (`disable` / `cleanup.retry` / `uninstall` / `enable`) are implemented with revision guards and administrator checks.
- First-party `plugin.installation.install` / `releases.list` select only by pluginId+version from `framework.plugin.release-root`.
- Stale revisions cause no side effects; ACTIVE without process-local runtime fails closed.
- Provider close failure retains the pending cleanup handle.
- Admin outputs expose no internal artifact locator or runtime implementation detail.
- Remaining: DISABLING/UNINSTALLING startup reconciliation, per-plugin drain lock scope, durable cleanup-pending state.
- ADR-0025, module design, this contract, source and tests agree.
- CI is green and the final PR is merged.

## AI Handoff
Start by reading the module design and this contract. Do not ask the user to restate accepted architecture. Do not implement a single method in isolation. Complete the lifecycle correctness foundation, then the Gate action surface, then module-level verification and documentation closeout. Report only verified outcomes and remaining decisions.
