-- ADR-0149: index for messaging dead-letter listing
CREATE INDEX IF NOT EXISTS ix_fw_plugin_messaging_message_dead
    ON fw_plugin_messaging_message (updated_at DESC, created_at DESC)
    WHERE (status)::text IN ('FAILED', 'UNKNOWN');
