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
- displayName: `Integration Connector Catalog`
- owner: Platform root

## 4. Install through SYS/PLUGIN

1. `plugin.installation.releases.list` — confirm `io.framework.integration` / `0.1.0-SNAPSHOT`
2. `plugin.installation.install` with `pluginId` + `pluginVersion`
3. `GET /gate/catalog` (SERVICE) — confirm `integration.connector.list` and `integration.connector.get`
4. Invoke list/get through Gate

Disable/uninstall remain on `SYS/PLUGIN` lifecycle actions.
