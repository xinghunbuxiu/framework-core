# ADR-0004: Plugin Package, Scanner, and Runtime Model

- Status: Accepted for version 1
- Date: 2026-12-08

## Context

Framework Core must support optional capabilities that can be installed and released independently. Node is a logical runtime identity and capability unit; it is not a package or deployment boundary. Plugins are developed, maintained, and published by the Framework team in version 1.

The scanner must remain a narrow component: it discovers installed packages and reads their JSON declarations. It must not become a business runtime, authorization engine, or Node implementation.

## Decision

### 1. Package and API boundary

1. Introduce a stable, versioned plain-Java module named framework-api. It contains only public SPI contracts, immutable DTOs, manifest types, and API version definitions. It must not expose Spring internals, jOOQ, database records, or framework-core implementation classes.
2. Core and plugins depend on framework-api. Plugins must not compile against framework-core implementation packages.
3. Each plugin is an independently versioned Maven artifact. A plugin release does not require unrelated plugins to be rebuilt or released.
4. Version 1 package format is one shaded JAR containing implementation code, plugin dependencies, and META-INF/framework/plugin.json. The JAR also exposes its provider through Java ServiceLoader.
5. The plugin declares a semantic version and a supported framework-api version range. Incompatible versions fail validation; no silent compatibility fallback is permitted.

### 2. Plugin metadata

plugin.json contains:
- schemaVersion;
- pluginId and pluginVersion;
- frameworkApi compatibility range;
- declared plugin dependencies and version ranges;
- contributed Node declarations;
- artifact integrity metadata.

A Node contribution uses a stable contributionKey and NodeType identity, not a hardcoded Node UUID. The installed runtime resolves the actual Node identity from persistent platform state and combines it with the declared entries to construct the runtime Node Manifest.

Every contributed entry declares exposure, input/output schemas, caller authentication requirements, and Framework authorization requirements. A plugin cannot grant itself permission. The `requiredServices` list is a declaration of need only; it is not a grant. The deployment host must independently authorize each requested service before exposing it through `PluginContext`. Unknown, unregistered, or ungranted services must be denied.

### 3. Scanner responsibility

The Plugin Scanner:
1. enumerates package artifacts in the configured plugin directory;
2. reads plugin.json without loading or instantiating executable classes;
3. validates JSON schema, package identity, semantic versions, API compatibility, dependencies, and duplicate contribution keys;
4. verifies artifact integrity metadata;
5. returns an immutable scan result describing the desired installed package set.

The scanner does not:
- instantiate providers or execute plugin code;
- write business data or create Node records;
- register Gate entries or Auth policies;
- decide whether a caller is authorized;
- implement plugin business functions.

Startup and install/uninstall lifecycle operations trigger a scan. The scanner does not run on the Gate invocation hot path.

### 4. Runtime coordinator and lifecycle

A separate Plugin Runtime Coordinator consumes scan results. It resolves dependencies, loads providers, validates that runtime contributions match the declared metadata, provisions or resolves Node identities, and registers entries through the common Manifest pipeline.

The lifecycle is explicit:
- DISCOVERED: artifact is present;
- VALIDATED: package and dependencies satisfy the contract;
- LOADED: provider is instantiated;
- ENABLED: Node entries are registered and callable subject to Auth;
- DISABLED: entries are withdrawn; provider remains installed;
- FAILED: validation or lifecycle operation failed and the package is not callable.

Uninstall drains active invocations, unregisters Gate and Auth projections, stops the provider, closes its classloader, archives contributed Nodes, and releases their bindings. The durable installation record remains as an audit record. Content-addressed artifacts are immutable and are not deleted by uninstall; a future lifecycle-aware garbage collector may remove an artifact only after proving that no installation record or rollback reference requires it. Upgrade is a staged replacement: validate the new artifact first, stop/drain the old version, atomically switch registrations, and retain a rollback artifact until the new version is healthy.

Partial registration must never expose a subset of a plugin's declared entries.

### 5. Execution and trust

