-- Payment LOCAL channel evidence on completion (ADR-0072).

ALTER TABLE fw_plugin_payment_order
    ADD COLUMN IF NOT EXISTS channel_trade_id VARCHAR(128);

ALTER TABLE fw_plugin_payment_refund
    ADD COLUMN IF NOT EXISTS channel_refund_id VARCHAR(128);
