# Plugin Runtime Administration — Module Design

- Status: Design baseline for implementation
- Date: 2026-12-16
- Repository: `xinghunbuxiu/framework-core`
- Owning Node: `SYS/PLUGIN`
- Related decisions: ADR-0004, ADR-0011, ADR-0013, ADR-0024, ADR-0025, ADR-0085, ADR-0090

## 1. Purpose and scope

Deliver one coherent, administrator-facing lifecycle management capability for trusted first-party plugins. The module is a management surface over the existing Plugin Runtime; it is not a second runtime, package manager, authorization subsystem, or arbitrary artifact upload API.

The module owns:
- administrator-only installation inventory and detail;
- dependency-aware enablement of an already installed, verified artifact;
- disable with Gate withdrawal and invocation draining;
- retryable cleanup;
- uninstall with Node archival and binding release;
- restart reconciliation for interrupted lifecycle operations;
- stable action contracts, operational outcomes, and AI-maintainable module documentation.

The module owns first-party publisher **public** key trust registration (ADR-0090)
alongside install/lifecycle Gates. It does **not** own:
- private key custody, marketplace or third-party trust models;
- arbitrary JAR upload, caller-supplied path/URL/artifact key, or remote artifact fetching;
- upgrade/rollback orchestration or artifact garbage collection;
- multi-instance runtime coordination;
- generic admin HTTP controllers or a second plugin-management Node.

First-party install uses `framework.plugin.release-root` and Gate actions that select by pluginId/version only. Do not accept artifact location or bytes from a caller.

## 2. Capability tree

These are design/ownership Nodes, not mandatory Maven modules.

### 2.1 Plugin Identity & Installation
- Stable pluginId and semantic pluginVersion.
- Immutable artifact identity: SHA-256 and content-addressed artifact key.
- Durable installation record and monotonically increasing revision.
- Installation inventory uses pluginId keyset pagination, bounded page size.
- Public administration DTOs must not expose artifactKey, filesystem paths, classloader details, or provider implementation names.

### 2.2 Artifact Verification
- Reuse PluginArtifactPipeline, PluginArtifactStore, PluginScanner and PluginProviderLoader.
- Only server-configured persistent artifact storage is accepted.
- Verify stored bytes against installation digest immediately before provider loading.
- Scan the complete dependency set before any provider is loaded.
- SHA-256 means integrity only; it is not publisher authentication.
- Keep the artifact store immutable; uninstall does not delete artifacts.

### 2.3 Runtime Lifecycle
- Enable: verify target artifact and dependency graph, ensure dependencies are active, reconstruct provider, validate contribution identity, transition Nodes and installation, publish complete Gate batch, then retain runtime handle.
- Disable: transition ACTIVE → DISABLING before withdrawing Gate, drain all admitted invocations, disable the complete bound Node set, close provider/classloader, then transition DISABLING → DISABLED.
- Cleanup retry: resume only a known pending operation; never report completion on timeout or missing runtime evidence.
- Uninstall: ensure runtime is disabled and cleanup complete, transition to UNINSTALLING, archive all bound Nodes and release bindings atomically, retain installation audit record and immutable artifact.
- Reinstall after UNINSTALLING: `plugin.installation.install` / `installFromRelease` restages the same pluginId (`UNINSTALLING` → `STAGED`), rebinds RELEASED contributions, restores ARCHIVED Nodes to PENDING, then runs the normal install pipeline. Previous artifacts remain content-addressed and immutable.
- Startup reconciliation: recover ACTIVE installations in dependency order; finish interrupted DISABLING and UNINSTALLING operations without exposing a partial runtime.
- Shutdown: withdraw local Gate entries and drain/close process-local providers, but preserve durable ACTIVE state for next-process recovery.

### 2.4 Authorization & Gate Administration
- `SYS/PLUGIN` remains the sole management Node.
- All externally callable operations require HUMAN identity and Framework authorization.
- Every handler repeats PlatformAdministratorGuard.
- Mutating actions require expectedRevision; never accept actor identity, role ID, Node ID, or permission claims from input.
- Service methods performing privileged operations also enforce PlatformAdministratorGuard with the authenticated Gate context.
- Grant administration remains separate and unchanged.

### 2.5 Operational Results & Audit
- Distinguish completed, pending-drain, conflict, and failed outcomes.
- A drain timeout is pending, not success.
- Durable installation status and revision are the lifecycle source of truth.
- Gate invocation audit remains the request-level audit path; do not invent a second audit store in this module.
- If an operation-level actor/event audit is required beyond current framework audit facilities, decide it explicitly before adding schema.

### 2.6 AI Development Contract
- This design and the paired AI contract are maintained with implementation changes.
- Every lifecycle action, state transition, dependency, security invariant and failure path must map to implementation and tests.
- Update the docs in the same change that alters behavior.

