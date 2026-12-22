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
2. 第三方插件在已授权后于 `FrameworkPluginProvider.start` 登记、在 `stop` 注销；安装/启用/禁用不要求重启 Core。
3. 一等插件（`io.framework.integration` / `io.framework.storage`）的内置类型由 Host
   `FirstPartyConnectorContributionLifecycle` 在归属插件 ACTIVE 时登记/注销，避免
   install→start 早于 durable grant 访问共享 SPI。
4. Integration 的 `integration.connector.list|get` 与建连时的 `connectorId` 校验均读该目录。
5. 一等贡献：`http.rest`（Integration）、`s3.compatible`（Storage）。
6. LOCAL 存储仍属 Storage，不进入 Connector 目录。
7. Connection 增加可选非密 `configJson`（endpoint/region/TLS 等）；Secret 仍只经 `secretRef`。
8. Storage PROVIDER 对 S3 可引用 `connectionId`（优先）；遗留 `credentialSecretRef` 仍可用直至迁移完成；二者互斥。
9. 非 Integration 插件经内核共享只读 SPI `framework.integration.connection-lookup` 解析
   Connection（不得授予独占 `framework.integration.connection`）。
10. 跨 APP 共享连接 ACL 仍 OUT OF V1（仅 `ownerAppCode`）。

## Consequences

- 第三方插件可贡献 Connector，APP 经 Integration 建 Connection 后复用。
- ADR-0041 的「S3 凭证挂在 PROVIDER」被收窄为兼容路径；新连接应走 Integration `s3.compatible` + PROVIDER.`connectionId`。
