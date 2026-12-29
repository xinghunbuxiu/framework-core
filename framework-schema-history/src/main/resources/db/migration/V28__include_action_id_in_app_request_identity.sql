DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE relation_type='APP.REQUESTS_ACTION'
          AND status IN ('ACTIVE','SUSPENDED')
          AND (
              jsonb_typeof(attributes->'actionId') IS DISTINCT FROM 'string'
              OR NULLIF(attributes->>'actionId', '') IS NULL
          )
    ) THEN
        RAISE EXCEPTION 'V28 aborted: live App action requests must declare a non-empty actionId';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE relation_type='APP.REQUESTS_ACTION'
          AND status IN ('ACTIVE','SUSPENDED')
          AND uniqueness_key ? 'actionId'
          AND uniqueness_key->>'actionId' IS DISTINCT FROM attributes->>'actionId'
    ) THEN
        RAISE EXCEPTION 'V28 aborted: App request uniqueness actionId conflicts with relation attributes';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE relation_type='APP.REQUESTS_ACTION'
          AND status IN ('ACTIVE','SUSPENDED')
          AND jsonb_typeof(attributes->'actionId')='string'
        GROUP BY (uniqueness_key || jsonb_build_object('actionId', attributes->>'actionId'))
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'V28 aborted: action-aware App request identity would merge existing live relations';
    END IF;
END $$;

UPDATE fw_node_relation
SET uniqueness_key = uniqueness_key || jsonb_build_object('actionId', attributes->>'actionId'),
    revision = revision + 1,
    updated_at = CURRENT_TIMESTAMP
WHERE relation_type='APP.REQUESTS_ACTION'
  AND status IN ('ACTIVE','SUSPENDED')
  AND jsonb_typeof(attributes->'actionId')='string'
  AND (
      NOT (uniqueness_key ? 'actionId')
      OR uniqueness_key->>'actionId' IS DISTINCT FROM attributes->>'actionId'
  );
