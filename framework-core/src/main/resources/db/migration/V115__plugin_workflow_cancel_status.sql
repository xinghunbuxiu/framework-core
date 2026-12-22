-- ADR-0148: instance CANCELLED terminal status
ALTER TABLE fw_plugin_workflow_instance
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_workflow_instance_status;

ALTER TABLE fw_plugin_workflow_instance
    ADD CONSTRAINT ck_fw_plugin_workflow_instance_status
        CHECK (status IN ('ACCEPTED', 'RUNNING', 'WAITING', 'COMPLETED', 'FAILED', 'CANCELLED'));
