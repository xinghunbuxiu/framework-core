-- Device command delivery runner poll index (ADR-0137).
-- result_json already carries transport ACK / BLOCKED detail.

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_command_accepted
    ON fw_plugin_device_command (status, created_at)
    WHERE (status)::text = 'ACCEPTED';
