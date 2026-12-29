CREATE TABLE fw_auth_legacy_authorization_migration (
    record_type VARCHAR(24) NOT NULL,
    legacy_id UUID NOT NULL,
    legacy_record JSONB NOT NULL,
    migration_status VARCHAR(16) NOT NULL,
    converted_relation_id UUID REFERENCES fw_node_relation(id),
    last_error TEXT,
    captured_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_fw_auth_legacy_authorization_migration
        PRIMARY KEY (record_type, legacy_id),
    CONSTRAINT ck_fw_auth_legacy_authorization_record_type
        CHECK (record_type IN ('ROLE_MEMBERSHIP', 'ROLE_PERMISSION')),
    CONSTRAINT ck_fw_auth_legacy_authorization_status
        CHECK (migration_status IN ('PENDING', 'CONVERTED', 'REJECTED')),
    CONSTRAINT ck_fw_auth_legacy_authorization_result
        CHECK (
            (migration_status = 'PENDING' AND converted_relation_id IS NULL)
            OR (migration_status = 'CONVERTED' AND converted_relation_id IS NOT NULL)
            OR (migration_status = 'REJECTED' AND converted_relation_id IS NULL)
        ),
    CONSTRAINT ck_fw_auth_legacy_authorization_error
        CHECK (migration_status <> 'REJECTED' OR NULLIF(last_error, '') IS NOT NULL)
);

CREATE INDEX ix_fw_auth_legacy_authorization_pending
    ON fw_auth_legacy_authorization_migration (record_type, captured_at, legacy_id)
    WHERE migration_status = 'PENDING';

INSERT INTO fw_auth_legacy_authorization_migration
    (record_type, legacy_id, legacy_record, migration_status, captured_at, updated_at)
SELECT
    'ROLE_MEMBERSHIP',
    membership.id,
    to_jsonb(membership),
    'PENDING',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
FROM fw_auth_role_membership membership;

INSERT INTO fw_auth_legacy_authorization_migration
    (record_type, legacy_id, legacy_record, migration_status, captured_at, updated_at)
SELECT
    'ROLE_PERMISSION',
    permission.id,
    to_jsonb(permission),
    'PENDING',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
FROM fw_auth_role_permission permission;
