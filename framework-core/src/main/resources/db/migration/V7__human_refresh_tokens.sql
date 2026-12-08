CREATE TABLE fw_auth_human_refresh_token (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL,
    token_hash CHAR(64) NOT NULL UNIQUE,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    replaced_by_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_human_refresh_token_status CHECK (status IN ('ACTIVE','ROTATED','REVOKED'))
);
CREATE INDEX ix_fw_auth_human_refresh_token_session
    ON fw_auth_human_refresh_token(session_id, status);
