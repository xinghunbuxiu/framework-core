DO $$
DECLARE
    node_type_row RECORD;
    rule JSONB;
BEGIN
    FOR node_type_row IN
        SELECT id, relation_rules
        FROM fw_node_type
        ORDER BY id
        FOR UPDATE
    LOOP
        IF jsonb_typeof(node_type_row.relation_rules) <> 'object'
           OR jsonb_typeof(node_type_row.relation_rules->'schemaVersion') <> 'number'
           OR node_type_row.relation_rules->>'schemaVersion' <> '1'
           OR jsonb_typeof(node_type_row.relation_rules->'outgoing') <> 'array' THEN
            RAISE EXCEPTION 'V20 aborted: NodeType % must have a valid version 1 relation contract', node_type_row.id;
        END IF;

        FOR rule IN
            SELECT value FROM jsonb_array_elements(node_type_row.relation_rules->'outgoing')
        LOOP
            IF jsonb_typeof(rule) <> 'object'
               OR NOT (rule ? 'type')
               OR jsonb_typeof(rule->'type') <> 'string'
               OR rule ? 'declarerPolicy' THEN
                RAISE EXCEPTION 'V20 aborted: NodeType % contains a malformed version 1 relation rule', node_type_row.id;
            END IF;
        END LOOP;
    END LOOP;
END $$;

UPDATE fw_node_type t
SET relation_rules = jsonb_build_object(
        'schemaVersion', 2,
        'outgoing', COALESCE((
            SELECT jsonb_agg(
                rule || jsonb_build_object('declarerPolicy', 'PLATFORM_ONLY')
                ORDER BY position
            )
            FROM jsonb_array_elements(t.relation_rules->'outgoing')
                 WITH ORDINALITY AS entries(rule, position)
        ), '[]'::jsonb)
    ),
    revision = revision + 1,
    updated_at = CURRENT_TIMESTAMP;
