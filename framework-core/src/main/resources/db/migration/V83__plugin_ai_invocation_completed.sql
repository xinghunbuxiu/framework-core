-- AI LOCAL completion statuses (ADR-0063).

ALTER TABLE fw_plugin_ai_invocation
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_ai_invocation_status;

ALTER TABLE fw_plugin_ai_invocation
    ADD CONSTRAINT ck_fw_plugin_ai_invocation_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_ai_invocation_accepted
    ON fw_plugin_ai_invocation (status, created_at)
    WHERE status = 'ACCEPTED';
