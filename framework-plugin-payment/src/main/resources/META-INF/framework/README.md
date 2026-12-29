# Payment (`io.framework.payment`)

面向人类的安装/使用说明。权威副本随插件 JAR 一并打包（ADR-0069；正文简体中文 ADR-0084）。
编写指南：`docs/PLUGIN_AUTHORING.md`。模板：`docs/templates/PLUGIN_*.md`。

## 目的

Framework 一等能力插件 `io.framework.payment`。

## 非目标

第三方引擎、将产品树嵌入本插件核心行，以及将其他插件实现打入本插件。

## 构建

```bash
./scripts/build-payment-plugin.sh
```

将 JAR 与 `.sha256` 放到 `framework.plugin.release-root` 下。

## 节点类型

安装前需预先创建：

- `APP.io.framework.payment/ACCOUNT`

## 服务

进入 ACTIVE 后，由管理员授予：

- `framework.payment.account` / `1.0.0`
- `framework.secret.material` / `1.0.0`

## Gate 动作

- `payment.account.bind-node`
- `payment.account.bind-scope`
- `payment.account.clear-node`
- `payment.account.create`
- `payment.account.disable`
- `payment.account.download-bill`
- `payment.account.download-fund-flow`
- `payment.account.get`
- `payment.account.list`
- `payment.account.list-bindings`
- `payment.account.materialize-relation`
- `payment.account.reify-scope`
- `payment.account.resolve`
- `payment.account.unbind-scope`
- `payment.account.update`
- `payment.channel.ingest-notify`
- `payment.order.accept`
- `payment.order.cancel-channel`
- `payment.order.charge-code`
- `payment.order.close-channel`
- `payment.order.get`
- `payment.order.notify-complete`
- `payment.order.prepay`
- `payment.order.sync-channel`
- `payment.refund.accept`
- `payment.refund.execute`
- `payment.refund.get`
- `payment.refund.notify-complete`
- `payment.refund.sync-channel`

Schema：本包 `plugin.json`。运行时目录：`GET /gate/catalog`。
打包文档（已安装产物）：Gate `plugin.docs.list` / `plugin.docs.get`。

## 组合约定

通过 Gate 或已授权的公开服务调用；传递不透明调用方上下文（ADR-0038）。
不导入其他插件实现或跨表访问；确需公开 API 编译依赖时使用 optional，排除全部传递依赖，
制品只包含精确 API 子树，不包含对方实现、配置或迁移。

**统一模型（ADR-0087）**：App/运营配置账户与 Secret ref；Framework 执行支付。

推荐生产路径（`mode=channel`，ADR-0087/0088/0089/0092/0093/0094/0095/0096/0097/0099/0100）：
1. `payment.order.accept` → ACCEPTED  
2. 主扫 / 调起：`payment.order.prepay`（默认 `payMode=JSAPI`：微信 openId / 支付宝 buyer_id；`QR` 主扫；`H5`/`APP` 手机网站/原生 App）→ 客户端调起参数 JSON  
   被扫：`payment.order.charge-code`（`authCode`）→ 同步成功即 COMPLETED，或 `pending=true` 保持 ACCEPTED  
3. 渠道回调由 App/网关收到后转发 `payment.channel.ingest-notify`（Framework 验签并 COMPLETED）；  
   丢回调或 pending 时可用 `payment.order.sync-channel` 一次查单 reconcile；  
   放弃主扫：`payment.order.close-channel` → `FAILED`；  
   被扫支付中超时：`payment.order.cancel-channel`（微信 reverse 需商户证书）→ `FAILED`  
4. 退款：`payment.refund.accept` → `payment.refund.execute`（Framework 调渠道）→ `get`；  
   处理中或中断后可用 `payment.refund.sync-channel` 一次查单 reconcile  
5. 对账：`payment.account.download-bill`（交易）/ `payment.account.download-fund-flow`（资金；微信 `account_type` 默认 Basic / 支付宝默认 signcustomer）

其它模式：
- `local`（默认，ADR-0072）：runner 合成证据自动完成（冒烟）
- `notify`（ADR-0086）：App 已验签后 `notify-complete`（逃生舱）

`channel` 已支持：微信 JSAPI/NATIVE/MWEB/APP/micropay + 退款/撤销（secapi mTLS）+ downloadbill/downloadfundflow；支付宝 `trade.create`/`precreate`/`wap.pay`/`app.pay`/`pay`/`refund`/`cancel` + bill.downloadurl.query（RSA2）。  
`certificateSecretRef`：支付宝=公钥（验签）；微信退款/撤销=JSON `{"certPem","keyPem"}`。

## 验收

本地可用 PostgreSQL 时，参见对应的 `*HostInstallPostgresTest`。
