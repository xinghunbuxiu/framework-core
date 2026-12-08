# Plugin Package Contract

Status: implemented metadata contract and scanner; runtime integration pending
Date: 2026-12-08

## Artifact layout

A plugin is a single shaded Maven JAR. The installed artifact has one adjacent checksum file:

- plugin.jar
- plugin.jar.sha256

The JAR must contain:
- META-INF/framework/plugin.json
- META-INF/services/io.framework.api.plugin.FrameworkPluginProvider
- provider implementation and its packaged dependencies

The checksum sidecar contains exactly 64 hexadecimal SHA-256 characters and a trailing newline. Missing or mismatched checksums reject the entire scan.

## Manifest example

```json
{
  "schemaVersion": 1,
  "pluginId": "io.example.image",
  "pluginVersion": "1.0.0",
  "frameworkApi": {
    "minimumInclusive": "0.1.0-SNAPSHOT",
    "maximumExclusive": "1.0.0"
  },
  "dependencies": [],
  "nodeContributions": [
    {
      "contributionKey": "image-converter",
      "nodeType": "APP.image/CONVERTER",
      "entries": [
        {
          "action": "image.convert",
          "exposure": "EXTERNAL",
          "clientAuthentication": "REQUIRED",
          "humanAuthentication": "NOT_REQUIRED",
          "authorization": "REQUIRED",
          "inputSchema": { "type": "object" },
          "outputSchema": { "type": "object" }
        }
      ]
    }
  ]
}
```

The manifest does not contain a Node UUID. contributionKey is stable within the plugin; the runtime will resolve or provision the actual Node identity when the runtime coordinator is implemented.

## Scanner contract

The scanner accepts an explicit plugin directory and the running framework-api version. It:
1. scans JAR files in deterministic filename order;
2. verifies the adjacent SHA-256 sidecar;
3. validates plugin.json using the schema shipped in framework-api;
4. validates plugin/API/dependency version ranges;
5. validates exactly one ServiceLoader provider declaration without loading that class;
6. rejects duplicate plugin IDs, contribution keys, and global Action identifiers;
7. rejects missing dependencies and dependency cycles;
8. returns an immutable dependency-ordered result.

The scan is all-or-nothing: an invalid artifact rejects the scan result rather than exposing a partial plugin set. An empty directory is a valid empty desired state.

The scanner does not instantiate provider classes, create Nodes, write database state, register Gate/Auth entries, or execute plugin code. Installation-triggered rescan and runtime activation are separate responsibilities not yet implemented.

## Trust boundary

Version 1 accepts only internally maintained first-party plugins. SHA-256 sidecars detect accidental or malicious artifact modification only when the expected digest is obtained from a trusted installation channel; they do not prove publisher identity. Signature verification and signing-key lifecycle must be completed before any external publisher or arbitrary uploaded JAR is trusted.
