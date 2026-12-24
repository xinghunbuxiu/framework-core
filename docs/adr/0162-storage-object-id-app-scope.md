# ADR-0162: Storage objectId 作用域为 APP 内唯一

- Status: Accepted
- Date: 2026-12-24
- Decision owners: Framework Core
- Relates to: ADR-0039, ADR-0139, ADR-0161

## Context

ADR-0161 已按 CallerApp 完成对象内容隔离与 Provider 归属，但
`fw_plugin_storage_object.object_id` 仍是**全平台主键**。结果是：

- App A 占用 `invoice.2026` 后，App B 同名 put 得到全局 `409`；
- B 无法读写 A 的内容，却能探测占用并抢占常用名（命名空间 DoS）。

这与 ADR-0161「Android 私有目录」心智不一致：逻辑文件名应在 APP 内解释。

## Decision

1. **`objectId` 是 APP-local 逻辑名**：唯一约束为 `(owner_app_code, object_id)`。
2. **Gate / Host API 继续收短 `objectId`**；租户只来自可信 `ownerAppCode`（CallerApp），
   不要求客户端传全局前缀。
3. **所有按 ID 的读写必须带 owner**（与 0161 Host SPI 一致）；禁止「无 owner 的全局 get」。
4. **冲突语义**：同 APP 重复 ID → `409 Object already exists`；不同 APP 同名 → 各自成功。
5. **错主与不存在不可区分**（404 / Gate missing）。
6. **物理 blob key** 必须落在 `apps/<ownerAppCode>/…` 下（provider.prefix 为空或非该前缀时由 Host 强制嵌套）；逻辑名 ≠ 存储键。
7. **本 ADR 不改** Secret `ref_id`、Export `exportId`、Provider `provider_id` 的全局唯一
  （另立项）；`storage.local.<appCode>` 保留 ID 规则仍按 0161。
8. **live S3**：无真实环境则 Storage 行保持 PARTIAL。

## Consequences

- Flyway：主键从 `object_id` 改为 `(owner_app_code, object_id)`。
- put/presign 存在性检查与 confirm/disable/purge 的行锁均按 `(owner, id)`。
- Reporting 默认 `rpt.<exportId>` 落入调用方 APP 名空间，不再与他 APP 撞全局 ID。
- 共享桶/空 prefix 时仍不会跨 APP 撞物理 key；错主/缺失 provider 统一 NOT_FOUND。
