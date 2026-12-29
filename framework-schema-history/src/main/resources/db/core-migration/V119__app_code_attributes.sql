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
