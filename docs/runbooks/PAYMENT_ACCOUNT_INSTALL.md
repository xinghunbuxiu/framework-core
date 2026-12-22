# Payment Account 安装（仓库镜像）

**规范文档随插件 JAR 发布（`META-INF/framework/README.md`，ADR-0069）**。
运行时：安装后经 Gate `plugin.docs.list` / `plugin.docs.get` 读取。
本 runbook 是运维在仓库中浏览的便利镜像。

一等插件 `io.framework.payment`：收款账户目录 + opaque scope 绑定 + Node 投影 / 可选关系物化 + resolve + 下单/退款受理。

## 1. 打包

```bash
./scripts/build-payment-plugin.sh
```

将 JAR + `.sha256` 放入 `framework.plugin.release-root`。

## 2. 依赖服务

支付插件**可独立安装**，不依赖组织插件 JAR。账户只存支付材料；谁可用由 `scopeRef → accountId`
绑定表达。`scopeRef` 为不透明字符串——App 若同时用组织插件，可自行传入单元 ID。

插件 ACTIVE 后 Host 注册 `framework.payment.account`；管理员再 grant：

- `framework.secret.material` / `1.0.0`（内核共享，启动时常驻）
- `framework.payment.account` / `1.0.0`（仅本插件 ACTIVE 时已注册）

创建账户前须在 `SYS/SECRET` 注册 `apiSecretRef`（及可选证书句柄），`ownerAppCode` 一致。

## 3. NodeType

命名空间 `APP.io.framework.payment`，code `ACCOUNT`。

若要调用 `payment.account.materialize-relation`（ADR-0057），源端 NodeType（推荐
`APP.io.framework.organization/UNIT`）须声明 outgoing `USES` →
`APP.io.framework.payment/ACCOUNT`，`declarerPolicy=PLATFORM_ONLY`，
`cardinality=MANY_TO_MANY`，`uniqueness=GLOBAL`。

## 4. Gate actions

- `payment.account.list|get|create|update|disable`
- `payment.account.bind-node` / `clear-node`
- `payment.account.bind-scope` / `unbind-scope` / `list-bindings` / `reify-scope`
- `payment.account.materialize-relation` — 修复/重物化；`reify-scope`（及带 `sourceNodeId` 的 bind）按 ADR-0104 自动物化
- `unbind-scope` 若已物化，会同步 revoke Core `USES` 边（ADR-0058；幂等）
- `payment.account.resolve` — 按调用方传入的 `scopeRefs[]` 顺序查绑定，先命中者胜；
  **不**内置门店→商户→平台树（回落顺序由 App 编排）
- `payment.order.accept|get` — 下单受理账本（ADR-0064）
- `payment.order.prepay` — Framework 渠道预下单（ADR-0087/0092/0097；可选 `payMode=JSAPI|QR|H5|APP`）
- `payment.order.charge-code` — 付款码被扫（ADR-0093；微信 micropay / 支付宝 trade.pay）
- `payment.order.sync-channel` — 渠道查单 reconcile（ADR-0094；微信 orderquery / 支付宝 trade.query）
- `payment.order.close-channel` — 渠道关单（ADR-0095；微信 closeorder / 支付宝 trade.close → FAILED）
- `payment.order.cancel-channel` — 支付中撤销（ADR-0096；微信 reverse / 支付宝 trade.cancel → FAILED）
- `payment.channel.ingest-notify` — 转发原始回调；Framework 验签后完结（ADR-0087）
- `payment.order.notify-complete` — App 已验签旁路完结（ADR-0086）
- `payment.refund.accept|get` — 退款受理账本（ADR-0065）
- `payment.refund.execute` — Framework 调渠道退款并 COMPLETED（ADR-0089）
- `payment.refund.sync-channel` — 退款查单 reconcile（ADR-0098；微信 refundquery / 支付宝 refund.query）
- `payment.refund.notify-complete` — 回调驱动退款完成（ADR-0086）
- `payment.account.download-bill` — 对账单下载（ADR-0099；微信 CSV / 支付宝下载 URL）
- `payment.account.download-fund-flow` — 资金账单下载（ADR-0100；微信 CSV / 支付宝 signcustomer URL）

App 经 request/审批后调用；**不**因 App 注册自动可见。

渠道模式 `framework.payment.channel.mode`：
- `local`（默认）：runner 写合成证据
- `notify`：App 验签后 `notify-complete`
- `channel`：**统一生产路径** — Framework 执行预下单 / 付款码被扫 / 查单 / 关单 / 撤销 / 验签 / 退款 / 对账单 / 资金账单；
  App 只配账户/密钥引用并展示调起参数、转发 HTTP 回调

## 5. 组合方式（ADR-0038）

需要组织上下文时：App（或另一插件）先经 Gate 读组织，再把想要的 `scopeRefs` 传给支付
`resolve`——像 Android App 经系统唤起另一 App，而不是编译期依赖对方。

## 6. 与渠道执行的关系

账户材料 + Secret ref 由 App 配置。  
`mode=channel` 时密钥仅经 `framework.secret.material` 进程内解析；Gate 响应不含明文。  
Host：微信 JSAPI + secapi 退款（ADR-0087/0089）；支付宝 trade.create/refund + RSA2 验签（ADR-0088/0089）。  
`certificateSecretRef`：支付宝=公钥；微信退款=JSON `{"certPem","keyPem"}`。

## 7. 配置层验收状态（ADR-0143）

本轮将账户配置、`mode=local|notify|channel`、Gate 渠道动作与通知金额/幂等视为 **CONFIG-READY**。  
微信/支付宝沙箱 live e2e 仍 **BLOCKED**，待商户凭证到位后再验。
