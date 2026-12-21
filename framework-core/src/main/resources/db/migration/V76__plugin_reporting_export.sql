-- Reporting durable export-accept ledger (ADR-0055). No render engine in this slice.

CREATE TABLE fw_plugin_reporting_export (
    export_id VARCHAR(64) NOT NULL,
    report_id VARCHAR(128) NOT NULL,
    params_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_reporting_export PRIMARY KEY (export_id),
    CONSTRAINT fk_fw_plugin_reporting_export_report
        FOREIGN KEY (report_id) REFERENCES fw_plugin_reporting_report (report_id),
    CONSTRAINT ck_fw_plugin_reporting_export_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_reporting_export_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_reporting_export_report
    ON fw_plugin_reporting_export (report_id, created_at);
