# Framework test environment

This is an opt-in, isolated integration fixture. It is not part of ordinary production runtime and must not be enabled in production.

## 1. Build the harmless test plugin

From the repository root:

```bash
sh scripts/build-test-plugin.sh /absolute/path/to/framework-test-fixture/plugins
```

The output directory contains the plugin JAR and its SHA-256 sidecar. The plugin depends only on `framework-api`, declares no Framework services, and contributes one action:

- `framework.test.echo`: requires a SERVICE token, accepts a message up to 256 characters, and returns the same message with `ok=true`.
- It does not read or mutate business data.

## 2. Enable the fixture only on an isolated test deployment

Set the following environment values on the Framework Core test instance:

```dotenv
SPRING_PROFILES_ACTIVE=framework-test-fixture
FRAMEWORK_PLUGIN_ENABLED=true
FRAMEWORK_PLUGIN_STAGING_ROOT=/var/lib/framework/plugin-staging
FRAMEWORK_PLUGIN_ARTIFACT_STORE_ROOT=/var/lib/framework/plugin-artifacts
FRAMEWORK_PLUGIN_FRAMEWORK_API_VERSION=0.1.0-SNAPSHOT
FRAMEWORK_TEST_FIXTURE_ENABLED=true
FRAMEWORK_TEST_FIXTURE_PLUGIN_DIRECTORY=/absolute/path/to/framework-test-fixture/plugins
```

The configured plugin directory must contain exactly the generated test plugin JAR and its matching `.sha256` file. Use an isolated test database with no other active plugin installations when relying on the built-in fixture PluginContextFactory; that default context intentionally supports only this service-free diagnostic plugin. The runtime verifies the checksum, scans the package, provisions its dedicated Node, loads the provider and publishes the action through Gate. The NodeType is created through the Core NodeType service if it does not exist; an existing incompatible or retired fixture NodeType causes startup to fail.

On restart, normal plugin recovery runs first. The fixture runner then verifies that the active installation matches the supplied fixture artifact; it does not silently replace an installed version. To change the fixture artifact, explicitly disable/uninstall the old installation before starting with the new artifact.

## 3. Configure MCP and the static test console

Deploy `framework-mcp` separately. Set:

- `FRAMEWORK_CORE_BASE_URL`: the test Core base URL.
- `FRAMEWORK_MCP_ALLOWED_ORIGINS`: the exact Cloudflare Pages or GitHub Pages origin.
- `FRAMEWORK_MCP_ALLOWED_HOSTS`: the exact public MCP hostname.

On Framework Core, set `FRAMEWORK_CORS_ALLOWED_ORIGINS` to the exact static console origin. Do not use wildcard origins. Configure `FRAMEWORK_AUTH_GATE_AUDIENCE_URI` to the exact Gate audience for that test deployment; Core will not start without it. Enable the built-in MCP service and mount one deployment secret directory into Core as read-write and MCP as read-only. Core authorizes OAuth introspection by the stable built-in App identity, not by a copied Client ID allowlist.

Host `framework-test-console/` as a separate Cloudflare Pages project (GitHub Pages is also supported). It is static and has no build command. Open the page, enter the test Core and MCP URLs, and explicitly confirm the target is a test environment.

Follow `docs/runbooks/FIRST_PLATFORM_ADMINISTRATOR.md` to provision the first Platform Administrator on the isolated test deployment. Use the console's HUMAN login form to sign in. The initial administrator account is provisioned through the one-shot startup workflow; it is not created through public registration.

For ordinary business Apps, use the SERVICE credential form with the existing APP Instance Node ID and its bound SERVICE Identity Node ID. The Auth Gate action `auth.service-credential.create` checks the complete active APP / Instance / Identity relation chain and requires a HUMAN Platform Administrator. The required active relations are:

- APP `SYS.APP_SERVICE_IDENTITY` SERVICE Identity
- APP Instance `SYS.INSTANCE_OF_APP` APP
- APP Instance `SYS.INSTANCE_USES_IDENTITY` SERVICE Identity

These relations are provisioned by the App registration/identity lifecycle; the credential action deliberately does not create or repair them. It returns the Client Secret once. Keep it safe, then use the SERVICE Client Credentials form to call `POST /auth/service/token` and receive a 300-second SERVICE access token. The page does not store credentials in browser storage. Framework MCP is the exception defined by ADR-0172: Core provisions its stable platform-service identity and owner-only credential file automatically after the initial administrator exists.

## 4. Acceptance sequence

1. Read Gate Catalog; confirm `framework.test.echo` appears.
2. Call it through REST with its test App SERVICE credential and `{"message":"rest-ok"}`; expect `{"ok":true,"echo":"rest-ok"}`.
3. Connect Agent Host to MCP through OAuth, run `server/discover` and `tools/list`, and confirm HUMAN-only management actions such as `core.app.list` appear.
4. Confirm `framework.test.echo` and other SERVICE/dual-principal actions do not appear in the shared MCP catalog.
5. Call `core.app.list` through MCP as a Platform Administrator; compare the correlation ID with the HUMAN authorization audit evidence and delegated assertion record.
6. Submit invalid input for a discovered HUMAN-only tool; MCP schema must reject it before Gate dispatch. Separately submit invalid echo input through REST and confirm Gate rejects it at the canonical boundary.

The test console requires an explicit test-environment confirmation before any network request. Credentials are held only in page memory and are not included in request logs.

## 5. App Manifest sandbox (App DX on isolated Core)

App Gate paths fail closed without an `AppManifestResolver`. On isolated/dev Core only, enable the sandbox (ADR-0110):

```dotenv
FRAMEWORK_AUTH_APP_MANIFEST_SANDBOX_ENABLED=true
# optional file mode for per-App permissions:
# FRAMEWORK_AUTH_APP_MANIFEST_SANDBOX_MANIFEST_FILE=/absolute/path/to/manifests.json
```

- **Open mode** (default): any App Node resolves to version `sandbox-1`, hash `a`×64,
  permissions = `{auth.app-action-request.submit}` ∪ all registered EXTERNAL actions.
- **File mode**: JSON map of app Node UUID → version / hash / permissions
  (see `META-INF/framework/app-manifest-sandbox.example.json`).
- Startup logs a WARN banner; never enable on production.
- Catalog is schemaVersion **2** (`packs` + `capability`); clients must not accept v1.

## 6. Scope and teardown

The fixture is an integration canary, not a general plugin installer or a security sandbox. Its REST check proves the deployed Core Gate and a concrete test App SERVICE identity are connected. The separate HUMAN-only MCP check proves OAuth delegation and management authorization without allowing the shared MCP identity to impersonate that App. Neither check proves business authorization or third-party plugin isolation.

Do not enable this profile on production. Remove the fixture by explicitly disabling/uninstalling its plugin installation and removing the test-only profile and environment configuration. No public arbitrary-JAR upload endpoint is added.
