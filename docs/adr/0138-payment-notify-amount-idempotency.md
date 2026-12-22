# ADR-0138: Payment 渠道通知金额核对与幂等回放

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0087, ADR-0088

## Context

批次 D 要求通知防篡改金额、重复通知幂等。此前 `ingest-notify` 验签后只取 orderId/tradeId，不核对金额；已 COMPLETED 订单重放会 revision CONFLICT。

无商户沙箱凭证，不得伪造 live e2e；本决策只硬化内部契约并用本地签名单测证明。

## Decision

1. WeChat/Alipay 通知解析必须提取 `amountMinor` + `currency`（缺省 CNY）；缺失金额 → 拒绝。
2. `completeFromChannelNotify`：金额/币种须与订单账本一致，否则 CONFLICT。
3. 订单已 COMPLETED 且 `channelTradeId` 相同 → 幂等返回原订单（软 ACK）；tradeId 不同 → CONFLICT。
4. **非目标**：沙箱 live e2e、账单差异对账台、退款签名 ingest、伪造第三方回执。

## Consequences

- 渠道单元路径 PARTIAL；沙箱端到端仍 BLOCKED 直至真实凭证可用。
- `notify-complete`（无验签信任路径，ADR-0086）不受本决策约束。
