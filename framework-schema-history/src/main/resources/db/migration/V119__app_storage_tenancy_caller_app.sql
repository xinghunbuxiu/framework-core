-- ADR-0161: SYS/APP attributes.appCode + Storage PROVIDER per-APP ownership/default.

-- Allow appCode on SYS/APP Node attributes (was additionalProperties:false empty object).
UPDATE fw_node_type
SET attributes_schema = '{
  "type":"object",
  "properties":{
    "appCode":{
      "type":"string",
      "minLength":3,
      "maxLength":128,
      "pattern":"^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$"
    }
  },
  "additionalProperties":false
}'::jsonb,
    updated_at = CURRENT_TIMESTAMP
WHERE id = '00000000-0000-4000-8000-000000000003'
  AND namespace = 'SYS'
  AND code = 'APP';

ALTER TABLE fw_plugin_storage_provider
    ADD COLUMN IF NOT EXISTS owner_app_code VARCHAR(200);

-- Legacy global default remains without owner until ensure/migrate; new rows require owner.
CREATE INDEX IF NOT EXISTS ix_fw_plugin_storage_provider_owner
    ON fw_plugin_storage_provider (owner_app_code, status);

DROP INDEX IF EXISTS ux_fw_plugin_storage_provider_default;

-- One default ACTIVE provider per owning App
-- (COALESCE so legacy NULL-owner global default stays unique).
CREATE UNIQUE INDEX ux_fw_plugin_storage_provider_default_per_app
    ON fw_plugin_storage_provider ((COALESCE(owner_app_code, '')))
    WHERE is_default = TRUE AND status = 'ACTIVE';
