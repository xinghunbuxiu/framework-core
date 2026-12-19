-- Device USES mirror pointer into Core fw_node_relation (ADR-0104 / ADR-0105).

ALTER TABLE fw_plugin_device_use
    ADD COLUMN IF NOT EXISTS relation_id UUID;

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_use_relation
    ON fw_plugin_device_use (relation_id)
    WHERE relation_id IS NOT NULL;
