-- Integration webhook LOCAL completion statuses (ADR-0116).

ALTER TABLE fw_plugin_integration_webhook_event
    DROP CONSTRAINT ck_fw_plugin_integration_webhook_status;

ALTER TABLE fw_plugin_integration_webhook_event
    ADD CONSTRAINT ck_fw_plugin_integration_webhook_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));