Version 1 supports only trusted first-party plugins published through an approved internal release process. Each plugin gets a dedicated classloader; the framework-api classes are parent-loaded and shared, while plugin implementation dependencies are isolated.

Classloaders are dependency-isolation mechanisms, not security sandboxes. Plugin code executes with the host process privileges. Therefore untrusted or third-party executable plugins are not accepted by this version. Supporting them requires a separate out-of-process execution protocol, explicit identity delegation, resource limits, and network/data access controls.

The scanner and loader must never treat arbitrary uploaded JAR files as trusted packages.

### 6. Performance

Scanning and class loading occur only at startup or explicit plugin lifecycle changes. Gate invocation uses already-registered direct NodeHandler references; it does not scan packages, parse plugin JSON, resolve dependencies, or perform reflective class lookup per request.

## Implementation status

Implemented:

- Maven reactor with independently consumable `framework-api` and runnable `framework-core` modules.
- Public API DTOs and provider SPI isolated from Spring, jOOQ, and persistence implementation.
- Version 2 PluginManifest DTO and JSON Schema, including strict `requiredServices` declarations and scanner validation of service IDs, contract versions, and duplicates. The manifest requirement list is not treated as an authorization grant.
- `PluginContext` service access is keyed by stable service ID and public Framework API contract type. The manifest-bound guard rejects undeclared service IDs. A typed host service registry and durable plugin/service grant records now exist; `PluginServiceAccessService` requires an exact manifest declaration, active platform grant, and exact registered contract version before resolving a service. Every runtime `ManifestBoundPluginContext` delegates service resolution to this access service; the host context factory cannot override that path and supplies configuration only.
- Metadata-only scanner with SHA-256 sidecar verification, API/version/dependency checks, duplicate contribution/action rejection, and dependency ordering.
- Immutable staging, content-addressed artifact storage, staged-artifact leases, and re-verification before provider loading.
- Dedicated provider classloaders, exact ServiceLoader/provider identity checks, and runtime contribution/handler validation against the scanned Manifest.
- Durable installation lifecycle with revision-guarded transitions and stable failure codes.
- Stable plugin contribution-to-Node bindings and atomic multi-Node lifecycle transitions.
- Atomic batch publication and withdrawal of Gate entries and Auth policy projections.
- Invocation leases and draining before provider stop or classloader close.
- Runtime coordinator for install, recovery, disable, uninstall, compensation, and graceful application shutdown.
- Startup recovery from verified durable artifacts in dependency order. Recovery is explicitly enabled with `FRAMEWORK_PLUGIN_ENABLED=true`, persistent staging/artifact-store paths, an exact framework API version, and a host-provided `PluginContextFactory`. Recovery failure aborts application startup rather than exposing a partial plugin set.
- PostgreSQL integration tests for install, disable, archive-on-uninstall, durable recovery, and restart recovery; CI runs the complete Maven test suite.

Not implemented yet:

- Artifact publisher authentication and signature verification. SHA-256 is integrity verification only and must not be treated as publisher identity.
- Administrative identity/permission enforcement for plugin service grant and revoke operations is implemented by the reserved `SYS/PLUGIN` Node and the Platform Administrator boundary in ADR-0024. This does not yet expose the broader install/enable/disable/uninstall lifecycle as Gate actions.
- A complete administrator-facing lifecycle management surface, including controlled installation, enablement, disablement, retryable cleanup, and uninstall actions. The coordinator currently has internal install/disable/uninstall operations, but these are not all exposed as protected Gate actions; re-enable orchestration is not implemented.
- Out-of-process execution for untrusted or third-party plugins.

## Consequences

- The repository must be organized as a Maven reactor with framework-api and framework-core modules before plugin implementation.
- Plugin artifacts can be built and published independently after the API module is stable.
- The scanner and runtime coordinator are separate components with separate tests.
- Plugin install/uninstall triggers a rescan, but scanning itself has no runtime registration side effects.
- Version 1 does not support third-party plugin code or claim classloader-based security isolation.
- Release registry authentication, artifact signing format, and signing-key lifecycle require a separate security decision before external distribution.
