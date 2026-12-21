# Device Registry 安装说明

- Relates to: ADR-0101, ADR-0102, ADR-0103, ADR-0104, ADR-0105

## 1. 预创建 NodeType

- `APP.io.framework.device/DEVICE`
- 源端 NodeType（推荐 `APP.io.framework.organization/UNIT`）须有
  `PLATFORM_ONLY` 出边 `USES` → `DEVICE`（ADR-0104/0105）

## 2. 安装插件

```bash
./scripts/build-device-plugin.sh
```

将 JAR + `.sha256` 放入 `framework.plugin.release-root`，经 `SYS/PLUGIN` 安装并启用。

## 3. 授予服务

- `framework.device.registry` / `1.0.0` → 仅 `io.framework.device`
- `framework.secret.material` / `1.0.0`

## 4. Gate 动作

- `device.list|get|create|update|disable`
- `device.bind-node|clear-node`
- `device.bind-scope|unbind-scope|list-bindings|reify-scope`
- `device.materialize-relation` — 修复/重物化；`reify-scope`（及带 `sourceNodeId` 的 bind）会自动物化
- `unbind-scope` 若已物化，会同步 revoke Core `USES` 边
- `device.resolve` — 入参 `deviceKind` + 有序 `scopeRefs[]`；先命中者胜
- `device.heartbeat` — 上报 `presence` / `lastSeenAt`；**不**递增 revision
- `device.command.accept|list-accepted|complete|fail` — 指令意图账本；边缘执行后回报

## 5. 边界

通用设备身份、作用域绑定、在线态、指令受理与 Core 关系镜像；**不**含 OTA/厂商协议执行/业务运营流程。
