-- Storage object lifecycle: PENDING presign reservation + expires_at (ADR-0139).

ALTER TABLE fw_plugin_storage_object
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_storage_object_status;

ALTER TABLE fw_plugin_storage_object
    ADD CONSTRAINT ck_fw_plugin_storage_object_status
        CHECK (status IN ('ACTIVE', 'DISABLED', 'PENDING'));

ALTER TABLE fw_plugin_storage_object
    ADD COLUMN IF NOT EXISTS expires_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS ix_fw_plugin_storage_object_pending_expires
    ON fw_plugin_storage_object (expires_at)
    WHERE (status)::text = 'PENDING';
