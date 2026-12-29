UPDATE fw_node_type
SET relation_rules = jsonb_set(
        relation_rules,
        '{outgoing}',
        relation_rules->'outgoing' || jsonb_build_array(
            jsonb_build_object(
                'type', 'APP.SUSPENDED',
                'targetTypes', jsonb_build_array('SYS/PLATFORM'),
                'cardinality', 'MANY_TO_ONE',
                'uniqueness', 'PER_SOURCE',
                'allowSelf', false,
                'acyclic', false,
                'declarerPolicy', 'PLATFORM_ONLY',
                'attributesSchema', jsonb_build_object(
                    'type', 'object',
                    'properties', jsonb_build_object(
                        'reason', jsonb_build_object(
                            'type', 'string',
                            'minLength', 1,
                            'maxLength', 1000
                        )
                    ),
                    'required', jsonb_build_array('reason'),
                    'additionalProperties', false
                )
            )
        )
    ),
    revision = revision + 1,
    updated_at = CURRENT_TIMESTAMP
WHERE id = '00000000-0000-4000-8000-000000000003'::uuid
  AND namespace = 'SYS'
  AND code = 'APP'
  AND relation_rules->>'schemaVersion' = '2'
  AND jsonb_typeof(relation_rules->'outgoing') = 'array'
  AND NOT (relation_rules->'outgoing' @> '[{"type":"APP.SUSPENDED"}]'::jsonb);

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM fw_node_type
        WHERE id = '00000000-0000-4000-8000-000000000003'::uuid
          AND namespace = 'SYS'
          AND code = 'APP'
    ) AND NOT EXISTS (
        SELECT 1
        FROM fw_node_type
        WHERE id = '00000000-0000-4000-8000-000000000003'::uuid
          AND namespace = 'SYS'
          AND code = 'APP'
          AND relation_rules->'outgoing' @> '[{
            "type":"APP.SUSPENDED",
            "targetTypes":["SYS/PLATFORM"],
            "cardinality":"MANY_TO_ONE",
            "uniqueness":"PER_SOURCE",
            "allowSelf":false,
            "acyclic":false,
            "declarerPolicy":"PLATFORM_ONLY",
            "attributesSchema":{
                "type":"object",
                "properties":{"reason":{"type":"string","minLength":1,"maxLength":1000}},
                "required":["reason"],
                "additionalProperties":false
            }
          }]'::jsonb
    ) THEN
        RAISE EXCEPTION 'APP NodeType relation rules cannot be reconciled with APP.SUSPENDED';
    END IF;
END $$;
