# ADR-0001: Node and Plugin Boundary

- Status: Accepted principles; runtime packaging decisions remain open
- Date: 2026-12-08

## Context

Framework Core uses Node as its logical identity and capability unit. The platform also needs optional capabilities to be installable and independently released. Treating every Node as a deployable plugin couples identity, runtime execution, and packaging. Treating a plugin as a Node prevents one installable package from contributing multiple cohesive Nodes.

## Decision

1. Node and Plugin are separate concepts.
2. A Node owns its identity, business rules, declared entries, input/output contracts, and required authentication/authorization.
3. A Plugin is a versioned delivery and installation unit. One Plugin may contribute one or more Nodes and their implementation providers.
4. A Plugin does not grant permissions. Its Node declarations are validated and registered through the common Manifest pipeline.
5. All externally callable entries continue through Gate and Auth. Plugin code cannot bypass identity validation or authorization.
6. Core is deployed independently from optional plugins. A deployment installs only the plugins required by that deployment.
7. A plugin artifact declares its identifier, version, Framework API compatibility, dependencies, contributed Node manifests, and artifact integrity metadata.
8. Plugin install/upgrade/enable/disable/uninstall operations require explicit lifecycle and failure semantics. Partial registration must not leave callable entries.
9. Plugin release is independent: versioned artifacts and release metadata are produced without requiring unrelated plugins to be rebuilt.

## Not decided yet

- Trusted in-process plugin execution versus out-of-process plugin services.
- Artifact format and repository/distribution protocol.
- Whether plugin metadata is persisted in PostgreSQL or reconstructed from installed artifacts.
- Dependency resolution and upgrade ordering.
- Signing authority and trust policy for third-party plugin publishers.

These decisions require threat-model, operational, and performance analysis. A Java classloader is not a security sandbox; untrusted plugin code must not be treated as safe merely because it is loaded separately.

## Consequences

- Node IDs and Plugin IDs are distinct namespaces.
- Manifest/API compatibility must be versioned.
- Plugin package lifecycle is not the same as Node business lifecycle.
- Independent release is a delivery property; it does not automatically imply process isolation.
- Plugin scanner and runtime loader are not implemented by this ADR.
