-- Integration inbound webhook accept ledger (ADR-0107). No processing runner in this slice.

CREATE TABLE fw_plugin_integration_webhook_event (
    event_id VARCHAR(64) NOT NULL,
    connection_id VARCHAR(128) NOT NULL,
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_integration_webhook_event PRIMARY KEY (event_id),
    CONSTRAINT fk_fw_plugin_integration_webhook_connection
        FOREIGN KEY (connection_id) REFERENCES fw_plugin_integration_connection (connection_id),
    CONSTRAINT ck_fw_plugin_integration_webhook_status
        CHECK (status IN ('ACCEPTED')),
    CONSTRAINT ck_fw_plugin_integration_webhook_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_integration_webhook_connection_status
    ON fw_plugin_integration_webhook_event (connection_id, status, created_at);
