INSERT INTO fw_auth_legacy_authorization_migration
    (record_type, legacy_id, legacy_record, migration_status, captured_at, updated_at)
SELECT
    'ROLE_MEMBERSHIP', membership.id, to_jsonb(membership), 'PENDING',
    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM fw_auth_role_membership membership
ON CONFLICT (record_type, legacy_id) DO NOTHING;

INSERT INTO fw_auth_legacy_authorization_migration
    (record_type, legacy_id, legacy_record, migration_status, captured_at, updated_at)
SELECT
    'ROLE_PERMISSION', permission.id, to_jsonb(permission), 'PENDING',
    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM fw_auth_role_permission permission
ON CONFLICT (record_type, legacy_id) DO NOTHING;

DO $$
DECLARE
    human_type_id UUID;
    role_type_id UUID;
    platform_node_id UUID := '00000000-0000-4000-8000-000000000002';
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM fw_auth_legacy_authorization_migration
        WHERE record_type='ROLE_MEMBERSHIP' AND migration_status='PENDING'
    ) THEN
        RETURN;
    END IF;

    SELECT id INTO human_type_id
    FROM fw_node_type
    WHERE namespace='SYS' AND code='HUMAN_IDENTITY' AND status='ACTIVE';

    SELECT id INTO role_type_id
    FROM fw_node_type
    WHERE namespace='SYS' AND code='AUTH_ROLE' AND status='ACTIVE';

    IF human_type_id IS NULL OR role_type_id IS NULL THEN
        RAISE EXCEPTION 'V24 aborted: active HUMAN_IDENTITY and AUTH_ROLE NodeTypes are required';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM fw_node
        WHERE id=platform_node_id
          AND type_id='00000000-0000-4000-8000-000000000001'::uuid
          AND status='ACTIVE'
    ) THEN
        RAISE EXCEPTION 'V24 aborted: active Platform Node is required';
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM fw_node_type
        WHERE id=human_type_id
          AND relation_rules @> '{
              "schemaVersion": 2,
              "outgoing": [{
                  "type": "AUTH.MEMBER_OF",
                  "targetTypes": ["SYS/AUTH_ROLE"],
                  "cardinality": "MANY_TO_MANY",
                  "uniqueness": "GLOBAL",
                  "allowSelf": false,
                  "acyclic": false,
                  "declarerPolicy": "PLATFORM_ONLY"
              }]
          }'::jsonb
    ) THEN
        RAISE EXCEPTION 'V24 aborted: HUMAN_IDENTITY does not declare the expected AUTH.MEMBER_OF contract';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_auth_role_membership current_record
        JOIN fw_auth_legacy_authorization_migration staged
          ON staged.record_type='ROLE_MEMBERSHIP'
         AND staged.legacy_id=current_record.id
        WHERE staged.migration_status='PENDING'
          AND staged.legacy_record IS DISTINCT FROM to_jsonb(current_record)
    ) THEN
        RAISE EXCEPTION 'V24 aborted: a legacy membership changed after it was staged; refresh and review its snapshot';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_auth_legacy_authorization_migration staged
        WHERE staged.record_type='ROLE_MEMBERSHIP'
          AND staged.migration_status='PENDING'
          AND (
              (staged.legacy_record->>'status' IS NULL OR staged.legacy_record->>'status' NOT IN ('ACTIVE','REVOKED','EXPIRED'))
              OR COALESCE(staged.legacy_record->>'revision','') !~ '^[1-9][0-9]*$'
              OR COALESCE(staged.legacy_record->>'human_identity_node_id','') !~
                 '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
              OR COALESCE(staged.legacy_record->>'role_node_id','') !~
                 '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
              OR COALESCE(staged.legacy_record->>'granted_by_human_identity_node_id','') !~
                 '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
              OR NULLIF(staged.legacy_record->>'valid_from','') IS NULL
              OR NULLIF(staged.legacy_record->>'created_at','') IS NULL
              OR NULLIF(staged.legacy_record->>'updated_at','') IS NULL
              OR (
                  NULLIF(staged.legacy_record->>'valid_until','') IS NOT NULL
                  AND (staged.legacy_record->>'valid_until')::timestamptz
                      <= (staged.legacy_record->>'valid_from')::timestamptz
              )
              OR (staged.legacy_record->>'human_identity_node_id')::uuid
                  = (staged.legacy_record->>'role_node_id')::uuid
              OR NOT EXISTS (
                  SELECT 1 FROM fw_node human
                  WHERE human.id=(staged.legacy_record->>'human_identity_node_id')::uuid
                    AND human.type_id=human_type_id
              )
              OR NOT EXISTS (
                  SELECT 1 FROM fw_node role
                  WHERE role.id=(staged.legacy_record->>'role_node_id')::uuid
                    AND role.type_id=role_type_id
              )
              OR NOT EXISTS (
                  SELECT 1 FROM fw_node grantor
                  WHERE grantor.id=(staged.legacy_record->>'granted_by_human_identity_node_id')::uuid
                    AND grantor.type_id=human_type_id
              )
              OR EXISTS (
                  SELECT 1 FROM fw_node_relation existing
                  WHERE existing.id=staged.legacy_id
              )
          )
    ) THEN
        RAISE EXCEPTION 'V24 aborted: one or more staged role memberships cannot be converted without losing identity or provenance';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fw_auth_legacy_authorization_migration staged
        JOIN fw_node_relation existing
          ON existing.uniqueness_key = jsonb_build_object(
              'mode','GLOBAL',
              'sourceNodeTypeId',human_type_id::text,
              'relationType','AUTH.MEMBER_OF',
              'sourceNodeId',staged.legacy_record->>'human_identity_node_id',
              'targetNodeId',staged.legacy_record->>'role_node_id'
          )
        WHERE staged.record_type='ROLE_MEMBERSHIP'
          AND staged.migration_status='PENDING'
          AND staged.legacy_record->>'status'='ACTIVE'
          AND (
              staged.legacy_record->>'valid_until' IS NULL
              OR (staged.legacy_record->>'valid_until')::timestamptz > CURRENT_TIMESTAMP
          )
          AND existing.status IN ('ACTIVE','SUSPENDED')
    ) THEN
        RAISE EXCEPTION 'V24 aborted: a live membership relation already exists for a staged legacy membership';
    END IF;
