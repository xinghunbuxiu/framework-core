# ADR-0080: Search — revision-guarded index update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0048, ADR-0076, ADR-0078, ADR-0079

## 背景

ADR-0048 交付了 `search.index.list|get|create|disable`，无 update。运维
无法在不禁用/重建的情况下重命名 ACTIVE 索引。目录 update 已在
scheduler/messaging/workflow 建立。

## 决定

1. 开放 `search.index.update`（EXTERNAL；客户端认证 + 授权）。
2. 输入（仅 ACTIVE，revision-guarded）：
   - 必填：`indexId`、`displayName`、`expectedRevision`
3. Host `SearchIndexAccess.update(indexId, displayName, expectedRevision)` 成功时
   递增 revision；revision/status 不匹配时冲突。
4. 查询账本行保留同一 `indexId`；重命名不改写历史。

## 非目标

- 真实搜索引擎的 mapping/schema 变更
- 更改 `indexId`

## 后果

- 索引显示名在乐观并发下可变更。
