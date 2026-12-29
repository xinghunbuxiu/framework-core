CREATE TABLE fw_platform_bootstrap_state (
    state_key VARCHAR(64) PRIMARY KEY,
    status VARCHAR(16) NOT NULL,
    human_node_id UUID REFERENCES fw_node(id),
    completed_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_platform_bootstrap_state_key
        CHECK (state_key = 'INITIAL_ADMINISTRATOR'),
    CONSTRAINT ck_fw_platform_bootstrap_state_status
        CHECK (
            (status = 'PENDING' AND human_node_id IS NULL AND completed_at IS NULL)
            OR
            (status = 'COMPLETED' AND human_node_id IS NOT NULL AND completed_at IS NOT NULL)
        )
);


-- Existing active administrator memberships become permanent under ADR-0021.
WITH changed_memberships AS (
    UPDATE fw_node_relation
    SET valid_until = NULL,
        revision = revision + 1,
        updated_at = CURRENT_TIMESTAMP
    WHERE target_node_id = '00000000-0000-4000-8000-000000000008'
      AND declared_by_node_id = '00000000-0000-4000-8000-000000000002'
      AND relation_type = 'AUTH.MEMBER_OF'
      AND status IN ('ACTIVE', 'SUSPENDED')
      AND valid_until IS NOT NULL
    RETURNING id, declared_by_node_id
)
INSERT INTO fw_node_relation_audit_event (
    id, relation_id, actor_kind, actor_node_id, declared_by_node_id,
    operation, decision, decision_context, occurred_at
)
SELECT
    gen_random_uuid(), changed.id, 'FRAMEWORK',
    '00000000-0000-4000-8000-000000000002',
    changed.declared_by_node_id,
    'UPDATE_VALIDITY', 'ALLOW',
    jsonb_build_object(
        'origin', 'database-migration',
        'migrationVersion', 'V51',
        'reason', 'PLATFORM_ADMINISTRATOR_MEMBERSHIP_MADE_PERMANENT'
    ),
    CURRENT_TIMESTAMP
FROM changed_memberships changed;

-- Do not silently accept a database that already has administrator history but no active
-- permanent administrator. Fresh installations have no membership history and remain PENDING.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM fw_node_relation
        WHERE target_node_id = '00000000-0000-4000-8000-000000000008'
          AND declared_by_node_id = '00000000-0000-4000-8000-000000000002'
          AND relation_type = 'AUTH.MEMBER_OF'
    ) AND NOT EXISTS (
        SELECT 1
        FROM fw_node_relation r
        JOIN fw_node h ON h.id = r.source_node_id
        JOIN fw_node role ON role.id = r.target_node_id
        WHERE r.source_node_type_id = '00000000-0000-4000-8000-000000000006'
          AND r.target_node_id = '00000000-0000-4000-8000-000000000008'
          AND r.declared_by_node_id = '00000000-0000-4000-8000-000000000002'
          AND r.relation_type = 'AUTH.MEMBER_OF'
          AND r.status = 'ACTIVE'
          AND r.valid_from <= CURRENT_TIMESTAMP
          AND r.valid_until IS NULL
          AND h.type_id = '00000000-0000-4000-8000-000000000006'
          AND h.status = 'ACTIVE'
          AND role.type_id = '00000000-0000-4000-8000-000000000007'
          AND role.status = 'ACTIVE'
    ) THEN
        RAISE EXCEPTION 'Platform Administrator continuity violation: no active permanent administrator exists';
    END IF;
END $$;

-- Existing installations with an administrator are already provisioned. Only a fresh
-- installation without any administrator membership history remains eligible for first setup.
INSERT INTO fw_platform_bootstrap_state (state_key, status, human_node_id, completed_at)
SELECT
    'INITIAL_ADMINISTRATOR',
    CASE WHEN admin.human_node_id IS NULL THEN 'PENDING' ELSE 'COMPLETED' END,
    admin.human_node_id,
    CASE WHEN admin.human_node_id IS NULL THEN NULL ELSE CURRENT_TIMESTAMP END
FROM (
    SELECT r.source_node_id AS human_node_id
    FROM fw_node_relation r
    JOIN fw_node h ON h.id = r.source_node_id
    JOIN fw_node role ON role.id = r.target_node_id
    WHERE r.source_node_type_id = '00000000-0000-4000-8000-000000000006'
      AND r.target_node_id = '00000000-0000-4000-8000-000000000008'
      AND r.declared_by_node_id = '00000000-0000-4000-8000-000000000002'
      AND r.relation_type = 'AUTH.MEMBER_OF'
      AND r.status = 'ACTIVE'
      AND r.valid_from <= CURRENT_TIMESTAMP
      AND r.valid_until IS NULL
      AND h.type_id = '00000000-0000-4000-8000-000000000006'
      AND h.status = 'ACTIVE'
      AND role.type_id = '00000000-0000-4000-8000-000000000007'
      AND role.status = 'ACTIVE'
    ORDER BY r.created_at ASC, r.id ASC
    LIMIT 1
) admin
RIGHT JOIN (SELECT 1) singleton ON TRUE;
