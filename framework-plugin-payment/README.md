# framework-plugin-payment：支付插件

## 职责与边界

拥有支付账户、作用域绑定、订单、退款、渠道调用、通知验签和对账能力。
公开 PaymentAccountAccess 与实现同 JAR，依赖平台 Secret 端口，不能把商户或组织模型写入核心。
渠道参数与业务状态机归本插件；App/网关转发通知不直接构成支付成功证据。

## 源码与数据

公开接口位于 `src/main/java/io/framework/api/payment/`，
Provider 和 internal 位于 `io.framework.payment`。
自有表为 `fw_plugin_payment_*`；迁移位于 `META-INF/framework/db/io.framework.payment/`。
账户、订单、退款和异步写回保留 owner；Secret 按属主原子解析，响应不返回密钥正文。
渠道网络调用、重试证据和状态迁移需保持清晰事务边界。

PaymentAccountService 仅提供公开服务装配。PaymentAccountStore 管理账户，
PaymentScopeBindingService 管理绑定及平台关系，PaymentOrderService / PaymentRefundService
管理各自账本和乐观锁写回；PaymentChannelService 挂起调用方事务后调用渠道。
外部等待不占用本次业务的数据库事务，远端失败保持 ACCEPTED 以便重试/查单，
结果写回不能覆盖 owner、状态或 revision 已变化的记录。
渠道内部的预支付请求构造与协议编码/传输分别由 PrepayService 和 Protocol 类负责，
不向核心迁移商户、渠道或业务状态实现。

## 构建与使用

仓库根目录运行 `mvn -pl framework-plugin-payment -am verify`；
`sh scripts/build-payment-plugin.sh` 生成 JAR 与 sidecar，再按通用制品流程安装和授权。
随包说明列出 local、notify、channel 模式及支付/退款动作；不得将本地模拟结果视为真实渠道验收。
真实支付需要操作者自行提供账户、Secret、渠道配置和回调接入。

## 验证与文档

本模块覆盖账户规则、状态码、通知校验、渠道支持与 runner；
真实 JAR、数据库幂等、并发和 App 隔离测试在 framework-acceptance-tests。

- [代码基线](CODE_BASELINE.md)
- [共同代码规范](../docs/engineering/CODE_STANDARDS.md)
- [安装、模式与动作说明](src/main/resources/META-INF/framework/README.md)
- [插件编写指南](../docs/PLUGIN_AUTHORING.md)
