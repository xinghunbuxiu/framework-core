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
        IF jsonb_typeof(node_type_row.relation_rules) IS DISTINCT FROM 'object'
           OR jsonb_typeof(node_type_row.relation_rules->'schemaVersion') IS DISTINCT FROM 'number'
           OR node_type_row.relation_rules->>'schemaVersion' IS DISTINCT FROM '1'
           OR jsonb_typeof(node_type_row.relation_rules->'outgoing') IS DISTINCT FROM 'array' THEN
            RAISE EXCEPTION 'V20 aborted: NodeType % must have a valid version 1 relation contract', node_type_row.id;
        END IF;

        FOR rule IN
            SELECT value FROM jsonb_array_elements(node_type_row.relation_rules->'outgoing')
        LOOP
            IF jsonb_typeof(rule) IS DISTINCT FROM 'object'
               OR NOT (rule ? 'type')
               OR jsonb_typeof(rule->'type') IS DISTINCT FROM 'string'
               OR rule ? 'declarerPolicy' THEN
                RAISE EXCEPTION 'V20 aborted: NodeType % contains a malformed version 1 relation rule', node_type_row.id;
            END IF;
        END LOOP;
    END LOOP;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation r
        JOIN fw_node_type t ON t.id=r.source_node_type_id
        WHERE t.relation_rules->>'schemaVersion'='1'
          AND r.status IN ('ACTIVE','SUSPENDED')
          AND (r.valid_until IS NULL OR r.valid_until > CURRENT_TIMESTAMP)
          AND r.declared_by_node_id <> '00000000-0000-4000-8000-000000000002'::uuid
    ) THEN
        RAISE EXCEPTION 'V20 aborted: live legacy relations are not platform-declared; review declarer authority before migration';
    END IF;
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
