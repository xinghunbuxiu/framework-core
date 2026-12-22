-- Reporting local export artifact (ADR-0135).
-- Replaces ACCEPTED→COMPLETED noop with generated CSV/JSON artifact payload.

ALTER TABLE fw_plugin_reporting_export
    ADD COLUMN IF NOT EXISTS artifact_json JSONB,
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(1000);
