# Install Integration Center (first slice)

Trusted first-party plugin `io.framework.integration` contributes Host Node
`APP.io.framework.integration/CONNECTOR` at install time.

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

## 3. Pre-create the NodeType

As Platform Administrator, invoke `core.node-type.create` with:

- namespace: `APP.io.framework.integration`
- code: `CONNECTOR`
- name: `Integration Connector Catalog`
- attributesSchema / relationRules / lifecycleRules / parentRules: required Gate objects
  (owner is bound to Platform root by the action)

## 4. Install through SYS/PLUGIN

1. `plugin.installation.releases.list` — confirm `io.framework.integration` / `0.1.0-SNAPSHOT`
2. `plugin.installation.install` with `pluginId` + `pluginVersion`
3. `GET /gate/catalog` (SERVICE) — confirm `integration.connector.list` and `integration.connector.get`
4. Grant those actions to the calling App (`auth.app-action-request.submit` + admin
   `auth.app-action-request.review` APPROVED), then invoke list/get through Gate

App invocations require a configured `AppManifestResolver`. Isolated test hosts may set
`FRAMEWORK_AUTH_TEST_APP_MANIFEST_RESOLVER_ENABLED=true` (never on production). Without a
resolver, App requests fail closed with `APP_MANIFEST_RESOLVER_UNAVAILABLE`.

Disable/uninstall remain on `SYS/PLUGIN` lifecycle actions.
