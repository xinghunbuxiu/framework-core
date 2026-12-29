# framework-plugin-device：设备插件

## 职责与边界

拥有设备目录、作用域绑定、心跳、命令接纳与结果，公开 DeviceAccess。
设备与组织等业务引用采用不透明 scope，不在核心或本插件内部复制组织树。
Node 绑定、关系物化和 Secret 使用通过平台公开端口完成，不直接访问内核模型。

## 源码与数据

公开 API 位于 `src/main/java/io/framework/api/device/`，
Provider 和 internal 位于 `io.framework.device`。
自有表为 `fw_plugin_device_*`；迁移位于 `META-INF/framework/db/io.framework.device/`。
设备、绑定、命令、心跳与异步完成均保留 App 属主。credentialSecretRef 不能用来读取其他 App 的密钥。

## 构建与使用

DeviceRegistryService 提供目录、绑定、心跳和公共事务入口；DeviceCommandStore
负责命令受理、派发及完成账本，状态写回保留 owner 和 revision。

仓库根目录运行 `mvn -pl framework-plugin-device -am verify`；
`sh scripts/build-device-plugin.sh` 生成安装 JAR 与 sidecar。
按随包说明准备 NodeType，经通用安装和服务授权启用。
设备 SDK、OTA 与厂商协议需具体适配；本地 Transport 测试不代表已接入实际设备。

## 验证与文档

本模块覆盖本地 Transport、命令 runner 和 Provider；数据库安装、状态迁移与隔离在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装与动作说明](src/main/resources/META-INF/framework/README.md)
- [插件编写指南](../docs/PLUGIN_AUTHORING.md)
