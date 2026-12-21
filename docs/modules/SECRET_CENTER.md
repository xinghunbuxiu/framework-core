# Secret Center (`SYS/SECRET`)

Framework-owned credential handle catalog and managed ciphertext store.

## Boundary

- Reserved Node: `SYS/SECRET` (stable bootstrap IDs)
- Administration only via Gate actions below (HUMAN Platform Administrator)
- Gate responses never include plaintext material
- In-process resolve: `io.framework.api.secret.SecretMaterialAccess`
  (`framework.secret.material` / `1.0.0`)

## Actions

| Action | Purpose |
|---|---|
| `secret.ref.register` | Register/upsert opaque handle metadata |
| `secret.ref.list` | List metadata (`hasMaterial` flag only) |
| `secret.ref.get` | Get one handle metadata |
| `secret.material.put` | Upload plaintext; persist AES-GCM ciphertext under the **active** key version |
| `secret.key-ring.status` | Active / known key-version labels + pending reencrypt count (no key material) |
| `secret.material.reencrypt` | Re-encrypt historical ciphertext to the active key version (resumable) |

## Handle format

`secret:<id>` or `certificate:<id>`. Plaintext-looking values are rejected.

## Configuration

- `framework.secret-material.master-key` — **required** base64 32-byte AES key (active; no local substitute)
- `framework.secret-material.key-version` — **required** active key version label (new writes)
- `framework.secret-material.previous-keys.<version>` — optional historical keys for decrypt-only

Decrypt always selects the key by the row’s stored `keyVersion`. Unknown versions fail closed.

See ADR-0028 and ADR-0127. Rotation runbook: `docs/runbooks/SECRET_KEY_ROTATION.md`.
