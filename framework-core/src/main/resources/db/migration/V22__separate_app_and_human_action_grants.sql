DO $$
DECLARE
    app_type_id UUID;
    role_type_id UUID;
BEGIN
    SELECT id INTO app_type_id
    FROM fw_node_type WHERE namespace='SYS' AND code='APP' AND status='ACTIVE';
    SELECT id INTO role_type_id
    FROM fw_node_type WHERE namespace='SYS' AND code='AUTH_ROLE' AND status='ACTIVE';

    IF (app_type_id IS NULL) <> (role_type_id IS NULL) THEN
        RAISE EXCEPTION 'V22 aborted: platform APP and AUTH_ROLE NodeTypes are only partially initialized';
    END IF;

    IF app_type_id IS NULL THEN
        RETURN;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE source_node_type_id=app_type_id
          AND relation_type NOT IN (
              'SYS.APP_SERVICE_IDENTITY',
              'APP.REQUESTS_ACTION',
              'APP.GRANTS_ACTION'
          )
    ) THEN
        RAISE EXCEPTION 'V22 aborted: APP NodeType has relations outside the declared v3 contract';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE source_node_type_id=app_type_id
          AND relation_type IN ('APP.REQUESTS_ACTION', 'APP.GRANTS_ACTION')
          AND declared_by_node_id <> source_node_id
          AND relation_type='APP.REQUESTS_ACTION'
    ) THEN
        RAISE EXCEPTION 'V22 aborted: existing App action requests are not self-declared';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE source_node_type_id=role_type_id
          AND relation_type <> 'AUTH.GRANTS_ACTION'
    ) THEN
        RAISE EXCEPTION 'V22 aborted: AUTH_ROLE NodeType has relations outside the declared action-grant contract';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE source_node_type_id=role_type_id
          AND relation_type='AUTH.GRANTS_ACTION'
          AND (
              jsonb_typeof(attributes) IS DISTINCT FROM 'object'
              OR NULLIF(attributes->>'actionId', '') IS NULL
              OR jsonb_typeof(attributes->'approvedScope') IS DISTINCT FROM 'object'
              OR (attributes ? 'requestRelationId'
                  AND jsonb_typeof(attributes->'requestRelationId') IS DISTINCT FROM 'string')
          )
    ) THEN
        RAISE EXCEPTION 'V22 aborted: existing HUMAN role grants violate the separated grant metadata contract';
    END IF;
END $$;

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
        },
        {
            "type": "APP.GRANTS_ACTION",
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
WHERE namespace='SYS' AND code='APP';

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
                "required": ["actionId", "approvedScope"],
                "additionalProperties": false
            }
        }
    ]
}'::jsonb,
revision = revision + 1,
updated_at = CURRENT_TIMESTAMP
WHERE namespace='SYS' AND code='AUTH_ROLE';
