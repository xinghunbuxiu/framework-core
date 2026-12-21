# ADR-0091: 一等插件 release 注册表发布（PLUG-02 切片）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0071, ADR-0075, ADR-0077, ADR-0085, ADR-0090

## 背景

已有选择性组装（ADR-0071）、出处清单（ADR-0075）与发布者签名（ADR-0085）。
运维仍缺「把已校验的 release-root **不可变地**记入注册表、可回滚指针、再同步到
Core 的 `framework.plugin.release-root`」的标准路径。本切片不引入 HTTP 市场。

## 决定

### 1. 注册表布局（文件系统）

```
<registryRoot>/
  index.json
  current                 # 单行 releaseId（非符号链接，便于跨平台/rsync）
  releases/<releaseId>/   # 不可变 release-root 快照
```

### 2. 发布语义

1. 源目录必须通过扫描 + `release-manifest.json` 校验（与 VerifyMain 同严）
2. 若配置要求签名，则校验 `release-manifest.sig`
3. 复制到 `releases/<releaseId>.staging`，再原子 rename 为 `releases/<releaseId>`
4. 更新 `index.json`（追加条目；同 `releaseId` 已存在则 fail-closed）
5. 可选 `--set-current`：写 `current` 指针

`releaseId`：运维指定；推荐 UTC 时间戳或构建号；字符集 `[A-Za-z0-9._-]+`，长度 ≤ 64。

### 3. 同步到 Core

`scripts/sync-plugin-release-from-registry.sh` 将 `current`（或指定 id）
**原子镜像**到目标 `release-root`（staging → previous 交换；见 ADR-0123）。
Core 仍只读配置的 release-root，不直接挂载整个 registry。

### 4. CLI / 脚本

- `PluginReleaseRegistryPublishMain`
- `scripts/publish-plugin-release-registry.sh`
- CI：组装后 publish 到临时 registry 并校验 index

## 非目标

- HTTP/OCI 远程注册表协议
- Core 运行时热切换 release-root
- 制品 GC、跨地域复制

## 后果

- PLUG-02「注册表发布」在文件系统语义下可验收；HTTP 市场仍不在 v1。
- 与 ADR-0090 公钥信任正交：发布可强制签名，Core 用配置/Gate 公钥验签。
