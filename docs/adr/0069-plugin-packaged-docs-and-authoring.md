# ADR-0069: Plugin-packaged docs and first-party authoring contract

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0004, ADR-0038

## Context

First-party plugins are independently installable. Central Framework docs cannot be
edited every time a plugin is added. Apps and agents discover **capabilities** from
Gate catalog; they also need **human/AI contracts** without a stale master list.

Plugin authoring was previously tribal knowledge (runbooks + ADRs only). Without a
hard packaging rule, docs drift outside the artifact and new plugins can be written
ad hoc against Core internals.

## Decision

### 1. Docs live inside the plugin JAR

Required entries (UTF-8, non-empty):

- `META-INF/framework/plugin.json` (existing)
- `META-INF/framework/README.md` — human install/use surface（正文简体中文，ADR-0084）
- `META-INF/framework/AI_CONTRACT.md` — AI/engineer change contract（正文简体中文，ADR-0084）

`PluginScanner` rejects artifacts missing either doc file (fail closed).

Central `docs/runbooks/*` may mirror or point to packaged README; **canonical** is
the JAR. Framework overview docs describe **discovery only** (catalog / package
layout), not a living plugin inventory.

### 2. Authoring is gated by contract, not by updating Framework prose

New first-party plugins MUST follow `docs/PLUGIN_AUTHORING.md`:

- ADR before Host tables / Gate surface
- depend only on `framework-api` (no plugin→plugin JAR; no Core internals)
- composition via Gate / Host SPI + opaque caller context (ADR-0038)
- `requiredServices` are needs, not grants
- HostInstall (or equivalent) acceptance for installable plugins

### 3. Runtime docs Gate (read-only)

SYS/PLUGIN exposes:

- `plugin.docs.list` — installed pluginId → available packaged doc names
- `plugin.docs.get` — `README.md` | `AI_CONTRACT.md` content from the verified
  content-addressed JAR

Both are EXTERNAL, SERVICE-authenticated, Framework-authorized (not Platform
Administrator–only). Responses never include filesystem paths or artifact keys
beyond the existing SHA-256 digest already used on installation views.

## Non-goals

- Third-party plugin marketplace docs
- Auto-generating README from plugin.json
- Replacing ADR history with packaged short docs

## Consequences

- Adding a plugin does not require editing Framework “what we have” chapters.
- Incomplete packages fail scan before install.
- App/agent workflow: discover actions via catalog; read packaged docs via
  `plugin.docs.*` (after grant) or from the release artifact.
