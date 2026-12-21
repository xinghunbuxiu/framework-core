# ADR-0077: CI first-party release assemble smoke (PLUG-02 slice)

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0071, ADR-0075, ADR-0004

## 背景

ADR-0071/0075 提供选择性 assemble 与 `release-manifest.json` provenance。
CI 此前只打包测试 fixture JAR；生产一等插件的 assemble + manifest verify
未在每次 push 上演练，发布路径回归可能悄无合入。

## 决定

1. 固定 **smoke selection**（彼此无 JAR 依赖；Host SPI 组合仍可选）：
   `payment`、`organization`、`event`、`scheduler`。
2. 运维/CI 入口：`scripts/ci-assemble-first-party-smoke.sh <target-root>`
   - 对 smoke selection 调用 `assemble-selective-release.sh`
   - 运行 `PluginReleaseManifestVerifyMain`（fail closed）
   - 断言 manifest 恰好列出上述四个 `pluginId`（顺序可随 scan）
3. GitHub Actions `CI` job 在 `mvn verify` 之后跑 smoke，将组装后的 root
   作为构建产物上传，并对新脚本做 `sh -n` 检查。
4. 冒烟随后对临时 registry 做 publish→sync→verify（ADR-0091），断言 `index.json`
   的 `current` 与条目非空。
5. 发布者 Ed25519 签名强制验签仍可选（ADR-0085）；HTTP/OCI 远程协议不在 v1。

## 非目标

- 自动安装到运行中的 Core
- 每次 PR 组装全部一等插件（仅 smoke 子集）
- HTTP/OCI 远程注册表

## 后果

- Release assemble + manifest + 文件系统 registry 发布路径持续被验证。
- 产物上传为运维提供每个 SHA 可复现的样例 release-root。
