# Runbook: 存量 APP 补 `attributes.appCode`

- Relates: ADR-0161, ADR-0167
- Audience: Platform administrators

## Why

`CallerApp` / APP_OWNED Host 隔离以 ACTIVE `SYS/APP` Node 的 `attributes.appCode` 为归属键。
缺失则 Storage/Payment 等 Gate 路径 fail closed。历史 APP 可能只有显示名、无 `appCode`。

## Rules

1. `appCode` 格式：`^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$`，长度 3–128。
2. 全平台唯一（`ux_fw_node_attr_app_code`）。
3. **激活** PENDING APP 前必须已写入 `appCode`（`NodeService.activatePending` 强制）。
4. 已 ACTIVE 但缺码：用 Node attributes replace/patch 补齐；勿清掉已有码。

## Find missing

```sql
SELECT n.id, n.name, n.status, a.attributes
FROM fw_node n
JOIN fw_node_attr a ON a.node_id = n.id
WHERE n.type_id = '00000000-0000-4000-8000-000000000003'
  AND n.status IN ('PENDING', 'ACTIVE')
  AND (
    NOT (a.attributes ? 'appCode')
    OR NULLIF(btrim(a.attributes->>'appCode'), '') IS NULL
  );
```

## Repair

1. Gate / 管理台：对目标 Node 执行 attributes **replace** 或 **patch**，写入唯一 `appCode`。
2. 若仍为 PENDING：再 `activatePending`。
3. 验证：该 App 的 SERVICE 令牌调用需 CallerApp 的 Gate 应能解析 `ownerAppCode`。

## Non-goals

- 不自动从显示名生成生产 `appCode`（避免冲突与语义漂移）。
- 不把 `legacy.unscoped` 业务行自动迁到某 App（另运维切片）。
