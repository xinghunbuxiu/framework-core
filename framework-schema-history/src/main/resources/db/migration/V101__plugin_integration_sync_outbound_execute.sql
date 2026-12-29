-- OUTBOUND Sync remote execute evidence + template headers (ADR-0119).

ALTER TABLE fw_plugin_integration_sync_job
    ADD COLUMN http_status INTEGER NULL,
    ADD COLUMN response_json JSONB NULL;

ALTER TABLE fw_plugin_integration_sync_resource
    ADD COLUMN headers_json JSONB NOT NULL DEFAULT '{}'::jsonb;

ALTER TABLE fw_plugin_integration_sync_resource
    ALTER COLUMN headers_json DROP DEFAULT;
