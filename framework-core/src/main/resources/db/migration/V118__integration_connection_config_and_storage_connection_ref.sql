-- ADR-0160: Connection non-secret config + Storage PROVIDER optional connectionId.

ALTER TABLE fw_plugin_integration_connection
    ADD COLUMN IF NOT EXISTS config_json JSONB NOT NULL DEFAULT '{}'::jsonb;

ALTER TABLE fw_plugin_storage_provider
    ADD COLUMN IF NOT EXISTS connection_id VARCHAR(128);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_storage_provider_connection
    ON fw_plugin_storage_provider (connection_id)
    WHERE connection_id IS NOT NULL;
