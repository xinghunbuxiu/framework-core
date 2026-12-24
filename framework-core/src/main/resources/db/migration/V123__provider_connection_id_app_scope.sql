-- ADR-0164: providerId / connectionId / webhook eventId / sync jobId unique per App.

-- ---------------------------------------------------------------------------
-- Storage PROVIDER
-- ---------------------------------------------------------------------------
UPDATE fw_plugin_storage_provider
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_storage_provider
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_storage_provider
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_storage_provider;

ALTER TABLE fw_plugin_storage_provider
    ADD CONSTRAINT pk_fw_plugin_storage_provider
        PRIMARY KEY (owner_app_code, provider_id);

-- ---------------------------------------------------------------------------
-- Integration CONNECTION + children
-- ---------------------------------------------------------------------------
ALTER TABLE fw_plugin_integration_webhook_event
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_integration_webhook_connection;
ALTER TABLE fw_plugin_integration_sync_job
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_integration_sync_connection;
ALTER TABLE fw_plugin_integration_sync_resource
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_integration_sync_resource_connection;
ALTER TABLE fw_plugin_integration_sync_mapping
    DROP CONSTRAINT IF EXISTS fk_fw_plugin_integration_sync_mapping_connection;

ALTER TABLE fw_plugin_integration_connection
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_integration_connection;

ALTER TABLE fw_plugin_integration_connection
    ADD CONSTRAINT pk_fw_plugin_integration_connection
        PRIMARY KEY (owner_app_code, connection_id);

ALTER TABLE fw_plugin_integration_webhook_event
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_integration_webhook_event e
SET owner_app_code = c.owner_app_code
FROM fw_plugin_integration_connection c
WHERE e.connection_id = c.connection_id
  AND (e.owner_app_code IS NULL OR btrim(e.owner_app_code) = '');

UPDATE fw_plugin_integration_webhook_event
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_integration_webhook_event
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_integration_webhook_event
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_integration_webhook_event;

ALTER TABLE fw_plugin_integration_webhook_event
    ADD CONSTRAINT pk_fw_plugin_integration_webhook_event
        PRIMARY KEY (owner_app_code, event_id);

ALTER TABLE fw_plugin_integration_sync_job
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_integration_sync_job j
SET owner_app_code = c.owner_app_code
FROM fw_plugin_integration_connection c
WHERE j.connection_id = c.connection_id
  AND (j.owner_app_code IS NULL OR btrim(j.owner_app_code) = '');

UPDATE fw_plugin_integration_sync_job
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_integration_sync_job
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_integration_sync_job
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_integration_sync_job;

ALTER TABLE fw_plugin_integration_sync_job
    ADD CONSTRAINT pk_fw_plugin_integration_sync_job
        PRIMARY KEY (owner_app_code, job_id);

ALTER TABLE fw_plugin_integration_sync_resource
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_integration_sync_resource r
SET owner_app_code = c.owner_app_code
FROM fw_plugin_integration_connection c
WHERE r.connection_id = c.connection_id
  AND (r.owner_app_code IS NULL OR btrim(r.owner_app_code) = '');

UPDATE fw_plugin_integration_sync_resource
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_integration_sync_resource
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_integration_sync_resource
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_integration_sync_resource;

ALTER TABLE fw_plugin_integration_sync_resource
    ADD CONSTRAINT pk_fw_plugin_integration_sync_resource
        PRIMARY KEY (owner_app_code, connection_id, resource_type);

ALTER TABLE fw_plugin_integration_sync_mapping
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

UPDATE fw_plugin_integration_sync_mapping m
SET owner_app_code = c.owner_app_code
FROM fw_plugin_integration_connection c
WHERE m.connection_id = c.connection_id
  AND (m.owner_app_code IS NULL OR btrim(m.owner_app_code) = '');

UPDATE fw_plugin_integration_sync_mapping
SET owner_app_code = 'legacy.unscoped'
WHERE owner_app_code IS NULL OR btrim(owner_app_code) = '';

ALTER TABLE fw_plugin_integration_sync_mapping
    ALTER COLUMN owner_app_code SET NOT NULL;

ALTER TABLE fw_plugin_integration_sync_mapping
    DROP CONSTRAINT IF EXISTS pk_fw_plugin_integration_sync_mapping;

ALTER TABLE fw_plugin_integration_sync_mapping
    ADD CONSTRAINT pk_fw_plugin_integration_sync_mapping
        PRIMARY KEY (owner_app_code, connection_id, resource_type);

ALTER TABLE fw_plugin_integration_webhook_event
    ADD CONSTRAINT fk_fw_plugin_integration_webhook_connection
        FOREIGN KEY (owner_app_code, connection_id)
        REFERENCES fw_plugin_integration_connection (owner_app_code, connection_id);

ALTER TABLE fw_plugin_integration_sync_job
    ADD CONSTRAINT fk_fw_plugin_integration_sync_connection
        FOREIGN KEY (owner_app_code, connection_id)
        REFERENCES fw_plugin_integration_connection (owner_app_code, connection_id);

ALTER TABLE fw_plugin_integration_sync_resource
    ADD CONSTRAINT fk_fw_plugin_integration_sync_resource_connection
        FOREIGN KEY (owner_app_code, connection_id)
        REFERENCES fw_plugin_integration_connection (owner_app_code, connection_id);

ALTER TABLE fw_plugin_integration_sync_mapping
    ADD CONSTRAINT fk_fw_plugin_integration_sync_mapping_connection
        FOREIGN KEY (owner_app_code, connection_id)
        REFERENCES fw_plugin_integration_connection (owner_app_code, connection_id);

CREATE INDEX IF NOT EXISTS ix_fw_plugin_storage_provider_id
    ON fw_plugin_storage_provider (provider_id);
