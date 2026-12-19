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
| `secret.material.put` | Upload plaintext; persist AES-GCM ciphertext |

## Handle format

`secret:<id>` or `certificate:<id>`. Plaintext-looking values are rejected.

## Configuration

- `framework.secret-material.master-key` — **required** base64 32-byte AES key (no local substitute)
- `framework.secret-material.key-version` — **required** key version label

See ADR-0028.
