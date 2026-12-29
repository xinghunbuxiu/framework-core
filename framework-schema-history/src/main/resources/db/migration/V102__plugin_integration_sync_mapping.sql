-- Integration Sync field mapping catalog (ADR-0120).

CREATE TABLE fw_plugin_integration_sync_mapping (
    connection_id VARCHAR(128) NOT NULL,
    resource_type VARCHAR(128) NOT NULL,
    spec_json JSONB NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_integration_sync_mapping
        PRIMARY KEY (connection_id, resource_type),
    CONSTRAINT fk_fw_plugin_integration_sync_mapping_connection
        FOREIGN KEY (connection_id) REFERENCES fw_plugin_integration_connection (connection_id),
    CONSTRAINT ck_fw_plugin_integration_sync_mapping_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_integration_sync_mapping_connection
    ON fw_plugin_integration_sync_mapping (connection_id, created_at);
