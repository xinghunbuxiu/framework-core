# Framework MCP Adapter

Independent stateless MCP Streamable HTTP adapter for Framework Core.

## Contract

- MCP Java SDK 2.2.1, mcp-core and mcp-json-jackson2.
- POST endpoint: /mcp.
- Protocol: stateless Streamable HTTP 2026-07-28; no initialize handshake and no session ID.
- Supported methods: server/discover, tools/list, tools/call.
- Tool definitions come from the authenticated /gate/catalog response. Only active EXTERNAL actions are advertised.
- Tool calls invoke /gate/invoke; the adapter never calls Gate handlers, repositories, or plugin providers directly.
- A SERVICE bearer token is required for every MCP request. HUMAN credentials are forwarded separately only when the selected action requires HUMAN.
- Framework Gate remains the only authorization authority. Discovery does not grant permission.
- Origin and Host are validated before the adapter calls Core. Responses are no-store; tool-list cache hints are private with zero TTL.
- OAuth 2.1 authorization-server discovery is not implemented or claimed.

## Required environment

- FRAMEWORK_CORE_BASE_URL: absolute Core base URL.
- FRAMEWORK_MCP_ALLOWED_ORIGINS: comma-separated exact browser origins; wildcard origins are rejected.
- FRAMEWORK_MCP_ALLOWED_HOSTS: comma-separated exact public Host values, optionally using an explicit wildcard port such as mcp.example.com:*.

## Build and run

~~~bash
mvn -pl framework-mcp -am package
java -jar framework-mcp/target/framework-mcp-0.1.0-SNAPSHOT.jar
~~~

The service exposes /mcp on the configured Spring Boot server port. Deploy it separately from Core. Do not publish it until the environment variables, TLS termination, public Host allowlist, and SERVICE credentials are configured.

## Verification

The Maven test suite includes SDK-client integration tests for discovery, tools/list, tools/call, Gate-denial mapping, and invalid-input schema rejection before Gate dispatch; a GateClient forwarding test; and filter tests for invalid Host and invalid SERVICE token. The full repository CI is the release gate.
