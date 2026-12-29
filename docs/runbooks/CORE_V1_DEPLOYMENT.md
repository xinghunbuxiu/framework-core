# Core v1 deployment runbook

## Supported v1 topology

Deploy one active Framework Core instance. Do not run multiple active Core replicas or enable horizontal scale-out while plugin lifecycle is process-local. Use PostgreSQL 16 as the durable database. If plugins are enabled, keep the configured artifact-store directory on persistent storage across restarts and upgrades.

The normal production profile does not enable the test fixture. Do not set SPRING_PROFILES_ACTIVE=framework-test-fixture or FRAMEWORK_TEST_FIXTURE_ENABLED=true in production.

## 1. Build Framework Core

From the repository root:

~~~bash
mvn -pl framework-core,framework-plugin-auth -am package
~~~

Deploy framework-core/target/framework-core-0.1.0-SNAPSHOT.jar and place
framework-plugin-auth/target/framework-plugin-auth-0.1.0-SNAPSHOT.jar in a dedicated,
trusted startup-plugin directory. Authentication is a required startup plugin;
Core fails startup without its implementation. It is not installed or removed through
the ordinary hot-plugin lifecycle.

Set `LOADER_PATH=/absolute/startup-plugins` for the Java process. With systemd, add
`Environment=LOADER_PATH=/absolute/startup-plugins` to the service or define it in the
service's protected `EnvironmentFile`; a service does not inherit the deployment
script's shell environment. Keep this path equal to `FRAMEWORK_CORE_STARTUP_PLUGIN_DIR`
when using the deployment scripts. Docker and the process deployment manager already
configure the loader path. Only trusted deployment operators may write this directory.

Required environment:

- DATABASE_URL: PostgreSQL JDBC URL.
- DATABASE_USERNAME and DATABASE_PASSWORD.
- FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET: high-entropy secret of at least 32 bytes; keep it stable across restarts and never commit it.
- SERVER_PORT: optional; defaults to 8080.
- FRAMEWORK_CORS_ALLOWED_ORIGINS: comma-separated exact browser origins when a browser client is used. Do not use wildcard origins. Core always also allows the issuer origin from FRAMEWORK_AUTH_ISSUER_URI so Core-hosted login/consent forms are not rejected.
- FRAMEWORK_AUTH_ISSUER_URI and FRAMEWORK_AUTH_OAUTH_RESOURCE_URI: canonical OAuth issuer and exact protected-resource URI when OAuth/MCP is enabled.
- FRAMEWORK_BUILTIN_MCP_ENABLED: set true when this deployment includes the built-in Framework MCP adapter.
- FRAMEWORK_BUILTIN_MCP_CREDENTIAL_FILE: absolute Core-side path in the deployment secret volume. Core creates the owner-only file after initial administrator bootstrap.
- FRAMEWORK_AUTH_GATE_AUDIENCE_URI: required exact Gate audience URI for this deployment. Core uses the same value to sign and validate SERVICE access tokens and delegated HUMAN assertions. Missing or blank configuration fails startup. Each independent Core deployment must use its own stable audience; do not share audiences, infer from Host headers, or use wildcards.
- FRAMEWORK_AUTH_BROWSER_ALLOWED_ORIGINS and FRAMEWORK_AUTH_BROWSER_COOKIE_SECURE: configure exact browser origins and keep secure cookies enabled for HTTPS.
- FRAMEWORK_AUTH_ALLOW_PRIVATE_HTTP: defaults to false. Only an isolated test deployment may set true; HTTP remains restricted to loopback or RFC1918 IPv4 literals.

Flyway applies the repository migrations at startup. Back up the database before upgrades. The application must fail startup if required database or signing configuration is invalid.

## 2. Provision the first Platform Administrator

Follow [FIRST_PLATFORM_ADMINISTRATOR.md](FIRST_PLATFORM_ADMINISTRATOR.md).

Use these one-time settings only for initial provisioning: FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED=true, FRAMEWORK_INITIAL_ADMINISTRATOR_DISPLAY_NAME, FRAMEWORK_INITIAL_ADMINISTRATOR_IDENTIFIER, and FRAMEWORK_INITIAL_ADMINISTRATOR_PASSWORD. After the first Platform Administrator is established, set FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED=false and remove the bootstrap password and identifier from the runtime environment.

