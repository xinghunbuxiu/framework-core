-- Reporting LOCAL completion statuses (ADR-0062).

ALTER TABLE fw_plugin_reporting_export
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_reporting_export_status;

ALTER TABLE fw_plugin_reporting_export
    ADD CONSTRAINT ck_fw_plugin_reporting_export_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_reporting_export_accepted
    ON fw_plugin_reporting_export (status, created_at)
    WHERE status = 'ACCEPTED';
