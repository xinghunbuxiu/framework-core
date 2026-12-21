# ADR-0123: Plugin Release Registry — 原子 sync 与单实例发布互斥

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0091

## Context

ADR-0091 的 publish 已用 `releases/<id>.staging` + rename。但 `syncToReleaseRoot`
曾先删除目标再复制：中途失败会清空正在使用的 release-root。

## Decision

1. **sync 原子切换**（同文件系统目录 rename）：
   - 复制到 `target.staging`
   - 校验 staged `release-manifest.json` 存在
   - 若 `target` 存在 → rename 为 `target.previous`
   - rename `target.staging` → `target`
   - 删除 `target.previous`
   - 任一步失败：尽量把 `previous` 恢复为 `target`，并清理未激活 staging
2. **publish 单实例互斥**：`registryRoot/.publish.lock` 上 `FileChannel.tryLock()`；
   拿不到锁则 fail-closed。不引入跨主机分布式锁。
3. publish 在 staging 复制失败时清理残留 staging，不更新 index/current。

## Non-goals

- Core 运行时热切换 release-root
- 跨主机/多实例协调
- HTTP/OCI 注册表

## Consequences

- sync 失败不会留下空的活动 release-root（在 previous 可恢复的前提下）。
- 并发 publish 在同一 registryRoot 上串行化。
