# Device (`io.framework.device`)

面向人类的安装/使用说明。权威副本随插件 JAR 一并打包（ADR-0069；正文简体中文 ADR-0084）。
编写指南：`docs/PLUGIN_AUTHORING.md`。

## 目的

Framework 一等能力插件：通用设备登记目录、opaque 作用域绑定与 Core 关系物化（ADR-0101/0104/0105）。

## 非目标

固件 OTA、厂商 SDK 执行、门店运营 UX、组织树嵌入、插件→插件 JAR 依赖。

## 构建

```bash
./scripts/build-device-plugin.sh
```

将 JAR 与 `.sha256` 放到 `framework.plugin.release-root` 下。

## 节点类型

安装前需预先创建：

- `APP.io.framework.device/DEVICE`

## 服务

进入 ACTIVE 后，由管理员授予：

- `framework.device.registry` / `1.0.0`
- `framework.secret.material` / `1.0.0`

## Gate 动作

- `device.bind-node`
- `device.bind-scope`
- `device.clear-node`
- `device.command.accept`
- `device.command.complete`
- `device.command.fail`
- `device.command.get`
- `device.command.list-accepted`
- `device.create`
- `device.disable`
- `device.get`
- `device.heartbeat`
- `device.list`
- `device.list-bindings`
- `device.materialize-relation`
- `device.reify-scope`
- `device.resolve`
- `device.unbind-scope`
- `device.update`

Schema：本包 `plugin.json`。运行时目录：`GET /gate/catalog`。

## 组合约定

调用方经 Gate 传入不透明 `scopeRefs[]`（ADR-0038）；`device.resolve` 按调用方顺序先命中者胜，**不**内置组织树。
可选 `credentialSecretRef` 仅校验属主，响应不含明文。

## 验收

Provider 单元测试：`DevicePluginProviderTest`。
