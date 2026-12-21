# 选择性插件 release-root（REL-01）

**规范契约：** ADR-0071；出处清单 ADR-0075；发布者签名 ADR-0085；公钥生命周期 ADR-0090；
注册表发布 ADR-0091；CI 冒烟 ADR-0077。

从选定的一等插件组装最小 `framework.plugin.release-root`。
声明的 JAR `dependencies` 会展开；缺失/不兼容依赖 fail-closed。
Host SPI 组合（例如 Scheduler→Event）**不是** JAR 依赖——部署需要时须把对应插件
一并纳入选择集。

## 组装

```bash
./scripts/assemble-selective-release.sh /var/framework/plugin-releases \
  payment organization event scheduler
```

短名：`payment` `organization` `event` `scheduler` `integration` `storage`
`messaging` `workflow` `search` `reporting` `ai` `test`。

组装成功后写入 `release-manifest.json`（ADR-0075）。**不会**自动写入签名；
需要发布者证明时另签：

```bash
# 生成密钥对（私钥勿入库）
java ... PluginReleaseManifestSignMain --generate-keypair
# 对已有 manifest 签名
java ... PluginReleaseManifestSignMain /var/framework/plugin-releases '<privateKeyPkcs8Base64>'
```

## 配置 Core

```properties
framework.plugin.enabled=true
framework.plugin.release-root=/var/framework/plugin-releases
# 可选：受信 Ed25519 公钥（逗号分隔 Base64）；有 release-manifest.sig 时验签
# framework.plugin.release.trusted-ed25519-public-keys=<publicKeyX509Base64>
# 可选：强制要求签名
# framework.plugin.release.require-publisher-signature=true
```

也可经平台管理员 Gate 登记/吊销受信公钥（ADR-0090；与配置 CSV 合并验签）：
`plugin.publisher-key.register` / `list` / `revoke`。私钥永不入库。

随后经 Gate 按 `pluginId` + `pluginVersion` 安装/激活
（`plugin.installation.releases.list` / `plugin.installation.install`）。
安装/启用时依赖插件须已在进程内 ACTIVE。

## 注册表发布与同步（ADR-0091）

将已校验的 release-root **不可变**写入文件系统注册表，再镜像到 Core 使用的目录：

```bash
./scripts/publish-plugin-release-registry.sh \
  /var/framework/plugin-releases /var/framework/plugin-registry
# 可选：指定 releaseId、受信公钥 CSV、requireSignature、setCurrent

./scripts/sync-plugin-release-from-registry.sh \
  /var/framework/plugin-registry /var/framework/plugin-releases-live current
```

注册表布局：`index.json`、`current`、`releases/<releaseId>/`、`.publish.lock`。
sync 经 `target.staging` / `target.previous` 原子切换（ADR-0130）；失败时保留原活动目录。
Core 仍只配置 `framework.plugin.release-root` 指向同步后的目录（不直接挂载整个 registry）。

## 空选择

脚本拒绝「无短名」；Core-only 请使用空的 release-root 目录（扫描器接受空集）。

## CI 冒烟（ADR-0077 / ADR-0091）

```bash
./scripts/ci-assemble-first-party-smoke.sh /tmp/framework-first-party-release-root
```

组装 `payment` `organization` `event` `scheduler`，要求存在
`release-manifest.json`，经 `PluginReleaseManifestVerifyMain` fail-closed；
并 publish→sync 一轮校验 `index.json`。
GitHub Actions 将组装根上传为 CI artifact。
验签可将受信公钥作为 VerifyMain 第 3 参传入（ADR-0085）。