## 3. Build and deploy MCP separately

~~~bash
mvn -pl framework-mcp -am package
java -jar framework-mcp/target/framework-mcp-0.1.0-SNAPSHOT.jar
~~~

Set:

- FRAMEWORK_CORE_BASE_URL: the deployed Core base URL.
- FRAMEWORK_MCP_ALLOWED_ORIGINS: exact browser console origin(s).
- FRAMEWORK_MCP_ALLOWED_HOSTS: exact public MCP hostname(s), including an explicit port wildcard only when required.
- FRAMEWORK_MCP_RESOURCE_URI: exact OAuth resource URI for this MCP endpoint.
- FRAMEWORK_MCP_SERVICE_CREDENTIAL_FILE: absolute MCP-side path to the same credential file, mounted read-only.
- FRAMEWORK_MCP_ALLOW_PRIVATE_HTTP: defaults to false and follows the same isolated-test restriction as Core.

Expose /mcp behind TLS in production. A VPN-isolated test environment may explicitly enable private HTTP on both Core and MCP. The MCP adapter must be able to reach Core over the configured private or trusted network path. Agent requests use OAuth Authorization Code + PKCE and `mcp:tools`; the adapter's owner-only SERVICE credential is server-side and authenticates introspection and HUMAN delegation only.

## 4. Deploy the static integration console

Create a separate Cloudflare Pages project:

- Root directory: framework-test-console
- Build command: empty
- Build output directory: .
- Production branch: main

Set the exact Pages origin in FRAMEWORK_CORS_ALLOWED_ORIGINS on Core and FRAMEWORK_MCP_ALLOWED_ORIGINS on MCP. Set the exact MCP public hostname in FRAMEWORK_MCP_ALLOWED_HOSTS. Never use wildcard origins.

The page requires an explicit test-environment confirmation before sending any network request. Credentials are held in page memory only.

## 5. Enable the echo fixture only on a test deployment

Follow [../FRAMEWORK_TEST_ENVIRONMENT.md](../FRAMEWORK_TEST_ENVIRONMENT.md). Build the plugin with sh scripts/build-test-plugin.sh, place its JAR and checksum sidecar in the configured fixture directory, and enable the explicit test profile only on an isolated test instance.

Use the console to verify:
1. Gate Catalog lists framework.test.echo.
2. REST POST /gate/invoke returns the expected echo.
3. MCP server/discover, tools/list and tools/call expose and invoke a HUMAN-only management action such as `core.app.list`; SERVICE echo remains outside the shared MCP catalog.
4. Invalid input is rejected and correlation IDs match the audit evidence.

Do not enable this fixture on production.

## 6. Backup, restart and upgrade

- Back up PostgreSQL before every upgrade.
- If plugin runtime is enabled, back up the persistent plugin artifact-store directory together with the database; installation records reference immutable artifacts by digest.
- Keep the SERVICE token signing secret and Gate audience URI unchanged across restarts of the same deployment. Separate deployments must use independent signing secrets and independent audience values.
- Deploy one Core instance and one MCP adapter version at a time.
- Deploy and roll back the Core JAR and its startup-plugin directory as a matching
  snapshot. The deployment scripts keep a `.startup-plugins` directory beside each
  Core backup; retain both artifacts together. Restoring an older self-contained Core
  backup without that snapshot clears the startup-plugin directory.
- The deployment script stages both candidate artifacts before stopping the runtime.
  Failures during activation, startup or health validation restore the previous pair
  and restart it. If stopping or recovery cannot be confirmed, the script reports a
  failure requiring operator recovery; it never reports a successful deployment.
- After restart, verify Core startup/migrations, authenticated Gate Catalog access and MCP discovery/call in the test environment before switching traffic.
- Restore database and artifact-store backups together if plugin installation state must be recovered.

No production deployment is performed by the assistant. The operator controls infrastructure, secrets, DNS, TLS, database backup and the final live acceptance.
