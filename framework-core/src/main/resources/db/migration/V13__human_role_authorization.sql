CREATE TABLE fw_auth_role_membership (
    id UUID PRIMARY KEY,
    human_identity_node_id UUID NOT NULL,
    role_node_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    valid_from TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    valid_until TIMESTAMPTZ,
    granted_by_human_identity_node_id UUID NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_role_membership_status
        CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED')),
    CONSTRAINT ck_fw_auth_role_membership_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_auth_role_membership_validity
        CHECK (valid_until IS NULL OR valid_until > valid_from),
    CONSTRAINT ck_fw_auth_role_membership_revocation
        CHECK ((status = 'ACTIVE' AND revoked_at IS NULL)
            OR (status IN ('REVOKED', 'EXPIRED') AND revoked_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_fw_auth_role_membership_live
    ON fw_auth_role_membership(human_identity_node_id, role_node_id)
    WHERE status = 'ACTIVE';

CREATE INDEX ix_fw_auth_role_membership_subject_status
    ON fw_auth_role_membership(human_identity_node_id, status, valid_until);

CREATE INDEX ix_fw_auth_role_membership_role_status
    ON fw_auth_role_membership(role_node_id, status, valid_until);

CREATE TABLE fw_auth_role_permission (
    id UUID PRIMARY KEY,
    role_node_id UUID NOT NULL,
    action VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    valid_from TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    valid_until TIMESTAMPTZ,
    granted_by_human_identity_node_id UUID NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_role_permission_status
        CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED')),
    CONSTRAINT ck_fw_auth_role_permission_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_auth_role_permission_validity
        CHECK (valid_until IS NULL OR valid_until > valid_from),
    CONSTRAINT ck_fw_auth_role_permission_revocation
        CHECK ((status = 'ACTIVE' AND revoked_at IS NULL)
            OR (status IN ('REVOKED', 'EXPIRED') AND revoked_at IS NOT NULL)),
    CONSTRAINT ck_fw_auth_role_permission_action
        CHECK (action ~ '^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$')
);

CREATE UNIQUE INDEX uq_fw_auth_role_permission_live
    ON fw_auth_role_permission(role_node_id, action)
    WHERE status = 'ACTIVE';

CREATE INDEX ix_fw_auth_role_permission_action_status
    ON fw_auth_role_permission(action, status, valid_until);

CREATE INDEX ix_fw_auth_role_permission_role_status
    ON fw_auth_role_permission(role_node_id, status, valid_until);
