# ADR-0160: Integration Center 可扩展 Connector 目录

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0026, ADR-0029, ADR-0041

## Context

Integration Center 的 Connector 目录原先写死在 `io.framework.integration`（仅 `http.rest`）。
Storage 的 S3/MinIO/RustFS 凭证挂在 Storage PROVIDER 上，与「外部连接统一进集成中心」冲突。
第三方能力（如飞鹅云打印）若各自私藏连接表，将无法通用。

## Decision

1. Host 提供内核共享 SPI `framework.integration.connector-catalog` / `1.0.0`：
   - `register(pluginId, connectorId, displayName)`
   - `unregisterByPlugin(pluginId)`
   - `list` / `find` / `isRegistered`
2. 插件在 `FrameworkPluginProvider.start` 登记、在 `stop` 注销；安装/启用/禁用不要求重启 Core。
3. Integration 的 `integration.connector.list|get` 与建连时的 `connectorId` 校验均读该目录。
4. `io.framework.integration` 自身登记 `http.rest`；`io.framework.storage` 登记 `s3.compatible`。
5. LOCAL 存储仍属 Storage，不进入 Connector 目录。
6. Connection 增加可选非密 `configJson`（endpoint/region/TLS 等）；Secret 仍只经 `secretRef`。
7. Storage PROVIDER 对 S3 可引用 `connectionId`（优先）；遗留 `credentialSecretRef` 仍可用直至迁移完成。
8. 跨 APP 共享连接 ACL 仍 OUT OF V1（仅 `ownerAppCode`）。

## Consequences

- 第三方插件可贡献 Connector，APP 经 Integration 建 Connection 后复用。
- ADR-0041 的「S3 凭证挂在 PROVIDER」被收窄为兼容路径；新连接应走 Integration。
