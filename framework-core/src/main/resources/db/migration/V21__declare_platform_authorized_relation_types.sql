DO $$
DECLARE
    app_type_id UUID;
    human_type_id UUID;
    role_type_id UUID;
    platform_node_id UUID := '00000000-0000-4000-8000-000000000002';
BEGIN
    SELECT id INTO app_type_id
    FROM fw_node_type WHERE namespace='SYS' AND code='APP' AND status='ACTIVE';
    SELECT id INTO human_type_id
    FROM fw_node_type WHERE namespace='SYS' AND code='HUMAN_IDENTITY' AND status='ACTIVE';
    SELECT id INTO role_type_id
    FROM fw_node_type WHERE namespace='SYS' AND code='AUTH_ROLE' AND status='ACTIVE';

    IF app_type_id IS NOT NULL OR human_type_id IS NOT NULL OR role_type_id IS NOT NULL THEN
        IF app_type_id IS NULL OR human_type_id IS NULL OR role_type_id IS NULL THEN
            RAISE EXCEPTION 'V21 aborted: platform NodeType catalog is only partially initialized';
        END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=app_type_id
          AND relation_type NOT IN ('SYS.APP_SERVICE_IDENTITY', 'APP.REQUESTS_ACTION')
    ) THEN
        RAISE EXCEPTION 'V21 aborted: APP NodeType has relations outside the declared v2 contract';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=app_type_id
          AND relation_type='APP.REQUESTS_ACTION'
          AND declared_by_node_id <> source_node_id
    ) THEN
        RAISE EXCEPTION 'V21 aborted: existing App action requests are not self-declared';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=app_type_id
          AND relation_type='APP.REQUESTS_ACTION'
          AND (
              jsonb_typeof(attributes) IS DISTINCT FROM 'object'
              OR NULLIF(attributes->>'actionId', '') IS NULL
              OR jsonb_typeof(attributes->'requestedScope') IS DISTINCT FROM 'object'
              OR NULLIF(attributes->>'manifestVersion', '') IS NULL
              OR source_node_id=target_node_id
          )
    ) THEN
        RAISE EXCEPTION 'V21 aborted: existing App action requests violate the v2 metadata or self-edge contract';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=app_type_id
          AND relation_type='SYS.APP_SERVICE_IDENTITY'
          AND declared_by_node_id <> platform_node_id
    ) THEN
        RAISE EXCEPTION 'V21 aborted: existing App service identity relations are not platform-declared';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=human_type_id
          AND (relation_type <> 'AUTH.MEMBER_OF' OR declared_by_node_id <> platform_node_id)
    ) THEN
        RAISE EXCEPTION 'V21 aborted: existing HUMAN relations conflict with platform-managed membership';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=role_type_id
          AND (relation_type <> 'AUTH.GRANTS_ACTION' OR declared_by_node_id <> platform_node_id)
    ) THEN
        RAISE EXCEPTION 'V21 aborted: existing AUTH_ROLE relations conflict with platform-managed grants';
    END IF;

    IF EXISTS (
        SELECT 1 FROM fw_node_relation
        WHERE source_node_type_id=role_type_id
          AND relation_type='AUTH.GRANTS_ACTION'
          AND (
              jsonb_typeof(attributes) IS DISTINCT FROM 'object'
              OR NULLIF(attributes->>'actionId', '') IS NULL
              OR jsonb_typeof(attributes->'approvedScope') IS DISTINCT FROM 'object'
              OR NULLIF(attributes->>'requestRelationId', '') IS NULL
              OR source_node_id=target_node_id
          )
    ) THEN
        RAISE EXCEPTION 'V21 aborted: existing role grants violate the v2 metadata or self-edge contract';
    END IF;
    END IF;
    END IF;
END $;

UPDATE fw_node_type
SET relation_rules = '{
    "schemaVersion": 2,
    "outgoing": [
        {
            "type": "SYS.APP_SERVICE_IDENTITY",
            "targetTypes": ["SYS/SERVICE_IDENTITY"],
            "cardinality": "ONE_TO_ONE",
            "uniqueness": "GLOBAL",
            "allowSelf": false,
            "acyclic": false,
            "declarerPolicy": "PLATFORM_ONLY"
        },
        {
            "type": "APP.REQUESTS_ACTION",
            "targetTypes": [],
            "cardinality": "MANY_TO_MANY",
            "uniqueness": "GLOBAL",
            "allowSelf": false,
            "acyclic": false,
            "declarerPolicy": "SOURCE_OWNER",
            "attributesSchema": {
                "type": "object",
                "properties": {
                    "actionId": {"type": "string", "minLength": 1},
                    "requestedScope": {"type": "object"},
                    "manifestVersion": {"type": "string", "minLength": 1}
                },
                "required": ["actionId", "requestedScope", "manifestVersion"],
                "additionalProperties": false
            }
        }
    ]
}'::jsonb,
revision = revision + 1,
updated_at = CURRENT_TIMESTAMP
WHERE namespace='SYS' AND code='APP';

UPDATE fw_node_type
SET relation_rules = '{
    "schemaVersion": 2,
    "outgoing": [
        {
            "type": "AUTH.MEMBER_OF",
            "targetTypes": ["SYS/AUTH_ROLE"],
            "cardinality": "MANY_TO_MANY",
            "uniqueness": "GLOBAL",
            "allowSelf": false,
            "acyclic": false,
            "declarerPolicy": "PLATFORM_ONLY"
        }
    ]
}'::jsonb,
revision = revision + 1,
updated_at = CURRENT_TIMESTAMP
WHERE namespace='SYS' AND code='HUMAN_IDENTITY';

UPDATE fw_node_type
SET relation_rules = '{
    "schemaVersion": 2,
    "outgoing": [
        {
            "type": "AUTH.GRANTS_ACTION",
            "targetTypes": [],
            "cardinality": "MANY_TO_MANY",
            "uniqueness": "GLOBAL",
            "allowSelf": false,
            "acyclic": false,
            "declarerPolicy": "PLATFORM_ONLY",
            "attributesSchema": {
                "type": "object",
                "properties": {
                    "actionId": {"type": "string", "minLength": 1},
                    "approvedScope": {"type": "object"},
                    "requestRelationId": {"type": "string", "minLength": 1}
                },
                "required": ["actionId", "approvedScope", "requestRelationId"],
                "additionalProperties": false
            }
        }
    ]
}'::jsonb,
revision = revision + 1,
updated_at = CURRENT_TIMESTAMP
WHERE namespace='SYS' AND code='AUTH_ROLE';
