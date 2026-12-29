-- ADR-0146: index for outbox dead-letter listing
CREATE INDEX IF NOT EXISTS ix_fw_plugin_event_outbox_failed
    ON fw_plugin_event_outbox (updated_at DESC, created_at DESC)
    WHERE (status)::text = 'FAILED';
