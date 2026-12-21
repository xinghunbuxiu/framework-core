# ADR-0039: File & Storage plugin (upload first slice)

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0038, PLUGIN_ECOSYSTEM_PLAN File & Storage

## Context

Apps need a Framework-owned upload/object catalog. Generic file storage was excluded from
Core v1 product surface (`ARCHITECTURE_BASELINE` §10) but belongs as an **optional
first-party plugin**, not Host product logic. Gate is JSON-oriented; large binary APIs
come later via presigned URLs.

## Decision

1. First-party plugin `io.framework.storage` contributes
   `APP.io.framework.storage/OBJECT`.
2. Account of an object is **storage metadata only** (no org/payment trees):
   - `objectId`, `displayName`, `contentType`, `sizeBytes`, `contentSha256`
   - `ownerAppCode`, `status`, `revision`, timestamps
3. Host table `fw_plugin_storage_object` + local content-addressed blob root
   (`framework.storage.blob-root`). Bytes live on Host disk keyed by SHA-256; metadata
   in PG.
4. Exclusive SPI `framework.storage.object` / `1.0.0` → owner `io.framework.storage`,
   ACTIVE-only register.
5. Gate actions (EXTERNAL):
   - `storage.object.put` — base64 body, max 2 MiB (first slice); returns metadata
   - `storage.object.get` — metadata only (never bytes on Gate)
   - `storage.object.list` — by optional `ownerAppCode`
   - `storage.object.disable` — soft disable
6. Process-local SPI may `openMaterial(objectId)` for other plugins via Core
   (Android-style composition); Gate never echoes plaintext/base64 of stored objects
   after put.

## Non-goals

- S3/MinIO/OSS adapters (later provider SPI)
- Multipart / resumable / presigned HTTP upload in this slice
- Arbitrary public CDN URLs
- JAR/plugin artifact upload (still release-root only)

## Consequences

- Upload is opt-in by installing the storage plugin.
- Callers that need org scoping pass their own opaque IDs in `displayName` / App logic;
  storage does not embed organization.
