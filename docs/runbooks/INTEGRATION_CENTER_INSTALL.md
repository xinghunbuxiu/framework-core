# Install Integration Center

Trusted first-party plugin `io.framework.integration` contributes Host Nodes at install:

- `APP.io.framework.integration/CONNECTOR`
- `APP.io.framework.integration/CONNECTION`

## 1. Build the release artifact

```sh
sh scripts/build-integration-plugin.sh /path/to/release-root
```

Produces the JAR and adjacent `.sha256` sidecar under the release root.

## 2. Core configuration

Enable plugin runtime and point at the release root (example):

```properties
framework.plugin.enabled=true
framework.plugin.staging-root=/var/framework/plugin-staging
framework.plugin.artifact-store-root=/var/framework/plugin-artifacts
framework.plugin.release-root=/var/framework/plugin-releases
framework.plugin.framework-api-version=0.1.0-SNAPSHOT
```

Core ships a default `PluginContextFactory` for first-party plugins with **empty**
`requiredServices`. Plugins that need Framework services require a deployment-owned factory.

Isolated test hosts that need SERVICE App invocations may set
`FRAMEWORK_AUTH_TEST_APP_MANIFEST_RESOLVER_ENABLED=true` (never on production). Without an
`AppManifestResolver`, App requests fail closed with `APP_MANIFEST_RESOLVER_UNAVAILABLE`.

## 3. Pre-create the NodeTypes

<<<<<<< HEAD
As Platform Administrator, invoke `core.node-type.create` twice with:

| Field | CONNECTOR | CONNECTION |
| --- | --- | --- |
| namespace | `APP.io.framework.integration` | same |
| code | `CONNECTOR` | `CONNECTION` |
| name | `Integration Connector Catalog` | `Integration Connection Catalog` |
| attributesSchema / relationRules / lifecycleRules / parentRules | required Gate objects | same |

Owner is bound to Platform root by the action.
=======
- namespace: `APP.io.framework.integration`
- code: `CONNECTOR`
- name: `Integration Connector Catalog`
- attributesSchema / relationRules / lifecycleRules / parentRules: required Gate objects
  (owner is bound to Platform root by the action)
>>>>>>> origin/main

## 4. Install through SYS/PLUGIN

1. `plugin.installation.releases.list` — confirm `io.framework.integration` / `0.1.0-SNAPSHOT`
2. `plugin.installation.install` with `pluginId` + `pluginVersion`
<<<<<<< HEAD
3. `GET /gate/catalog` (SERVICE) — confirm:
   - `integration.connector.list` / `integration.connector.get`
   - `integration.connection.list` / `integration.connection.get`
4. Grant those actions to the calling App (`auth.app-action-request.submit` + admin
   `auth.app-action-request.review` APPROVED), then invoke list/get through Gate

CONNECTION list/get return fixture instances with opaque `secretRef` only; they never
return secret material and do not perform external I/O.

Lifecycle actions:

- Disable: `plugin.runtime.disable` (pluginId + expectedRevision)
- Cleanup retry: `plugin.runtime.cleanup.retry`
- Uninstall: `plugin.installation.uninstall` (requires DISABLED/FAILED/UNINSTALLING)
- Enable: `plugin.runtime.enable`

`UNINSTALLING` is terminal for the installation audit row: the same `pluginId` cannot be
installed again through Gate until a reviewed reinstall path exists. For isolated test
iteration only, operators may clear that row and RELEASED bindings (keeping archived Node
rows / audit FKs intact, resetting contributed Nodes to `PENDING`) before reinstalling.
Do not do this on production.
=======
3. `GET /gate/catalog` (SERVICE) — confirm `integration.connector.list` and `integration.connector.get`
4. Grant those actions to the calling App (`auth.app-action-request.submit` + admin
   `auth.app-action-request.review` APPROVED), then invoke list/get through Gate

App invocations require a configured `AppManifestResolver`. Isolated test hosts may set
`FRAMEWORK_AUTH_TEST_APP_MANIFEST_RESOLVER_ENABLED=true` (never on production). Without a
resolver, App requests fail closed with `APP_MANIFEST_RESOLVER_UNAVAILABLE`.
>>>>>>> origin/main

Disable/uninstall remain on `SYS/PLUGIN` lifecycle actions.
