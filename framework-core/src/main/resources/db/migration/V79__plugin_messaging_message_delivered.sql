-- Messaging LOCAL delivery statuses (ADR-0059).

ALTER TABLE fw_plugin_messaging_message
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_messaging_message_status;

ALTER TABLE fw_plugin_messaging_message
    ADD CONSTRAINT ck_fw_plugin_messaging_message_status
        CHECK (status IN ('ACCEPTED', 'DELIVERED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_messaging_message_accepted
    ON fw_plugin_messaging_message (status, created_at)
    WHERE status = 'ACCEPTED';