## 3. State model

Persisted states currently are:
`STAGED → PROVISIONED → STARTED → ACTIVE → DISABLING → DISABLED`
with failure and uninstall branches:
- STAGED / PROVISIONED / STARTED / ACTIVE / DISABLING / DISABLED → FAILED where explicitly permitted by the failure policy;
- STAGED / PROVISIONED / STARTED / ACTIVE / DISABLING / DISABLED / FAILED → UNINSTALLING;
- DISABLED → STARTED is reserved for explicit enable orchestration and must not be used as a shortcut;
- UNINSTALLING → STAGED for first-party reinstall of the same pluginId.

Required semantics:
- ACTIVE means the durable installation is eligible for recovery; process-local runtime availability is not persisted.
- DISABLING means no new Gate calls may be admitted and cleanup is not yet confirmed complete.
- DISABLED means all local runtime resources are closed and all bound Nodes are DISABLED.
- UNINSTALLING means the plugin is no longer callable and archival may need idempotent completion.
- FAILED must not be used to hide a still-open runtime handle or to discard retryable cleanup state.

Do not add a new persisted status until existing statuses cannot express the lifecycle truth. Prefer explicit failure codes and revision increments where a same-status operational update is required.

## 4. Lifecycle invariants

1. No plugin contribution is callable before the complete contribution set is validated and atomically published.
2. Gate withdrawal precedes invocation draining; provider close follows successful drain.
3. A provider/classloader is never closed while any admitted invocation is running.
4. Node state changes apply to the complete bound Node set in one database transaction.
5. Node archival and binding release are atomic; live external dependents block uninstall.
6. Installation state transitions are row-locked and revision-guarded.
7. Gate inputs never control filesystem paths, artifact keys, JAR bytes, or arbitrary URLs.
8. Every administrative operation is HUMAN + Framework-authorized + Platform-Administrator-guarded.
9. A stale expectedRevision never starts or completes a mutating operation.
10. Single-active-Core is a hard v1 deployment constraint; process-local maps are not distributed coordination.
11. Runtime recovery scans and validates the full active dependency set before publishing any plugin.
12. No artifact is deleted by disable or uninstall.

## 5. Gate action contract

Implemented actions:
- `plugin.installation.list`: HUMAN, Framework authorization, Platform Administrator; limit 1–100, pluginId keyset cursor.
- `plugin.installation.get`: HUMAN, Framework authorization, Platform Administrator; exact pluginId.
- `plugin.runtime.disable`: pluginId + expectedRevision. Returns `COMPLETED`/`PENDING`, current status/revision.
- `plugin.runtime.cleanup.retry`: pluginId + expectedRevision. Retries retained cleanup; close failure keeps the handle.
- `plugin.installation.uninstall`: pluginId + expectedRevision. Requires DISABLED/FAILED/UNINSTALLING; checks dependents before UNINSTALLING; ACTIVE without runtime fails closed.
- `plugin.runtime.enable`: pluginId + expectedRevision. Only DISABLED; dependency-aware durable artifact scan; DISABLED → STARTED → ACTIVE with atomic Gate publication. Requires `framework.plugin.enabled` artifact pipeline configuration.
- `plugin.installation.releases.list`: lists verified first-party releases from `framework.plugin.release-root` (pluginId, pluginVersion, artifactSha256 only).
- `plugin.installation.install`: pluginId + pluginVersion. Installs from the configured release root; never accepts path/URL/JAR/artifactKey from the caller. Dependencies must already be ACTIVE in-process.
- `plugin.docs.list`: SERVICE + Framework authorization; installed pluginId → packaged doc names (`README.md`, `AI_CONTRACT.md`).
- `plugin.docs.get`: SERVICE + Framework authorization; returns UTF-8 content from the verified artifact (max 256KiB); no filesystem paths.

All actions:
- use strict JSON schemas with `additionalProperties:false`;
- derive output schemas from centralized status/outcome codes, not duplicated literals;
- do not accept caller identity or artifact location;
- expose no internal artifact key, filesystem path, provider class, classloader, or process-local map content.

## 6. Failure and compensation matrix

