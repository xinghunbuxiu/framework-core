# Messaging 安装（ADR-0046 / ADR-0052 / ADR-0059）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。


一等插件 `io.framework.messaging`：通道目录 + 发送受理账本 + 进程内 LOCAL 投递。

## 1. 打包

```bash
./scripts/build-messaging-plugin.sh
```

将 JAR + `.sha256` 放入 `framework.plugin.release-root`。

## 2. 依赖服务

插件 ACTIVE 后 Host 注册 `framework.messaging.channel`；管理员再 grant：

- `framework.messaging.channel` / `1.0.0`

## 3. NodeType

命名空间 `APP.io.framework.messaging`，code `CHANNEL`。

## 4. Gate actions

- `messaging.channel.list|get|create|update|disable`（update: ADR-0078；`channelKind` 不可变）
- `messaging.message.send|get` — 发送受理（不调 SMTP/SMS）
- LOCAL runner 在插件 ACTIVE 时将 ACCEPTED → DELIVERED（noop）

## 5. Host 冒烟

本机 PostgreSQL 可用时：`MessagingHostInstallPostgresTest`。
