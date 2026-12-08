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

Every contributed entry declares exposure, input/output schemas, caller authentication requirements, and Framework authorization requirements. A plugin cannot grant itself permission.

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

Uninstall drains active invocations, unregisters Gate and Auth projections, stops the provider, closes its classloader, and only then removes the artifact. Upgrade is a staged replacement: validate the new artifact first, stop/drain the old version, atomically switch registrations, and retain a rollback artifact until the new version is healthy.

Partial registration must never expose a subset of a plugin's declared entries.

### 5. Execution and trust

Version 1 supports only trusted first-party plugins published through an approved internal release process. Each plugin gets a dedicated classloader; the framework-api classes are parent-loaded and shared, while plugin implementation dependencies are isolated.

Classloaders are dependency-isolation mechanisms, not security sandboxes. Plugin code executes with the host process privileges. Therefore untrusted or third-party executable plugins are not accepted by this version. Supporting them requires a separate out-of-process execution protocol, explicit identity delegation, resource limits, and network/data access controls.

The scanner and loader must never treat arbitrary uploaded JAR files as trusted packages.

### 6. Performance

Scanning and class loading occur only at startup or explicit plugin lifecycle changes. Gate invocation uses already-registered direct NodeHandler references; it does not scan packages, parse plugin JSON, resolve dependencies, or perform reflective class lookup per request.

## Implementation status

Implemented:
- Maven reactor with framework-api and framework-core modules.
- Public API records and provider SPI in framework-api.
- PluginManifest DTO and Draft 2020-12 JSON Schema.
- Metadata-only PluginScanner that reads plugin.json and ServiceLoader metadata without loading classes.
- SHA-256 sidecar verification, API/version/dependency checks, duplicate action rejection, and dependency ordering.
- Scanner tests cover valid packages, checksum mismatch, API incompatibility, missing dependencies, ordering, duplicate actions, missing provider metadata, and empty directories.
- PluginProviderLoader creates a dedicated classloader, loads exactly the declared ServiceLoader provider, checks provider identity, and verifies runtime contribution keys and handler actions against the scanned Manifest.
- Provider-loader tests cover isolated class loading, successful contribution matching, provider metadata mismatch, and undeclared handler rejection.

Not implemented yet:
- Scanner startup/install/uninstall trigger integration.
- Plugin installer and durable installation state.
- Plugin Runtime Coordinator, Node provisioning, Gate/Auth atomic registration, invocation draining, and unload lifecycle.
- Artifact signature verification and independent plugin publishing.

## Consequences

- The repository must be organized as a Maven reactor with framework-api and framework-core modules before plugin implementation.
- Plugin artifacts can be built and published independently after the API module is stable.
- The scanner and runtime coordinator are separate components with separate tests.
- Plugin install/uninstall triggers a rescan, but scanning itself has no runtime registration side effects.
- Version 1 does not support third-party plugin code or claim classloader-based security isolation.
- Release registry authentication, artifact signing format, and signing-key lifecycle require a separate security decision before external distribution.