END $$;

INSERT INTO fw_node_relation
    (id,source_node_id,source_node_type_id,relation_type,target_node_id,declared_by_node_id,
     status,uniqueness_key,attributes,allow_self,valid_from,valid_until,revision,created_at,updated_at)
SELECT
    staged.legacy_id,
    (staged.legacy_record->>'human_identity_node_id')::uuid,
    human_type.id,
    'AUTH.MEMBER_OF',
    (staged.legacy_record->>'role_node_id')::uuid,
    '00000000-0000-4000-8000-000000000002'::uuid,
    CASE
        WHEN staged.legacy_record->>'status'='REVOKED' THEN 'REVOKED'
        WHEN staged.legacy_record->>'status'='EXPIRED'
          OR (
              staged.legacy_record->>'valid_until' IS NOT NULL
              AND (staged.legacy_record->>'valid_until')::timestamptz <= CURRENT_TIMESTAMP
          ) THEN 'EXPIRED'
        ELSE 'ACTIVE'
    END,
    jsonb_build_object(
        'mode','GLOBAL',
        'sourceNodeTypeId',human_type.id::text,
        'relationType','AUTH.MEMBER_OF',
        'sourceNodeId',staged.legacy_record->>'human_identity_node_id',
        'targetNodeId',staged.legacy_record->>'role_node_id'
    ),
    '{}'::jsonb,
    FALSE,
    (staged.legacy_record->>'valid_from')::timestamptz,
    NULLIF(staged.legacy_record->>'valid_until','')::timestamptz,
    (staged.legacy_record->>'revision')::bigint,
    (staged.legacy_record->>'created_at')::timestamptz,
    (staged.legacy_record->>'updated_at')::timestamptz
