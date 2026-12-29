# Framework Core

Clean implementation of the Framework Core platform. No legacy application code is copied into this repository.

## Maven modules

Read [the repository baseline](CODE_BASELINE.md), [AI instructions](AGENTS.md),
and [coding standards](docs/engineering/CODE_STANDARDS.md) before changing ownership or dependencies.
Every module has a root `README.md` and `CODE_BASELINE.md`;
`node scripts/check-code-standards.mjs` checks documentation entries and module boundaries.
`mvn validate` also checks the fixed Java format, naming, public-interface documentation and
AST complexity rules. Use `mvn spotless:apply` to format handwritten Java; generated jOOQ
sources remain owned by their generators. Security and transaction behavior still require tests.

- `framework-api`: generic platform API only; no domain plugin interfaces.
- `framework-kernel`: Node, Gate, authorization, App registration, audit, Secret and generic plugin runtime.
- `framework-persistence`: generated platform table model only.
- `framework-schema-history`: platform-only migrations for fresh databases and preserved legacy migration history.
- `framework-core`: runnable platform assembly with no business plugin dependency.
- `framework-plugin-auth`: required startup authentication JAR, owning credentials, sessions, tokens, OAuth, login methods and its schema. Select it with `LOADER_PATH`; Core never packages its implementation.
- `framework-plugin-*`: one self-contained JAR per plugin, owning public API, implementation, configuration, persistence, workers and migrations.
- `framework-acceptance-tests`: test-only composition and real plugin lifecycle/isolation tests.
- `framework-mcp`: independent MCP protocol adapter using public Gate transport.
- `framework-test-plugin`: stateless plugin fixture.

## 模块说明索引

README 说明用途、代码入口、构建和使用；CODE_BASELINE 约束修改边界。
插件随包说明面向安装使用，不代替模块根文档。

| 模块 | 说明 |
| --- | --- |
| [framework-api](framework-api/README.md) | 平台通用公共接口 |
| [framework-kernel](framework-kernel/README.md) | Node、Gate、授权、隔离与通用运行时 |
| [framework-persistence](framework-persistence/README.md) | 平台 jOOQ 生成模型 |
| [framework-schema-history](framework-schema-history/README.md) | 平台迁移线路与历史 SQL |
| [framework-core](framework-core/README.md) | 启动装配和独立启动插件加载 |
| [framework-plugin-auth](framework-plugin-auth/README.md) | 认证、会话、Token、OAuth 与登录扩展 |
| [framework-plugin-integration](framework-plugin-integration/README.md) | 连接器、连接、Webhook 和同步 |
| [framework-plugin-organization](framework-plugin-organization/README.md) | 组织层级、成员和数据范围 |
| [framework-plugin-payment](framework-plugin-payment/README.md) | 支付账户、订单、退款和渠道 |
| [framework-plugin-storage](framework-plugin-storage/README.md) | 存储 Provider、对象和预签名访问 |
| [framework-plugin-event](framework-plugin-event/README.md) | 类型、订阅、outbox 和投递 |
| [framework-plugin-scheduler](framework-plugin-scheduler/README.md) | 任务调度与执行 |
| [framework-plugin-messaging](framework-plugin-messaging/README.md) | 渠道、消息、回执和重放 |
| [framework-plugin-workflow](framework-plugin-workflow/README.md) | 流程、实例和人工作业 |
| [framework-plugin-search](framework-plugin-search/README.md) | 索引与查询 |
| [framework-plugin-reporting](framework-plugin-reporting/README.md) | 报表定义与导出 |
| [framework-plugin-ai](framework-plugin-ai/README.md) | 模型配置与调用 |
| [framework-plugin-device](framework-plugin-device/README.md) | 设备、作用域绑定与命令 |
| [framework-mcp](framework-mcp/README.md) | 独立 MCP HTTP 适配 |
| [framework-acceptance-tests](framework-acceptance-tests/README.md) | 跨模块组合验收 |
| [framework-test-plugin](framework-test-plugin/README.md) | 诊断插件样例 |
| [framework-test-console](framework-test-console/README.md) | 独立静态测试客户端 |

当前关系 Schema 只有 [一个入口](framework-kernel/src/main/resources/schemas/node-relation-rules.schema.json)，
旧版文件已删除，不保留兼容加载；输入仍必须符合现行 `schemaVersion: 2` 和声明者权限策略。

A new company plugin uses the generic installation pipeline. It requires no companion host/contract library,
Core POM change or Core recompilation. See [plugin authoring](docs/PLUGIN_AUTHORING.md) and
[the self-contained extension template](docs/templates/PLUGIN_EXTENSION.md).
Independent plugin version/release pipelines remain a delivery target.

For process deployments, ship `framework-plugin-auth.jar` in a separate `startup-plugins` directory and set
`LOADER_PATH=/absolute/path/to/startup-plugins`. The container image and isolated package include that directory.
Missing authentication refuses startup; it is not a normal hot-install business plugin. See ADR-0177.

