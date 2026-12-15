# Framework MCP Adapter

Independent stateless MCP Streamable HTTP resource server for Framework Core.

## Security contract

- MCP endpoint: `/mcp` (Streamable HTTP protocol methods are protected; only CORS preflight `OPTIONS` bypasses bearer validation).
- Protocol: stateless Streamable HTTP; no MCP session ID.
- Agent requests carry an OAuth 2.1 Bearer access token, not a Framework SERVICE credential.
- The adapter obtains its own short-lived SERVICE token using server-side credentials. The SERVICE secret is never sent to the agent.
- Every incoming OAuth token is introspected by Core against the exact configured protected-resource URI. Inactive, revoked, expired, wrong-issuer-installation, or wrong-resource tokens are rejected.
- The token must include the `mcp:tools` scope.
- Only when a HUMAN-required tool is actually invoked, the adapter exchanges the validated OAuth grant for a short-lived HUMAN assertion bound to the original HUMAN session. Tool discovery and SERVICE-only actions do not create delegated HUMAN assertions. It never forwards the agent's OAuth token as a HUMAN bearer. The delegated assertion is a distinct `delegated_human` token, bound to the configured Gate audience and the authenticated SERVICE identity, persisted for one-time consumption, and sent only as `X-Delegated-Human-Authorization`. It is used only for actions that require both SERVICE and HUMAN authentication.
- Gate remains the final capability authorization authority. OAuth consent does not bypass service permissions, HUMAN roles, app permissions, or action authorization.
- Tool catalogs are loaded for the current server request; OAuth identity and resource context are request-scoped. A client host must separately retain the originating MCP connection when routing same-named tools across multiple servers.
- Origin and Host are validated before Core is called. Responses are no-store.
- OAuth protected-resource metadata is published by Core at `/.well-known/oauth-protected-resource/mcp`; the bearer challenge advertises that metadata URL.

## Required MCP environment

- `FRAMEWORK_CORE_BASE_URL`: absolute Core base URL.
- `FRAMEWORK_MCP_RESOURCE_URI`: canonical public resource URI, e.g. `https://mcp.example.com/mcp`. It must exactly match Core's OAuth resource configuration and the OAuth client registration.
- `FRAMEWORK_MCP_SERVICE_CLIENT_ID`: server-side Framework SERVICE client ID.
- `FRAMEWORK_MCP_SERVICE_CLIENT_SECRET`: server-side Framework SERVICE secret. Keep it in the deployment secret store; never provide it to an MCP user or agent.
- `FRAMEWORK_MCP_ALLOWED_ORIGINS`: comma-separated exact browser origins; wildcard origins are rejected.
- `FRAMEWORK_MCP_ALLOWED_HOSTS`: comma-separated exact public Host values, optionally using an explicit wildcard port such as `mcp.example.com:*`.

## Required Core environment

- `FRAMEWORK_AUTH_ISSUER_URI`: canonical public Auth issuer URI, e.g. `https://auth.example.com`.
- `FRAMEWORK_AUTH_OAUTH_RESOURCE_URI`: exact same URI as `FRAMEWORK_MCP_RESOURCE_URI`.
- `FRAMEWORK_AUTH_OAUTH_INTROSPECTION_ALLOWED_SERVICE_CLIENT_IDS`: comma-separated SERVICE client IDs allowed to introspect OAuth tokens and obtain delegated HUMAN assertions. Include the MCP SERVICE client ID only.
- `FRAMEWORK_AUTH_GATE_AUDIENCE_URI`: required exact Gate audience URI for the Core deployment (for example, `https://framework.example.com/gate`). Core fails startup when it is missing or blank. The same value is embedded in SERVICE access tokens and one-time delegated HUMAN assertions. Each independent Core deployment must use a unique audience plus an independent `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`.
- `FRAMEWORK_AUTH_BROWSER_ALLOWED_ORIGINS`: exact browser origin(s) allowed to submit HUMAN login and consent forms.
- `FRAMEWORK_AUTH_BROWSER_COOKIE_SECURE`: keep `true` in production.
- `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`: existing Core token-signing secret; at least 32 bytes.

Core exposes:
- `/.well-known/oauth-authorization-server`
- `/.well-known/oauth-protected-resource/mcp`
- `/oauth/authorize` and `/oauth/authorize/decision`
- `/oauth/token`
- SERVICE-protected internal endpoints `/oauth/introspect` and `/oauth/delegate-human`

Register the OAuth client with the exact redirect URI, resource URI, and `mcp:tools` scope. Public clients must use Authorization Code + PKCE S256. Confidential clients use `client_secret_basic`; their secret remains server-side.

## Build and run

~~~bash
mvn -pl framework-mcp -am package
java -jar framework-mcp/target/framework-mcp-0.1.0-SNAPSHOT.jar
~~~

Deploy the adapter separately from Core. Do not publish it until both Core and MCP environment variables, service permissions, TLS termination, public Host allowlist, and OAuth client registration are configured.

## Verification

The Maven test suite covers SDK-client discovery/list/call, Gate-denial mapping, invalid-input schema rejection before Gate dispatch, per-tool HUMAN delegation, exact OAuth resource matching, protected non-POST transport requests, inactive OAuth token rejection, and the adapter's server-side SERVICE identity boundary. Full repository CI is the release gate.

Dynamic Client Registration is not enabled by this adapter; OAuth clients are provisioned through Framework Auth administration.
