-- Integration Sync accept ledger (ADR-0114). No processing runner in this slice.

CREATE TABLE fw_plugin_integration_sync_job (
    job_id VARCHAR(64) NOT NULL,
    connection_id VARCHAR(128) NOT NULL,
    direction VARCHAR(16) NOT NULL,
    resource_type VARCHAR(128) NOT NULL,
    request_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_integration_sync_job PRIMARY KEY (job_id),
    CONSTRAINT fk_fw_plugin_integration_sync_connection
        FOREIGN KEY (connection_id) REFERENCES fw_plugin_integration_connection (connection_id),
    CONSTRAINT ck_fw_plugin_integration_sync_status
        CHECK (status IN ('ACCEPTED')),
    CONSTRAINT ck_fw_plugin_integration_sync_direction
        CHECK (direction IN ('INBOUND', 'OUTBOUND')),
    CONSTRAINT ck_fw_plugin_integration_sync_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_integration_sync_connection_status
    ON fw_plugin_integration_sync_job (connection_id, status, created_at);
