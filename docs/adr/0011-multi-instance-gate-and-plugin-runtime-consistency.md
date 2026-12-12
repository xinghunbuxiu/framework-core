# ADR-0011: Multi-instance Gate and plugin runtime consistency

- Status: Accepted
- Date: 2026-12-12
- Scope: Gate registration, plugin lifecycle, and multi-instance runtime safety

## Context

The current implementation has three distinct state domains:

1. PostgreSQL stores plugin installation state and revision.
2. Each Framework process owns an in-memory Gate snapshot and invocation leases.
3. Plugin JARs are stored under a configured local filesystem path.

Startup recovery rebuilds one process from ACTIVE installation records. It does not propagate a lifecycle change to already-running peers. A process-local invocation lease cannot prove that another process has stopped admitting calls or drained its in-flight calls. A shared PostgreSQL database alone therefore does not make the runtime multi-instance safe.

## Decisions

### 1. Keep durable intent separate from process-local execution

- PostgreSQL remains authoritative for plugin installation lifecycle and revision.
- Gate handlers, classloaders, provider instances, and invocation leases remain process-local.
- Never persist a claim that a process-local handler or classloader exists.
- Each Framework instance must independently load and publish the same verified ACTIVE plugin artifact set.

### 2. Plugin artifacts must be shared and immutable

- The current local filesystem artifact root is a single-instance deployment constraint.
- Multi-instance mode requires one shared artifact-store implementation accessible to every Framework instance.
- Artifact identity remains SHA-256; a stored object is immutable and verified against the installation record before loading.
- A local path is not a distributed artifact-store contract. Do not enable multi-instance mode by merely pointing multiple processes at PostgreSQL.

### 3. Lifecycle changes require durable propagation

- Plugin lifecycle transitions must produce durable, ordered change records in the same database transaction as the state transition.
- Each process consumes changes independently and tracks its own applied position.
- A process must reconcile from authoritative installation state after startup and after a detected gap; event delivery is a wake-up/change signal, not the source of truth.
- A process must not publish an artifact whose installation revision/status no longer matches the authoritative record.

### 4. Disable and uninstall require cross-instance draining

- A local Gate unregister/drain only accounts for calls admitted by that process.
- Each process must register its runtime participation and acquire/release invocation leases in durable shared state, scoped to the plugin installation revision and instance identity.
- Transition to DISABLING first prevents new distributed admissions. Every participating instance must observe that transition, reject new calls, unregister local Gate entries, and drain local calls.
- The coordinator may close providers and complete DISABLED/UNINSTALLING only after all live participating instances have acknowledged the revision and have zero in-flight leases.
- Instance liveness and lease ownership must be explicit and bounded by a documented heartbeat/expiry contract. Expiry must not silently declare an instance dead while it can still serve traffic; deployment orchestration must fence terminated instances.
- If an instance cannot be proven stopped or drained, lifecycle completion fails closed and retains cleanup state.

### 5. Gate registration remains atomic within each process

- Existing immutable snapshot publication remains the process-local atomic boundary for Gate and Auth projections.
- A process publishes a complete verified plugin contribution batch only after provider startup and Node binding validation.
- A process removes local visibility before draining local calls.
- External/internal exposure remains an invocation-boundary rule, independent of multi-instance propagation.

## Consequences

- GATE-01 is not complete with the current implementation.
- The current local artifact store and process-local invocation leases are valid single-instance foundations, not multi-instance guarantees.
- Do not add a polling-only solution, a process-global static registry, or a database flag claiming that all instances have loaded a plugin.
- The next implementation must introduce, in order: a shared immutable artifact-store port and production adapter; transactional lifecycle change records; per-instance runtime participation and distributed invocation leases; reconciliation and restart recovery; PostgreSQL tests with two independently constructed runtime instances.
- Acceptance must prove install visibility on a second instance, disable admission closure on both instances, refusal to complete disable while either instance has an in-flight call, completion after both drain, restart reconciliation, and stale-revision rejection.
- Until that acceptance suite passes, multi-instance deployment is unsupported. No production deployment is implied by this ADR.
