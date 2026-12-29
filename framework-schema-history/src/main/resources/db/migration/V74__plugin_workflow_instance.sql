-- Workflow durable start-accept ledger (ADR-0053). No step engine in this slice.

CREATE TABLE fw_plugin_workflow_instance (
    instance_id VARCHAR(64) NOT NULL,
    definition_id VARCHAR(128) NOT NULL,
    business_key VARCHAR(200),
    input_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_workflow_instance PRIMARY KEY (instance_id),
    CONSTRAINT fk_fw_plugin_workflow_instance_definition
        FOREIGN KEY (definition_id) REFERENCES fw_plugin_workflow_definition (definition_id),
    CONSTRAINT ck_fw_plugin_workflow_instance_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_workflow_instance_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_workflow_instance_definition
    ON fw_plugin_workflow_instance (definition_id, created_at);
