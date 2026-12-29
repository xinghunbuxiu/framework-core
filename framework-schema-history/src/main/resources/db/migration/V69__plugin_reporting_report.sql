-- Plugin-owned reports for io.framework.reporting (ADR-0049).

CREATE TABLE fw_plugin_reporting_report (
    report_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_reporting_report PRIMARY KEY (report_id),
    CONSTRAINT ck_fw_plugin_reporting_report_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_reporting_report_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_reporting_report_active
    ON fw_plugin_reporting_report (status)
    WHERE status = 'ACTIVE';
