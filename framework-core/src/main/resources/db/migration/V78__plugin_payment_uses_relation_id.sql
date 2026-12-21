-- Payment USES mirror pointer into fw_node_relation (ADR-0057). Payment use row remains SoT.

ALTER TABLE fw_plugin_payment_account_use
    ADD COLUMN IF NOT EXISTS relation_id UUID;

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_account_use_relation
    ON fw_plugin_payment_account_use (relation_id)
    WHERE relation_id IS NOT NULL;
