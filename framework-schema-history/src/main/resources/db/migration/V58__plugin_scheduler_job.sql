-- Plugin-owned scheduler jobs for io.framework.scheduler (ADR-0036).
-- Not a port of monolith fw_job_* schemas.

CREATE TABLE fw_plugin_scheduler_job (
    job_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    cron_expression VARCHAR(120) NOT NULL,
    status VARCHAR(16) NOT NULL,
    last_run_at TIMESTAMPTZ,
    last_run_status VARCHAR(16),
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_scheduler_job PRIMARY KEY (job_id),
    CONSTRAINT ck_fw_plugin_scheduler_job_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_scheduler_job_last_run_status
        CHECK (last_run_status IS NULL OR last_run_status IN ('OK', 'FAILED')),
    CONSTRAINT ck_fw_plugin_scheduler_job_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_scheduler_job_active
    ON fw_plugin_scheduler_job (status)
    WHERE status = 'ACTIVE';
