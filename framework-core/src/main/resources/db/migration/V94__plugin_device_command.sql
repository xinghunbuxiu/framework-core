-- Device durable command-accept ledger (ADR-0103). No vendor execution in this slice.

CREATE TABLE fw_plugin_device_command (
    command_id VARCHAR(64) NOT NULL,
    device_id VARCHAR(128) NOT NULL,
    command_type VARCHAR(64) NOT NULL,
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    result_json JSONB,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_device_command PRIMARY KEY (command_id),
    CONSTRAINT fk_fw_plugin_device_command_device
        FOREIGN KEY (device_id) REFERENCES fw_plugin_device (device_id),
    CONSTRAINT ck_fw_plugin_device_command_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_device_command_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_device_command_device_status
    ON fw_plugin_device_command (device_id, status, created_at);
