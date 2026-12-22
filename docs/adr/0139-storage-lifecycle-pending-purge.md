# ADR-0139: Storage 对象生命周期与 PENDING 预签名

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0039, ADR-0041

## Context

批次 D 要求 disable 真正清理 blob、预签名未确认不得任意登记。此前 disable 仅改状态；confirm-presign 可写入任意 storageKey。

## Decision

1. 对象状态增加 `PENDING`；`presign-put` 写入 PENDING 行（含 `storage_key`/`expires_at`）。
2. `confirm-presign-put` 仅提升匹配 key 的 PENDING；校验 size ≤ Gate put 上限；过期拒绝。
3. `disable`：ACTIVE→DISABLED；若无其他 ACTIVE/PENDING 引用同 key，LOCAL 删除文件；S3 在传入凭证时 DeleteObject。已 DISABLED 幂等返回。
4. `purgeExpiredPending` + Host Runner：删除过期 PENDING 元数据（S3 blob 无凭证时 best-effort 仅元数据）。
5. **非目标**：multipart、跨 Provider 迁移、内容扫描、live MinIO/RustFS 验收（无测试容器时标 PARTIAL）。

## Consequences

- LOCAL put→disable→blob 消失可单测证明。
- S3 完整 purge/orphan 需凭证或 Testcontainers，未接通前 PARTIAL。
