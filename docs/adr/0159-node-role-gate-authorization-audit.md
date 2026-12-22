# ADR-0159: Node / Role / Gate authorization audit closeout

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0005, ADR-0008, ADR-0044
- Audit artifact: `docs/audits/NODE_ROLE_GATE_AUTHORIZATION_AUDIT.md`

## Context

Deploy-prep required a final Node/Role/Gate authorization audit covering role scope and Framework-global vs App-owned business roles. Invocation-time exact-action evaluation and Platform Administrator continuity were already implemented; the written audit and full platform-owned grant boundary were incomplete.

## Decision

1. Accept the audit artifact as the authoritative closeout for DELIVERY_CONTROL remaining item #2.
2. Platform-owned Gate action grants may target only the reserved Platform Administrator role when the Gate entry's target Node is PLATFORM, AUTH, PLUGIN, or SECRET — independent of action-name prefix (`AuthRoleService.isPlatformOwnedAdminTarget`).
3. Clarify ADR-0005: admin `auth.role.create` creates Framework capability RBAC roles only; App business roles never use `AUTH_ROLE` / platform catalog.

## Consequences

- Grant policy matches bootstrap/registrar ownership for Framework admin Nodes.
- Framework-global vs App business role boundary is frozen in the audit doc with code evidence.
