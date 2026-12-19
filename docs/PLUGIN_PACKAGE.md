# Plugin Package and Runtime Contract

- Reconciled: 2026-12-12
- Scope: trusted first-party plugins built against `framework-api`

## 1. Artifact layout

A plugin is a single shaded Maven JAR with an adjacent checksum file:

- `plugin.jar`
- `plugin.jar.sha256`

The JAR contains:
- `META-INF/framework/plugin.json`;
- `META-INF/framework/README.md` (human install/use; required, ADR-0069);
- `META-INF/framework/AI_CONTRACT.md` (AI/engineer contract; required, ADR-0069);
- exactly one `META-INF/services/io.framework.api.plugin.FrameworkPluginProvider` declaration;
- provider implementation and its packaged dependencies.

Canonical plugin documentation is **inside the artifact**. Central Framework docs
describe discovery and authoring rules (`docs/PLUGIN_AUTHORING.md`); they do not
maintain a living inventory of every plugin.

The checksum sidecar contains the lowercase SHA-256 digest of the JAR. The scanner rejects missing or mismatched checksums. The runtime stores the verified JAR under its SHA-256 content address and verifies the stored bytes before recovery/loading.

## 2. Manifest contract

Example:

```json
{
  "schemaVersion": 1,
  "pluginId": "io.example.image",
  "pluginVersion": "1.0.0",
  "frameworkApi": {
    "minimumInclusive": "0.1.0",
    "maximumExclusive": "1.0.0"
  },
  "dependencies": [],
  "nodeContributions": [
    {
      "contributionKey": "image-converter",
      "nodeType": "APP.image/CONVERTER",
      "entries": [
        {
          "action": "image.convert",
          "exposure": "EXTERNAL",
          "clientAuthentication": "REQUIRED",
          "humanAuthentication": "NOT_REQUIRED",
          "authorization": "REQUIRED",
          "inputSchema": { "type": "object" },
          "outputSchema": { "type": "object" }
        }
      ]
    }
  ]
}
```

The manifest does not contain a runtime Node UUID. `contributionKey` is stable within the plugin; the runtime provisions or resolves the Node identity from the durable plugin-to-Node binding.

## 3. Scanner and runtime responsibilities

The scanner accepts an explicit plugin directory and the running `framework-api` version. It:
1. scans JARs in deterministic filename order;
2. verifies adjacent SHA-256 sidecars;
3. validates `plugin.json` against the schema shipped in `framework-api`;
4. validates plugin/API/dependency version ranges;
5. validates exactly one provider declaration without loading provider classes;
6. rejects duplicate plugin IDs, contribution keys and global action identifiers;
7. rejects missing dependencies and dependency cycles;
8. returns an immutable dependency-ordered result.

The scanner itself does not instantiate provider classes, create Nodes, write database state, register Gate/Auth entries, or execute plugin code.

The current `PluginRuntimeCoordinator` consumes scan results and implements the single-instance lifecycle:
- persist verified artifacts by SHA-256 content address;
- register durable installation state and provision stable Node identities;
- load/start providers outside database transactions;
- activate contributed Nodes and atomically publish the full Gate/Auth contribution batch;
- recover ACTIVE installations from durable artifact references at startup;
- disable/uninstall by closing local admission, draining local in-flight calls, stopping providers and updating lifecycle state;
- retain pending cleanup when a provider cannot be safely stopped.

Recovery is opt-in. Set `FRAMEWORK_PLUGIN_ENABLED=true` and configure the private staging root, persistent artifact-store root, exact `framework-api` version, and a host-provided `PluginContextFactory`. If recovery is enabled and an active plugin cannot be recovered, startup fails rather than exposing a partial active plugin set.

Plugin service access is enforced by Core against the plugin Manifest, active platform grant, and exact service contract version. Host context cannot bypass those checks.

## 4. Current deployment limitations

- The production artifact-store implementation currently uses a local filesystem root. It is immutable and SHA-256 verified, but it is not a shared multi-instance store.
- Gate handlers, classloaders, providers, and invocation leases are process-local. Cross-instance lifecycle propagation and distributed drain are not implemented. Do not run multiple active Framework instances with dynamic plugin lifecycle until ADR-0011 acceptance tests pass.
- Selective Core + Plugin release-root assembly is available (ADR-0071 / `scripts/assemble-selective-release.sh`). Assembled roots write `release-manifest.json` (ADR-0075); verify-if-present fails closed when the file exists but drifts. Optional `release-manifest.sig` Ed25519 publisher signature verifies when present (ADR-0085; config CSV and/or durable Gate keys ADR-0090). Filesystem registry publish/sync is available (ADR-0091). CI runs `scripts/ci-assemble-first-party-smoke.sh` (ADR-0077/0091). HTTP/OCI remote registry protocols remain out of v1.
- v1 accepts trusted first-party plugins only. SHA-256 proves content integrity against a trusted digest; it does not authenticate the publisher. In-process classloaders are not a security sandbox.
- No public arbitrary-JAR upload surface is implied by the scanner or coordinator.

## 5. Trust boundary

Do not install arbitrary third-party artifacts. A future third-party plugin ecosystem requires publisher identity/signature verification, signing-key lifecycle, permission review, isolation beyond an in-process classloader, and a separate security decision. Those are not v1 capabilities.
