# ADR-0143: Payment 配置层完成、沙箱验收延后

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088, ADR-0138

## Context

渠道 HTTP 适配器与通知硬化已在代码侧存在；live 沙箱需商户凭证。产品决定：**配置层视为本轮完成**，端到端验签/下单留待凭证到位后验证。

## Decision

1. 配置层范围（DONE）：
   - `framework.payment.channel.mode=local|notify|channel`
   - 账户 CRUD：`channel`/`channelAppId`/`mchId`/`apiSecretRef`/`certificateSecretRef`/`notifyUrl`
   - Gate：prepay / charge-code / sync / close / cancel / ingest-notify / refund execute/sync / bill download
   - ADR-0138 通知金额核对 + 幂等回放
2. 延后（BLOCKED until credentials）：微信/支付宝沙箱 live e2e、对账差异台。
3. 不得把延后项标为生产 DONE。

## Consequences

- 台账：Payment 配置/契约 **CONFIG-READY**；sandbox e2e 仍 BLOCKED。
