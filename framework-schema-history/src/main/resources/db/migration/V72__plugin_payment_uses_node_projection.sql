-- Payment account Framework Node bind + USES node projection (ADR-0051).

ALTER TABLE fw_plugin_payment_account
    ADD COLUMN framework_node_id VARCHAR(64);

CREATE UNIQUE INDEX ux_fw_plugin_payment_account_framework_node
    ON fw_plugin_payment_account (framework_node_id)
    WHERE framework_node_id IS NOT NULL;

ALTER TABLE fw_plugin_payment_account_use
    ADD COLUMN source_node_id VARCHAR(64),
    ADD COLUMN target_node_id VARCHAR(64);

CREATE INDEX ix_fw_plugin_payment_account_use_nodes
    ON fw_plugin_payment_account_use (source_node_id, target_node_id)
    WHERE source_node_id IS NOT NULL AND target_node_id IS NOT NULL;
