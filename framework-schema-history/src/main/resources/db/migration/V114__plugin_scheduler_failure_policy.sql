-- ADR-0147: consecutive failure tracking for backoff / terminal disable
ALTER TABLE fw_plugin_scheduler_job
    ADD COLUMN IF NOT EXISTS consecutive_failures INTEGER NOT NULL DEFAULT 0;

ALTER TABLE fw_plugin_scheduler_job
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_scheduler_job_consecutive_failures;

ALTER TABLE fw_plugin_scheduler_job
    ADD CONSTRAINT ck_fw_plugin_scheduler_job_consecutive_failures
        CHECK (consecutive_failures >= 0);
