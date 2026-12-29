DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE uniqueness_key ? 'sourceNodeTypeId'
          AND uniqueness_key->>'sourceNodeTypeId' IS NOT NULL
          AND uniqueness_key->>'sourceNodeTypeId' IS DISTINCT FROM source_node_type_id::text
    ) THEN
        RAISE EXCEPTION 'Relation uniqueness key sourceNodeTypeId conflicts with the persisted source NodeType';
    END IF;
END $$;

UPDATE fw_node_relation
SET uniqueness_key = uniqueness_key
    || jsonb_build_object('sourceNodeTypeId', source_node_type_id::text),
    revision = revision + 1,
    updated_at = CURRENT_TIMESTAMP
WHERE NOT (uniqueness_key ? 'sourceNodeTypeId')
   OR uniqueness_key->>'sourceNodeTypeId' IS NULL;
