# ADR-0090: 插件发布者受信公钥生命周期（PLUG-02 切片）

- Status: Accepted
- Date: 2026-12-19
- Decision owners: Framework Core
- Relates to: ADR-0075, ADR-0085, ADR-0077

## 背景

ADR-0085 已支持 `release-manifest.sig` 验签，但受信公钥仅来自进程配置
`framework.plugin.release.trusted-ed25519-public-keys`。运维无法在不重启的情况下
登记/吊销发布者公钥，也无法审计当前信任集。完整「注册表发布」仍不在本切片。

## 决定

### 1. 持久目录

表 `fw_plugin_publisher_key`：

- `key_id`（运维指定，稳定）
- `display_name`
- `public_key_ed25519`（X.509/SPKI Base64，与 ADR-0085 一致；**唯一**）
- `status`：`ACTIVE` | `REVOKED`
- `revision` + 时间戳；吊销写 `revoked_at`

**永不**存储私钥。

### 2. Gate（EXTERNAL；HUMAN + 平台管理员）

- `plugin.publisher-key.register` — 登记 ACTIVE 公钥（解析失败 fail-closed）
- `plugin.publisher-key.list` — 列出（含 REVOKED，便于审计）
- `plugin.publisher-key.revoke` — revision-guarded 吊销

### 3. 验签信任合并

`FirstPartyPluginReleaseSource` 每次 verify 解析信任集：

1. 配置 CSV 公钥（启动引导 / 紧急固定信任）
2. 库中全部 `ACTIVE` 公钥

任一来源匹配即通过（与 ADR-0085「任一受信公钥」语义一致）。
`require-publisher-signature` 行为不变。

### 4. 配置仍可用

未登记库表时，仅配置 CSV 仍可工作（向后兼容）。

## 非目标

- 私钥托管 / HSM / 轮换 UI
- 远程 registry 推送制品
- 第三方市场信任模型
- 多签阈值

## 后果

- 平台管理员可在线扩展/吊销发布者信任，无需改配置重启（配置侧仍可作 bootstrap）。
- PLUG-02 密钥治理推进；**注册表发布**仍为后续。
