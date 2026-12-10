DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE relation_type IN ('AUTH.GRANTS_ACTION','APP.GRANTS_ACTION')
          AND jsonb_typeof(attributes->'actionId') = 'string'
          AND uniqueness_key ? 'actionId'
          AND uniqueness_key->>'actionId' IS DISTINCT FROM attributes->>'actionId'
    ) THEN
        RAISE EXCEPTION 'V26 aborted: relation uniqueness actionId conflicts with validated relation attributes';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE status IN ('ACTIVE','SUSPENDED')
          AND relation_type IN ('AUTH.GRANTS_ACTION','APP.GRANTS_ACTION')
          AND jsonb_typeof(attributes->'actionId') = 'string'
        GROUP BY (uniqueness_key || jsonb_build_object('actionId', attributes->>'actionId'))
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'V26 aborted: action-aware relation identity would merge existing live relations';
    END IF;
END $$;

UPDATE fw_node_relation
SET uniqueness_key = uniqueness_key || jsonb_build_object('actionId', attributes->>'actionId'),
    revision = revision + 1,
    updated_at = CURRENT_TIMESTAMP
WHERE relation_type IN ('AUTH.GRANTS_ACTION','APP.GRANTS_ACTION')
  AND jsonb_typeof(attributes->'actionId') = 'string'
  AND (
      NOT (uniqueness_key ? 'actionId')
      OR uniqueness_key->>'actionId' IS DISTINCT FROM attributes->>'actionId'
  );
