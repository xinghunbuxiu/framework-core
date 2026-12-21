-- Workflow minimal execution engine (ADR-0133).
-- Replaces ACCEPTED→COMPLETED noop with graph walk + step/task ledger.

ALTER TABLE fw_plugin_workflow_definition
    ADD COLUMN IF NOT EXISTS graph_json JSONB NOT NULL
        DEFAULT '{"nodes":[{"id":"start","type":"START"},{"id":"end","type":"END"}],"edges":[{"from":"start","to":"end"}]}'::jsonb,
    ADD COLUMN IF NOT EXISTS graph_version INTEGER NOT NULL DEFAULT 1;

ALTER TABLE fw_plugin_workflow_instance
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_workflow_instance_status;

ALTER TABLE fw_plugin_workflow_instance
    ADD COLUMN IF NOT EXISTS current_node_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS context_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS graph_json JSONB,
    ADD COLUMN IF NOT EXISTS graph_version INTEGER,
    ADD COLUMN IF NOT EXISTS locked_until TIMESTAMPTZ;

ALTER TABLE fw_plugin_workflow_instance
    ADD CONSTRAINT ck_fw_plugin_workflow_instance_status
        CHECK (status IN ('ACCEPTED', 'RUNNING', 'WAITING', 'COMPLETED', 'FAILED'));

DROP INDEX IF EXISTS ix_fw_plugin_workflow_instance_accepted;
CREATE INDEX ix_fw_plugin_workflow_instance_accepted
    ON fw_plugin_workflow_instance (status, created_at)
    WHERE status = 'ACCEPTED';

CREATE INDEX IF NOT EXISTS ix_fw_plugin_workflow_instance_running
    ON fw_plugin_workflow_instance (status, updated_at)
    WHERE status IN ('RUNNING', 'WAITING');

CREATE TABLE fw_plugin_workflow_step (
    step_id VARCHAR(64) NOT NULL,
    instance_id VARCHAR(64) NOT NULL,
    node_id VARCHAR(64) NOT NULL,
    node_type VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL,
    detail_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_workflow_step PRIMARY KEY (step_id),
    CONSTRAINT fk_fw_plugin_workflow_step_instance
        FOREIGN KEY (instance_id) REFERENCES fw_plugin_workflow_instance (instance_id),
    CONSTRAINT ck_fw_plugin_workflow_step_status
        CHECK (status IN ('OK', 'FAILED', 'WAITING'))
);

CREATE INDEX ix_fw_plugin_workflow_step_instance
    ON fw_plugin_workflow_step (instance_id, created_at);

CREATE TABLE fw_plugin_workflow_task (
    task_id VARCHAR(64) NOT NULL,
    instance_id VARCHAR(64) NOT NULL,
    node_id VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL,
    assignee_ref VARCHAR(200),
    output_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    CONSTRAINT pk_fw_plugin_workflow_task PRIMARY KEY (task_id),
    CONSTRAINT fk_fw_plugin_workflow_task_instance
        FOREIGN KEY (instance_id) REFERENCES fw_plugin_workflow_instance (instance_id),
    CONSTRAINT ck_fw_plugin_workflow_task_status
        CHECK (status IN ('OPEN', 'COMPLETED', 'REJECTED'))
);

CREATE INDEX ix_fw_plugin_workflow_task_instance
    ON fw_plugin_workflow_task (instance_id, created_at DESC);
CREATE INDEX ix_fw_plugin_workflow_task_open
    ON fw_plugin_workflow_task (status, created_at)
    WHERE status = 'OPEN';
