-- ADR-0163: reportId / exportId unique per owning App.

ALTER TABLE fw_plugin_reporting_report
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_reporting_report
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_reporting_report
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_reporting_export
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_reporting_export_report;

ALTER TABLE fw_plugin_reporting_report
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_reporting_report;

ALTER TABLE fw_plugin_reporting_report
    ADD CONSTRAINT pk_fw_plugin_reporting_report
        PRIMARY KEY (owner_app_code, report_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_reporting_report_owner_active
    ON fw_plugin_reporting_report (owner_app_code, status);

ALTER TABLE fw_plugin_reporting_export
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_reporting_export
SET owner_app_code = COALESCE(
    NULLIF(btrim(params_json ->> 'ownerAppCode'), ''),
    'legacy.unscoped')
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_reporting_export
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_reporting_export
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_reporting_export;

ALTER TABLE fw_plugin_reporting_export
    ADD CONSTRAINT pk_fw_plugin_reporting_export
        PRIMARY KEY (owner_app_code, export_id);

ALTER TABLE fw_plugin_reporting_export
    ADD CONSTRAINT fk_fw_plugin_reporting_export_report
        FOREIGN KEY (owner_app_code, report_id)
        REFERENCES fw_plugin_reporting_report (owner_app_code, report_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_reporting_export_owner_accepted
    ON fw_plugin_reporting_export (owner_app_code, status, created_at)
    WHERE status = 'ACCEPTED';