## Protected Core administration

Node, NodeType, and Node-attribute management is available only through the Platform-Administrator-protected Gate actions on `SYS/PLATFORM`. The former direct `/api/core/nodes`, `/api/core/node-types`, and `/api/core/nodes/{id}/attributes` routes are not published. `GET /gate/catalog` requires a valid SERVICE bearer token and returns only active EXTERNAL Gate action schemas; discovery does not grant invocation permission. App actions additionally require a configured trusted `AppManifestResolver`; without the authoritative current App Manifest projection, App requests and invocations fail closed.

## Test fixture and console

Build the harmless diagnostic plugin and its SHA-256 sidecar with `sh scripts/build-test-plugin.sh`. It exposes `framework.test.echo` only when the isolated `framework-test-fixture` profile is explicitly enabled. Follow `docs/FRAMEWORK_TEST_ENVIRONMENT.md`; never enable the fixture in production. The static `framework-test-console/` can be hosted separately on Cloudflare Pages and requires an explicit test-environment confirmation before making requests. Deployment instructions are in `docs/runbooks/CORE_V1_DEPLOYMENT.md`.

## Framework Auth and OAuth

Framework Auth keeps HUMAN and SERVICE as separate principal types. OAuth is the delegated authorization protocol for external clients; it does not create a third principal type and never exposes the Framework MCP server's SERVICE credential.

The authorization-server flow uses Authorization Code + PKCE (S256), exact registered redirect URI matching, explicit HUMAN consent, short-lived single-use authorization codes, opaque access tokens, and rotating refresh tokens. Browser login uses the existing HUMAN identity/session service. The browser access cookie is HttpOnly and short-lived; the refresh cookie is HttpOnly and scoped to `/auth/human/browser`. When an authorization request encounters an expired access cookie, the browser can renew the existing session through a same-origin POST before falling back to password login.

Configure these values before enabling the OAuth flow:

- `FRAMEWORK_AUTH_ISSUER_URI`: externally reachable canonical OAuth issuer URI.
- `FRAMEWORK_AUTH_OAUTH_RESOURCE_URI`: exact protected-resource URI advertised to and enforced for OAuth tokens (for example, the deployed MCP resource URI).
- `FRAMEWORK_AUTH_OAUTH_DYNAMIC_REGISTRATION_ENABLED`: defaults to `false`; enable only where Agent Host public-client DCR has been approved.
- `FRAMEWORK_AUTH_OAUTH_DYNAMIC_REGISTRATION_WINDOW` / `FRAMEWORK_AUTH_OAUTH_DYNAMIC_REGISTRATION_MAX_ATTEMPTS_PER_WINDOW`: database-backed global DCR rate limit.
- `FRAMEWORK_AUTH_BROWSER_ALLOWED_ORIGINS`: comma-separated exact browser origins allowed to submit HUMAN login, refresh, logout, and consent decisions.
- `FRAMEWORK_AUTH_BROWSER_COOKIE_SECURE`: keep `true` for HTTPS deployments.
- `FRAMEWORK_BUILTIN_MCP_ENABLED`: enables the stable built-in MCP platform-service identity after initial administrator bootstrap.
- `FRAMEWORK_BUILTIN_MCP_CREDENTIAL_FILE`: owner-only credential file created by Core and mounted read-only by MCP.
- `FRAMEWORK_AUTH_GATE_AUDIENCE_URI`: required exact Gate audience URI for this deployment (for example, `https://framework.example.com/gate`). Core fails startup when it is missing or blank. The same value binds SERVICE access tokens and delegated HUMAN assertions. Each independent Core deployment must configure its own audience and its own `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`; do not share either value across deployments.

The browser origin allowlist is separate from general API CORS. Do not use wildcard origins. Do not expose SERVICE client secrets to OAuth clients or browser code. Public OAuth must not be considered production-ready until the trusted delegated-HUMAN assertion is validated at Gate and the deployed browser/MCP flow has been exercised end to end. See ADR-0015 and ADR-0017.

## MCP adapter

The separate framework-mcp module exposes active HUMAN-only EXTERNAL Gate actions as MCP tools. It uses MCP Java SDK 2.2.1 and stateless Streamable HTTP at POST /mcp. Every Agent request requires its own OAuth bearer token; the adapter separately reads its built-in SERVICE credential from the deployment secret file. The adapter obtains a distinct, 30-second, Gate-audience-bound `delegated_human` assertion and sends it through `X-Delegated-Human-Authorization`; Gate atomically consumes it once. The built-in SERVICE identity authenticates the delegation channel and is not the action principal. SERVICE actions are excluded until a concrete target App SERVICE context exists. Direct HUMAN Gate calls retain `X-Human-Authorization`. The adapter never calls action handlers directly and does not duplicate authorization.

Required environment:
- FRAMEWORK_CORE_BASE_URL
- FRAMEWORK_MCP_RESOURCE_URI
- FRAMEWORK_MCP_SERVICE_CREDENTIAL_FILE
- FRAMEWORK_MCP_ALLOWED_ORIGINS
- FRAMEWORK_MCP_ALLOWED_HOSTS

