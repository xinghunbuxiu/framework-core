-- Integration Sync LOCAL completion statuses (ADR-0115).

ALTER TABLE fw_plugin_integration_sync_job
    DROP CONSTRAINT ck_fw_plugin_integration_sync_status;

ALTER TABLE fw_plugin_integration_sync_job
    ADD CONSTRAINT ck_fw_plugin_integration_sync_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));
