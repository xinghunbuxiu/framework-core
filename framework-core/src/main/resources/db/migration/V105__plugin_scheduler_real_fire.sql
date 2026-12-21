-- Scheduler real fire targets, claim lock, run history (ADR-0131).
-- Jobs must configure fire_event_type_id and/or fire_gate_action_id (enforced in app).

ALTER TABLE fw_plugin_scheduler_job
    ADD COLUMN fire_gate_action_id VARCHAR(200),
    ADD COLUMN fire_gate_payload_json JSONB,
    ADD COLUMN timezone VARCHAR(64) NOT NULL DEFAULT 'UTC',
    ADD COLUMN misfire_policy VARCHAR(16) NOT NULL DEFAULT 'FIRE_ONCE',
    ADD COLUMN next_run_at TIMESTAMPTZ,
    ADD COLUMN locked_until TIMESTAMPTZ;

ALTER TABLE fw_plugin_scheduler_job
    ADD CONSTRAINT ck_fw_plugin_scheduler_job_misfire
        CHECK (misfire_policy IN ('SKIP', 'FIRE_ONCE')),
    ADD CONSTRAINT ck_fw_plugin_scheduler_job_gate_payload
        CHECK (
            (fire_gate_action_id IS NULL AND fire_gate_payload_json IS NULL)
            OR (fire_gate_action_id IS NOT NULL AND char_length(trim(fire_gate_action_id)) > 0)
        );

CREATE TABLE fw_plugin_scheduler_run (
    run_id VARCHAR(64) NOT NULL,
    job_id VARCHAR(128) NOT NULL,
    status VARCHAR(16) NOT NULL,
    fire_kind VARCHAR(16) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ,
    error VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_scheduler_run PRIMARY KEY (run_id),
    CONSTRAINT fk_fw_plugin_scheduler_run_job
        FOREIGN KEY (job_id) REFERENCES fw_plugin_scheduler_job (job_id),
    CONSTRAINT ck_fw_plugin_scheduler_run_status
        CHECK (status IN ('OK', 'FAILED')),
    CONSTRAINT ck_fw_plugin_scheduler_run_fire_kind
        CHECK (fire_kind IN ('EVENT', 'GATE', 'BOTH'))
);

CREATE INDEX ix_fw_plugin_scheduler_run_job_started
    ON fw_plugin_scheduler_run (job_id, started_at DESC);
