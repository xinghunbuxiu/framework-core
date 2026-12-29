DO $$
DECLARE
    node_type_row RECORD;
    rule JSONB;
    target_type JSONB;
    versioned BOOLEAN;
    invalid_count BIGINT;
BEGIN
    FOR node_type_row IN
        SELECT id, relation_rules
        FROM fw_node_type
        ORDER BY id
        FOR UPDATE
    LOOP
        IF jsonb_typeof(node_type_row.relation_rules) <> 'object'
           OR NOT (node_type_row.relation_rules ? 'outgoing')
           OR jsonb_typeof(node_type_row.relation_rules->'outgoing') <> 'array' THEN
            RAISE EXCEPTION 'V14 aborted: NodeType % has an invalid relation_rules root', node_type_row.id;
        END IF;

        versioned := node_type_row.relation_rules ? 'schemaVersion';

        IF versioned AND (
            jsonb_typeof(node_type_row.relation_rules->'schemaVersion') <> 'number'
            OR node_type_row.relation_rules->>'schemaVersion' <> '1'
        ) THEN
            RAISE EXCEPTION 'V14 aborted: NodeType % uses an unsupported relation_rules schemaVersion', node_type_row.id;
        END IF;

        IF EXISTS (
            SELECT 1
            FROM jsonb_object_keys(node_type_row.relation_rules) AS root_key(name)
            WHERE root_key.name NOT IN ('schemaVersion', 'outgoing')
        ) THEN
            RAISE EXCEPTION 'V14 aborted: NodeType % relation_rules contains unknown root fields', node_type_row.id;
        END IF;

        FOR rule IN
            SELECT value
            FROM jsonb_array_elements(node_type_row.relation_rules->'outgoing')
        LOOP
            IF jsonb_typeof(rule) <> 'object'
               OR NOT (rule ? 'type')
               OR jsonb_typeof(rule->'type') <> 'string'
               OR length(rule->>'type') NOT BETWEEN 1 AND 120
               OR (rule->>'type') !~ '^[A-Z][A-Z0-9_.-]*$' THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % has an invalid relation type declaration', node_type_row.id;
            END IF;

            IF EXISTS (
                SELECT 1
                FROM jsonb_object_keys(rule) AS rule_key(name)
                WHERE rule_key.name NOT IN (
                    'type', 'targetTypes', 'cardinality', 'uniqueness',
                    'allowSelf', 'acyclic', 'attributesSchema'
                )
            ) THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % relation rule contains unknown fields', node_type_row.id;
            END IF;

            IF versioned AND (
                NOT (rule ? 'targetTypes')
                OR NOT (rule ? 'cardinality')
                OR NOT (rule ? 'uniqueness')
                OR NOT (rule ? 'allowSelf')
                OR NOT (rule ? 'acyclic')
            ) THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % has an incomplete version 1 relation rule', node_type_row.id;
            END IF;

            IF rule ? 'targetTypes' THEN
                IF jsonb_typeof(rule->'targetTypes') <> 'array' THEN
                    RAISE EXCEPTION 'V14 aborted: NodeType % targetTypes must be an array', node_type_row.id;
                END IF;

                FOR target_type IN SELECT value FROM jsonb_array_elements(rule->'targetTypes')
                LOOP
                    IF jsonb_typeof(target_type) <> 'string'
                       OR length(target_type #>> '{}') NOT BETWEEN 1 AND 160
                       OR (target_type #>> '{}') !~ '^[A-Z][A-Z0-9_-]*(\.[a-z0-9][a-z0-9_-]*)*/[A-Z][A-Z0-9_]*$' THEN
                        RAISE EXCEPTION 'V14 aborted: NodeType % has an invalid targetTypes identity', node_type_row.id;
                    END IF;
                END LOOP;

                SELECT count(*) INTO invalid_count
                FROM (
                    SELECT value
                    FROM jsonb_array_elements(rule->'targetTypes')
                    GROUP BY value
                    HAVING count(*) > 1
                ) duplicates;
                IF invalid_count > 0 THEN
                    RAISE EXCEPTION 'V14 aborted: NodeType % targetTypes contains duplicates', node_type_row.id;
                END IF;
            END IF;

            IF rule ? 'cardinality' AND (
                jsonb_typeof(rule->'cardinality') <> 'string'
                OR rule->>'cardinality' NOT IN (
                    'ONE_TO_ONE', 'ONE_TO_MANY', 'MANY_TO_ONE', 'MANY_TO_MANY'
                )
            ) THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % has an invalid relation cardinality', node_type_row.id;
            END IF;

            IF rule ? 'uniqueness' AND (
                jsonb_typeof(rule->'uniqueness') <> 'string'
                OR rule->>'uniqueness' NOT IN ('GLOBAL', 'PER_DECLARER', 'PER_SOURCE')
            ) THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % has an invalid relation uniqueness mode', node_type_row.id;
            END IF;

            IF rule ? 'allowSelf' AND jsonb_typeof(rule->'allowSelf') <> 'boolean' THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % allowSelf must be boolean', node_type_row.id;
            END IF;

            IF rule ? 'acyclic' AND jsonb_typeof(rule->'acyclic') <> 'boolean' THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % acyclic must be boolean', node_type_row.id;
            END IF;

            IF rule ? 'attributesSchema' AND jsonb_typeof(rule->'attributesSchema') <> 'object' THEN
                RAISE EXCEPTION 'V14 aborted: NodeType % attributesSchema must be an object', node_type_row.id;
            END IF;
        END LOOP;

        SELECT count(*) INTO invalid_count
        FROM (
            SELECT entry_rule.value->>'type' AS relation_type
            FROM jsonb_array_elements(node_type_row.relation_rules->'outgoing') AS entry_rule(value)
            GROUP BY entry_rule.value->>'type'
            HAVING count(*) > 1
        ) duplicate_types;
        IF invalid_count > 0 THEN
            RAISE EXCEPTION 'V14 aborted: NodeType % declares duplicate outgoing relation types', node_type_row.id;
        END IF;
    END LOOP;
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
