-- Sync resource query template (ADR-0123).

ALTER TABLE fw_plugin_integration_sync_resource
    ADD COLUMN query_json JSONB NOT NULL DEFAULT '{}'::jsonb;

ALTER TABLE fw_plugin_integration_sync_resource
    ALTER COLUMN query_json DROP DEFAULT;
