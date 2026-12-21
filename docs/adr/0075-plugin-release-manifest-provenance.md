# ADR-0075: Plugin release-root provenance manifest (PLUG-02 slice)

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0004, ADR-0071, ADR-0013

## 背景

ADR-0071 可选择性组装一等插件 JAR + `.sha256` sidecar 的 release-root。运维侧仍缺少一份可机读的 provenance 文档，将 `pluginId` / `pluginVersion` / 制品文件名 / digest 与该 root 所对照的 `framework-api` 版本绑定。手工拷贝的 root 与 CI 发布步骤在该文档存在时，也需要 fail-closed 校验。

## 决定

1. release-root（及 assemble 目标）上的规范文件名：
   `release-manifest.json`。
2. Schema（`schemaVersion=1`）：
   - `frameworkApiVersion`（scan/assemble 所用的精确字符串）
   - `plugins[]` 按 **scan/依赖顺序**：
     `pluginId`、`pluginVersion`、`artifactFileName`、`artifactSha256`
3. `SelectiveReleaseAssembler` 在目标目录成功重新 scan 后写入 manifest（含空选择 → 空 `plugins`）。
4. `PluginReleaseManifest.verifyIfPresent`：
   - **absent** → no-op（仅有 sidecar 的遗留 root 仍有效）
   - **present** → 对 JSON/schema/API 版本不匹配，或相对已扫描集合的任意 pluginId/version/filename/sha256/顺序漂移 fail closed
5. `FirstPartyPluginReleaseSource` 在每次 scan 后执行 verify-if-present，使 install/list 路径拒绝仍附带 manifest 但已被篡改的 root。
6. sidecar SHA-256 校验仍是单个 JAR 完整性的权威依据；manifest 是 **集合 + 身份** 的 provenance 层。

## 非目标

- 完整密钥生命周期 / 注册表发布（签名验签见 ADR-0085）
- Marketplace 或第三方 provenance
- 要求每个遗留 release-root 都必须有 manifest（缺席仍允许）
- 对已组装集合的自动安装

## 后果

- 已组装的 root 为运维/CI 提供可复现的 provenance。
- 篡改 JAR 却留下过期 manifest 会在 verify 时失败。
- 完整 PLUG-02 发布流水线自动化在本 slice 之外仍为 PARTIAL；
  CI assemble smoke 见 ADR-0077。