Build and run:

~~~bash
mvn -pl framework-mcp -am package
java -jar framework-mcp/target/framework-mcp-0.1.0-SNAPSHOT.jar
~~~

The server fails startup when required origin/host configuration is absent. Wildcard origins are rejected. See framework-mcp/README.md.

## Integration test console

The static framework-test-console directory is intended for a separate Cloudflare Pages project. Configure FRAMEWORK_CORS_ALLOWED_ORIGINS on Core and the corresponding FRAMEWORK_MCP_ALLOWED_ORIGINS / FRAMEWORK_MCP_ALLOWED_HOSTS on the adapter. See framework-test-console/README.md. The page keeps credentials in memory only and is not part of production runtime.

## Plugin package contract

A plugin JAR contains:
- `META-INF/framework/plugin.json`: versioned metadata validated against the schema shipped by `framework-api`;
- `META-INF/services/io.framework.api.plugin.FrameworkPluginProvider`: exactly one provider class declaration;
- a sibling file named `<artifact>.jar.sha256` containing the artifact's 64-character SHA-256 digest.

The scanner verifies package metadata and integrity, checks framework-api compatibility and plugin dependencies, rejects duplicate Action identifiers, and returns dependency-ordered descriptors without loading provider classes. The runtime coordinator persists verified artifacts by SHA-256 content address, provisions stable Node identities, manages durable installation and Node lifecycle state, starts providers outside database transactions, and atomically publishes all contributed Gate/Auth entries. Invocation draining protects disable, uninstall, and shutdown. On restart, active installations are rescanned from durable artifacts and recovered in dependency order before the application becomes ready. SHA-256 detects artifact corruption; it does not authenticate the publisher. Version 1 remains first-party/trusted only.

## Plugin runtime activation

Plugin recovery is opt-in. Set `FRAMEWORK_PLUGIN_ENABLED=true` and provide all of the following deployment properties:

- `framework.plugin.staging-root`: private writable staging directory;
- `framework.plugin.artifact-store-root`: persistent content-addressed artifact directory;
- `framework.plugin.framework-api-version`: exact framework-api compatibility version;
- a host-provided Spring bean implementing `PluginContextFactory`, receiving both the plugin ID and full Manifest. The host context supplies plugin configuration; service resolution is enforced by Core and does not trust the host context's `service` implementation.

The application fails startup if recovery is enabled but any active plugin cannot be recovered. It does not fabricate an empty plugin context or silently expose a partially recovered plugin. Plugin service access requires all three checks: the service is declared in the plugin Manifest, the platform has an active grant for that plugin/service/version, and the exact contract version is registered in the host `PluginServiceRegistry`. Core's `ManifestBoundPluginContext` invokes `PluginServiceAccessService` on every service lookup, so the host context cannot bypass these checks. Grant/revoke administration must itself be protected by the platform administrator authorization boundary. Keep the artifact store on persistent storage across deployments.

## Deployment limitation

The current plugin artifact store and invocation leases are process-local. Multi-instance plugin install/disable/uninstall is not supported until the shared artifact store, durable lifecycle propagation, per-instance participation, distributed invocation leases, liveness/fencing, and two-instance PostgreSQL acceptance tests are complete. Run one active Framework instance while using dynamic plugin lifecycle. Do not infer horizontal-scaling support from PostgreSQL sharing alone.

## Technology baseline

- Java 17
- Spring Boot 3.3.5
- PostgreSQL 16
- Flyway
- jOOQ
- Testcontainers for PostgreSQL integration tests

## Platform bootstrap

Application startup idempotently creates the reserved SYS/PLATFORM NodeType and the single active platform root Node. Their reserved IDs are stable; the bootstrap fails fast if those IDs already contain conflicting records.

## Run

Configure the database, signing secret, audience and administrator bootstrap as described in
[the deployment runbook](docs/runbooks/CORE_V1_DEPLOYMENT.md), then build and load the independent authentication JAR:

```bash
mvn -pl framework-core,framework-plugin-auth -am package
mkdir -p /absolute/deployment/startup-plugins
cp framework-plugin-auth/target/framework-plugin-auth-0.1.0-SNAPSHOT.jar /absolute/deployment/startup-plugins/
LOADER_PATH=/absolute/deployment/startup-plugins java -jar framework-core/target/framework-core-0.1.0-SNAPSHOT.jar
```

Run unit and PostgreSQL integration tests from the repository root:

```bash
mvn verify
```

PostgreSQL integration tests use Docker by default. To run the same database scenarios against
a dedicated local PostgreSQL test server, use `mvn clean verify -Dframework.test.local-postgres=true`.
The test account must be allowed to create databases; connection settings and isolation rules are
documented in [the acceptance harness](framework-acceptance-tests/README.md).
The MinIO suite still requires Docker and is reported as skipped when Docker is unavailable.
