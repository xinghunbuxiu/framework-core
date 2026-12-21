# ADR-0041: Storage PROVIDER (RustFS / S3-compatible) in io.framework.storage

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0039, enterprise-server-sdk `sys_oss_config` / `RustOssStrategy`

## Context

ADR-0039 shipped OBJECT + local blob only. Old enterprise SDK configured RustFS/MinIO/云厂商
via `oss.providers.*` + `sys_oss_config` (AK/SK, endpoint, bucket). That capability belongs in
the same first-party plugin `io.framework.storage`, not a separate OSS plugin.

## Decision

1. Same plugin contributes a second Node:
   - `APP.io.framework.storage/PROVIDER` — storage backend catalog
2. Provider row (Host `fw_plugin_storage_provider`):
   - `providerId`, `displayName`, `providerType` (`LOCAL` | `S3`)
   - `endpoint`, `region`, `bucketName`, `prefix`, `domain` (S3 fields; null for LOCAL)
   - `credentialSecretRef` — Secret Center handle; plaintext JSON
     `{"accessKey":"...","secretKey":"..."}` (required for `S3`, forbidden for `LOCAL`)
   - `isDefault`, `status`, `revision`, timestamps
3. `S3` covers RustFS、MinIO、通用 S3 兼容；不按云厂商拆插件。
4. OBJECT gains `providerId`; put/open route by provider type.
5. Gate (plugin):
   - `storage.provider.create|update|disable|get|list|set-default`
   - `storage.object.put` optional `providerId` (else default ACTIVE provider)
   - `storage.object.presign-put` / `presign-get` — S3 only; returns URL + headers; never echoes AK/SK
6. Plugin asserts secret usability and resolves credentials; Host performs LOCAL disk or
   S3-compatible I/O with caller-supplied keys (Host does not call Secret SPI).
7. Exclusive SPI remains `framework.storage.object` / `1.0.0` (providers + objects).

## Non-goals

- Porting `sys_oss` / `sys_oss_config` tables or YAML plaintext keys
- Aliyun/Tencent/Huawei/Qiniu proprietary SDKs (use S3-compatible or later adapters)
- Multipart resumable upload UI

## Consequences

- Installing storage plugin enables both local and configured RustFS/S3 backends.
- Default LOCAL provider is seeded so existing local put keeps working without config.
