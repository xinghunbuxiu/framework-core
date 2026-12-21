# ADR-0071: Selective first-party plugin release assembly (REL-01)

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0004, ADR-0025, ADR-0013

## Context

Deployments should install only the first-party plugins they need. Release-root
scan already fail-closes on missing/incompatible declared JAR dependencies and
orders dependents after dependencies. Operators still lacked a reproducible way
to **assemble** a minimal release-root from a larger trusted catalog and prove
the subset is self-consistent before Core install/recovery.

## Decision

1. A trusted **catalog** directory holds verified first-party JARs + `.sha256`
   sidecars (same layout as `framework.plugin.release-root`).
2. A **selection** is an explicit list of `pluginId` values the deployment wants.
3. `SelectiveReleasePlanner` expands the selection with transitive
   `plugin.json` `dependencies`, fails closed if any required plugin is absent
   from the catalog or version-incompatible, and returns dependency order
   (dependencies before dependents).
4. `SelectiveReleaseAssembler` copies only the planned artifacts (JAR + sidecar)
   into a target release-root, then re-scans that root with `PluginScanner` so
   incomplete/broken assemblies never ship silently. Re-scan verification is by
   **pluginId set + digests** (planner selection order may differ from scanner
   filename/topo order when plugins have no JAR edges).
5. Operator entry: `scripts/assemble-selective-release.sh` builds chosen modules
   into a catalog (or uses an existing catalog) and assembles the target root.
6. Runtime install/enable rules are unchanged: dependencies must already be
   ACTIVE in-process; this ADR only covers **artifact assembly**.

## Non-goals

- Automatic Gate install/enable of the assembled set
- Third-party marketplace selection
- Multi-instance shared artifact stores
- Treating Host SPI composition (e.g. Scheduler→Event) as JAR `dependencies`

## Consequences

- Operators can reproduce a minimal Core + plugin release-root.
- Missing/incompatible declared plugin deps fail at plan or assemble-scan time.
- Empty selection yields an empty release-root (Core-only); that remains valid.
- Assemble also writes `release-manifest.json` provenance (ADR-0075).