FROM fw_auth_legacy_authorization_migration staged
CROSS JOIN fw_node_type human_type
WHERE staged.record_type='ROLE_MEMBERSHIP'
  AND staged.migration_status='PENDING'
  AND human_type.namespace='SYS'
  AND human_type.code='HUMAN_IDENTITY'
  AND human_type.status='ACTIVE';

INSERT INTO fw_node_relation_audit_event
    (id,relation_id,actor_kind,actor_node_id,declared_by_node_id,
     operation,decision,decision_context,occurred_at)
SELECT
    gen_random_uuid(),
    staged.legacy_id,
    'HUMAN',
    (staged.legacy_record->>'granted_by_human_identity_node_id')::uuid,
    '00000000-0000-4000-8000-000000000002'::uuid,
    'CREATE',
    'ALLOW',
    jsonb_build_object(
        'origin','legacy-authorization-migration',
        'legacyRecordType','ROLE_MEMBERSHIP',
        'legacyRecordId',staged.legacy_id::text,
        'legacyStatus',staged.legacy_record->>'status',
        'legacyRevision',(staged.legacy_record->>'revision')::bigint,
        'legacyGrantedAt',staged.legacy_record->>'created_at',
        'legacyRevokedAt',staged.legacy_record->>'revoked_at'
    ),
    (staged.legacy_record->>'created_at')::timestamptz
FROM fw_auth_legacy_authorization_migration staged
WHERE staged.record_type='ROLE_MEMBERSHIP'
  AND staged.migration_status='PENDING';

INSERT INTO fw_node_relation_audit_event
    (id,relation_id,actor_kind,actor_node_id,declared_by_node_id,
     operation,decision,decision_context,occurred_at)
SELECT
    gen_random_uuid(),
    staged.legacy_id,
    'HUMAN',
    (staged.legacy_record->>'granted_by_human_identity_node_id')::uuid,
    '00000000-0000-4000-8000-000000000002'::uuid,
    CASE
        WHEN staged.legacy_record->>'status'='REVOKED' THEN 'REVOKE'
        ELSE 'EXPIRE'
    END,
    'ALLOW',
    jsonb_build_object(
        'origin','legacy-authorization-migration',
        'legacyRecordType','ROLE_MEMBERSHIP',
        'legacyRecordId',staged.legacy_id::text,
        'legacyStatus',staged.legacy_record->>'status',
        'terminalTimestampSource',
            CASE
                WHEN NULLIF(staged.legacy_record->>'revoked_at','') IS NOT NULL THEN 'revoked_at'
                ELSE 'valid_until'
            END
    ),
    COALESCE(
        NULLIF(staged.legacy_record->>'revoked_at','')::timestamptz,
        NULLIF(staged.legacy_record->>'valid_until','')::timestamptz
    )
FROM fw_auth_legacy_authorization_migration staged
WHERE staged.record_type='ROLE_MEMBERSHIP'
  AND staged.migration_status='PENDING'
  AND (
      staged.legacy_record->>'status' IN ('REVOKED','EXPIRED')
      OR (
          staged.legacy_record->>'status'='ACTIVE'
          AND NULLIF(staged.legacy_record->>'valid_until','')::timestamptz <= CURRENT_TIMESTAMP
      )
  );

UPDATE fw_auth_legacy_authorization_migration staged
SET migration_status='CONVERTED',
    converted_relation_id=staged.legacy_id,
    last_error=NULL,
    updated_at=CURRENT_TIMESTAMP
WHERE staged.record_type='ROLE_MEMBERSHIP'
  AND staged.migration_status='PENDING';
