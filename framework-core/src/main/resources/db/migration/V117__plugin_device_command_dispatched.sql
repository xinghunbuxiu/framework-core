-- ADR-0156: Device command DISPATCHED intermediate + timeout poll index
ALTER TABLE fw_plugin_device_command
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_device_command_status;

ALTER TABLE fw_plugin_device_command
    ADD CONSTRAINT ck_fw_plugin_device_command_status
        CHECK (status IN ('ACCEPTED', 'DISPATCHED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_device_command_dispatched
    ON fw_plugin_device_command (status, updated_at)
    WHERE status = 'DISPATCHED';
