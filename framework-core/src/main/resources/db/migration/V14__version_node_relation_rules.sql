DO $$
DECLARE
    invalid_type_count BIGINT;
BEGIN
    SELECT count(*) INTO invalid_type_count
    FROM fw_node_type
    WHERE jsonb_typeof(relation_rules) <> 'object'
       OR NOT (relation_rules ? 'outgoing')
       OR jsonb_typeof(relation_rules->'outgoing') <> 'array'
       OR (relation_rules - 'outgoing') <> '{}'::jsonb;

    IF invalid_type_count > 0 THEN
        RAISE EXCEPTION 'V14 aborted: % NodeType relation_rules documents are not supported legacy objects', invalid_type_count;
    END IF;

    SELECT count(*) INTO invalid_type_count
    FROM fw_node_type t
    CROSS JOIN LATERAL jsonb_array_elements(t.relation_rules->'outgoing') rule
    WHERE jsonb_typeof(rule) <> 'object'
       OR NOT (rule ? 'type')
       OR jsonb_typeof(rule->'type') <> 'string'
       OR length(rule->>'type') = 0
       OR EXISTS (
           SELECT 1
           FROM jsonb_object_keys(rule) AS key(name)
           WHERE key.name NOT IN (
               'type', 'targetTypes', 'cardinality', 'uniqueness',
               'allowSelf', 'acyclic', 'attributesSchema'
           )
       );

    IF invalid_type_count > 0 THEN
        RAISE EXCEPTION 'V14 aborted: % legacy relation rules contain malformed or unknown fields', invalid_type_count;
    END IF;
END $$;

UPDATE fw_node_type t
SET relation_rules = jsonb_build_object(
    'schemaVersion', 1,
    'outgoing', COALESCE((
        SELECT jsonb_agg(
            jsonb_build_object(
                'type', rule->'type',
                'targetTypes', COALESCE(rule->'targetTypes', '[]'::jsonb),
                'cardinality', COALESCE(rule->'cardinality', '"MANY_TO_MANY"'::jsonb),
                'uniqueness', COALESCE(rule->'uniqueness', '"GLOBAL"'::jsonb),
                'allowSelf', COALESCE(rule->'allowSelf', 'false'::jsonb),
                'acyclic', COALESCE(rule->'acyclic', 'false'::jsonb)
            )
            || CASE WHEN rule ? 'attributesSchema'
                    THEN jsonb_build_object('attributesSchema', rule->'attributesSchema')
                    ELSE '{}'::jsonb END
            ORDER BY position
        )
        FROM jsonb_array_elements(t.relation_rules->'outgoing')
             WITH ORDINALITY AS entries(rule, position)
    ), '[]'::jsonb)
),
revision = revision + 1,
updated_at = CURRENT_TIMESTAMP
WHERE NOT (t.relation_rules ? 'schemaVersion');