| Failure point | Required durable/runtime result | Retry/recovery behavior |
|---|---|---|
| Artifact verification or dependency scan | No runtime published; existing installation unchanged | Correct artifact/source and retry |
| Provider load/start before publication | No Gate exposure; compensate Nodes and close provider | Retain cleanup handle if close/drain incomplete |
| Node activation or installation transition | No partial Gate exposure; compensate the full Node set | Persist failure; retain any resource requiring cleanup |
| Gate batch publication | Atomic all-or-none | Compensate and verify no partial registration |
| Disable drain timeout/interruption | DISABLING; Gate withdrawn; provider remains open; Nodes not falsely reported DISABLED | Retry drain/cleanup |
| Node disable failure | DISABLING; retain provider handle and pending operation | Retry idempotently |
| Provider close failure | DISABLING or explicit cleanup-pending representation; retain handle for retry; do not silently discard it | Retry close; restart reconciliation after process exit |
| Uninstall blocked by live dependents | UNINSTALLING may remain retryable only if transition is designed for this; otherwise check dependents before transition | Resolve dependent Nodes, then retry |
| Process restart during DISABLING | No old process-local invocations survive once prior process is fenced/stopped | Reconcile Nodes and finalize DISABLED |
| Process restart during UNINSTALLING | Plugin remains unavailable | Idempotently archive Nodes/release bindings |
| Stale revision | No side effects | Caller refreshes current installation |
| Missing runtime handle while durable ACTIVE | Fail closed; do not archive or mark disabled | Recovery/reconciliation required |

## 7. Concurrency and transaction policy

- PostgreSQL is authoritative for installation status/revision and Node/binding state.
- Use per-plugin operation serialization in the single process; do not hold a global coordinator monitor across a potentially 30-second drain.
- Every externally initiated mutation carries expectedRevision and validates it before the first side effect.
- Durable state transition occurs before Gate withdrawal for disable, so the durable intent is visible before cleanup begins.
- Node-set changes use the existing transactional, complete-bound-set methods.
- Do not hold a database transaction open while waiting for Gate invocations to drain or closing a classloader.
- Re-read durable state after each external side-effect boundary; reject unexpected status/revision.
- Idempotent retries must distinguish “already completed” from “operation not found”; never treat absence of a process-local handle as proof that cleanup completed.

## 8. Remaining follow-ups

Resolved in the lifecycle administration surface:
1. Administrator mutations accept `expectedRevision` and reject stale intent before side effects.
2. Provider close failure retains the pending cleanup handle and does not claim DISABLED/FAILED.
3. ACTIVE without a process-local runtime fails closed on uninstall; uninstall requires prior disable.
4. External dependents are checked before transitioning to UNINSTALLING.

Still open:
5. Startup recovery still focuses on ACTIVE installations. Interrupted DISABLING and UNINSTALLING need explicit idempotent reconciliation.
6. Coordinator lifecycle methods remain instance-synchronized; long drains can block unrelated plugins.
7. Cleanup-pending evidence is still process-local (`pendingCleanup`); restart loses that handle.
8. Reinstall after uninstall remains blocked while the durable installation audit row still exists for that pluginId.

## 9. Test matrix and acceptance criteria

### Authorization
- Platform Administrator HUMAN can invoke every lifecycle action.
- Non-administrator HUMAN receives forbidden.
- SERVICE, anonymous, and caller-supplied identity attempts are rejected.
- Direct privileged service invocation without an authenticated administrator context is rejected.

### State and concurrency
- Every legal and illegal transition is covered.
- Stale expectedRevision causes zero Gate, Node, provider, or artifact side effects.
- Concurrent disable/retry/uninstall/enable requests serialize per plugin and cannot double-close or archive partially.
- A missing runtime handle with ACTIVE state fails closed.

### Runtime behavior
- Disable withdraws all Gate entries before waiting for invocations.
- Drain timeout leaves provider open and operation pending.
- Retry completes only after drain; provider closes once; all Nodes become DISABLED.
- Close failure retains retryability and does not lose the handle.
- Uninstall archives all bound Nodes and releases all bindings atomically.
- External dependents block archive without leaving an unrecoverable state.
- Enable verifies artifact digest and full dependency graph before provider load; dependency order is respected; publication is atomic.
- Failed enable compensates without exposing a partial plugin.
- Startup reconciliation handles ACTIVE, DISABLING and UNINSTALLING deterministically.
- Restart recovery never trusts a stale process-local runtime claim.

### Contracts and operations
- Gate schemas are strict and output enums are sourced from canonical code definitions.
- List pagination is deterministic and bounded.
- Sensitive artifactKey/path/provider internals are absent from all admin DTOs.
- CI runs module tests and the full Maven test suite.
- ADR-0025 and this design/AI contract match the shipped behavior.

## 10. Delivery boundaries

Implement as one cohesive lifecycle-management capability, but preserve meaningful safety boundaries:
1. **Lifecycle correctness foundation**: coordinator cleanup/revision/reconciliation/concurrency fixes and tests.
2. **Administrator Gate surface**: disable/retry/uninstall/enable actions, exact Platform Administrator grants, schemas and authorization tests.
3. **Module closeout**: docs, AI contract, full tests and CI.

Do not mix publisher signatures, arbitrary artifact ingestion, multi-instance coordination, upgrade/rollback or GC into this module. Do not add a database migration unless a demonstrated state/audit requirement cannot be represented by current schema.
