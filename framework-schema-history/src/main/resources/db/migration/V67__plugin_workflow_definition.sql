-- Plugin-owned workflow definitions for io.framework.workflow (ADR-0047).

CREATE TABLE fw_plugin_workflow_definition (
    definition_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_workflow_definition PRIMARY KEY (definition_id),
    CONSTRAINT ck_fw_plugin_workflow_definition_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_workflow_definition_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_workflow_definition_active
    ON fw_plugin_workflow_definition (status)
    WHERE status = 'ACTIVE';
