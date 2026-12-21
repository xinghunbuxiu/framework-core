-- Workflow LOCAL completion statuses (ADR-0060).

ALTER TABLE fw_plugin_workflow_instance
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_workflow_instance_status;

ALTER TABLE fw_plugin_workflow_instance
    ADD CONSTRAINT ck_fw_plugin_workflow_instance_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_workflow_instance_accepted
    ON fw_plugin_workflow_instance (status, created_at)
    WHERE status = 'ACCEPTED';
