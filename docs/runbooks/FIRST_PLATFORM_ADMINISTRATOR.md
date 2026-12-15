# First Platform Administrator

## Purpose

Create the first HUMAN identity, its password credential, and its membership in the reserved Platform Administrator role in one operator-controlled startup transaction.

This is a one-time provisioning path. It is not a public registration endpoint and does not add an unauthenticated HTTP API.

## Preconditions

- PostgreSQL is reachable and Flyway migrations complete successfully.
- The Framework can start with its normal required configuration, including `FRAMEWORK_SERVICE_TOKEN_SIGNING_SECRET`.
- The operator can inject temporary environment variables through the deployment secret manager or process environment.
- No HUMAN credential already uses the chosen identifier.

The reserved Platform Root, HUMAN Identity type, Auth Role type, and Platform Administrator role are created by `PlatformBootstrap` before the provisioning event is handled.

## Provisioning

Inject these variables for exactly one startup:

| Variable | Required value |
|---|---|
| `FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED` | `true` |
| `FRAMEWORK_INITIAL_ADMINISTRATOR_DISPLAY_NAME` | Operator's display name |
| `FRAMEWORK_INITIAL_ADMINISTRATOR_IDENTIFIER` | Unique login identifier, normally an email address |
| `FRAMEWORK_INITIAL_ADMINISTRATOR_PASSWORD` | Initial password, at least 10 characters |

Supply the password through a secret manager. Do not put it in a command line, shell history, deployment manifest committed to Git, or application log.

Start the Framework normally. After PlatformBootstrap has initialized the reserved platform Nodes, the one-shot provisioner:

1. Creates and activates a HUMAN Identity Node.
2. Creates its PASSWORD credential using the existing PBKDF2-HMAC-SHA256 password hasher.
3. Creates the platform-declared `AUTH.MEMBER_OF` relation to the reserved Platform Administrator role.
4. Commits the identity, credential, and membership in the same transaction.

The provisioner is activated only when `framework.auth.initial-administrator.enabled=true`. A missing display name, identifier, or password fails provisioning; it does not create a partial identity.

The persistent `fw_platform_bootstrap_state` row is locked and checked in the same transaction. On a fresh installation it begins as `PENDING`; successful identity, credential and membership creation changes it to `COMPLETED`. The alternate `framework.auth.bootstrap-administrator-human-node-id` enrollment path uses the same marker. On upgrade, V51 marks the bootstrap complete when an active permanent Platform Administrator already exists.

## Immediately after successful startup

Remove all four `FRAMEWORK_INITIAL_ADMINISTRATOR_*` variables from the deployment environment and secret injection configuration. In particular, set `FRAMEWORK_INITIAL_ADMINISTRATOR_ENABLED=false` or omit it.

Do not leave the initial password in the running service configuration. The persistent bootstrap marker makes this operation one-shot. If the switch is accidentally enabled after completion, startup fails closed before creating another HUMAN identity. Do not clear or reset the marker to provision another administrator.

## Verify

Authenticate using the normal HUMAN login endpoint:

```http
POST /auth/human/login
Content-Type: application/json

{
  "identifier": "<the configured identifier>",
  "password": "<the configured password>"
}
```

A successful response contains a HUMAN access token and refresh token. Never include either token in support tickets or logs.

Then verify the database state using a read-only database session. Bind the identifier as a parameter; do not paste the password:

```sql
\\set identifier 'the-configured-login-identifier'

SELECT n.id, n.status, c.status AS credential_status,
       r.status AS administrator_membership_status
FROM fw_auth_human_credential c
JOIN fw_node n ON n.id = c.human_identity_node_id
JOIN fw_node_relation r
  ON r.source_node_id = n.id
 AND r.target_node_id = '00000000-0000-4000-8000-000000000008'
 AND r.relation_type = 'AUTH.MEMBER_OF'
 AND r.declared_by_node_id = '00000000-0000-4000-8000-000000000002'
WHERE c.normalized_identifier = lower(trim(:'identifier'));
```

Expected result: exactly one row, with the HUMAN Node, credential, and membership all `ACTIVE`.

## Failure and recovery

- If provisioning fails, the transaction rolls back the newly created HUMAN Node, credential, and membership together. Correct the reported cause and retry with the same identifier only after confirming that no credential with that identifier exists.
- If the identifier is already in use, choose the existing account's intended recovery process; do not create a second account with a modified identifier just to bypass the conflict.
- If the HUMAN membership was later revoked or suspended, a restart does not restore it. The bootstrap marker remains completed and relation history is authoritative.
- If the bootstrap marker is completed but no active permanent Platform Administrator remains, Core startup fails closed. Do not clear the marker or edit relation rows to bypass this check; use a separately reviewed recovery procedure.
- The Platform Administrator membership must be permanent; the Auth role-management path rejects a finite `validUntil`.
- A HUMAN identity that has ever held the reserved Platform Administrator role cannot be archived or deleted, even after demotion.
- A signed-in HUMAN may change its own password through Gate action `auth.human.password.change`, using its current password and a new 10–256 character password. The action requires a valid HUMAN access token in `X-Human-Authorization`; it is not a SERVICE/MCP action.
- A successful password change increments credential revision and revokes every active session, refresh token, and session-bound OAuth grant. The current session is revoked too; sign in again with the new password.
- Password change does not change Platform Administrator membership. Administrator reset for another HUMAN and password recovery without the current password are not implemented; do not bypass the credential lifecycle manually.
- If the reserved Platform Administrator role's own action grants are invalidated, startup fails closed. Do not edit the database to reactivate them. Restore platform authorization through a reviewed, explicit administrative recovery procedure.
- If the initial account password is exposed, rotate/revoke its credential through the credential lifecycle service and issue a new credential under the normal secured administration workflow.

## Existing-identity enrollment

For an already-created, active HUMAN identity, the property `framework.auth.bootstrap-administrator-human-node-id` can enroll that exact Node during PlatformBootstrap. Its value must be the existing HUMAN Node UUID. It does not create a HUMAN identity or password credential. It shares the persistent one-shot marker with the environment-variable flow. Existing membership history is never reactivated automatically; if the marker is already completed or that identity has historical administrator membership, startup fails closed.
