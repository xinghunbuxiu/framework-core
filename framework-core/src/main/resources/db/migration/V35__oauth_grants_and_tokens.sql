-- OAuth grants and one-time credentials are installation-local Auth records.
-- All bearer values are random and persisted only as SHA-256 hashes.

CREATE TABLE fw_auth_oauth_grant (
    id UUID PRIMARY KEY,
    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    human_node_id UUID NOT NULL,
    human_session_id UUID NOT NULL,
    resource_uri VARCHAR(2048) NOT NULL,
    scopes JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_auth_oauth_grant_status
      CHECK (status IN ('ACTIVE','REVOKED','EXPIRED')),
    CONSTRAINT ck_fw_auth_oauth_grant_scopes_array
      CHECK (jsonb_typeof(scopes)='array'),
    CONSTRAINT ck_fw_auth_oauth_grant_expiry
      CHECK (expires_at > created_at),
    CONSTRAINT ck_fw_auth_oauth_grant_revoked_at
      CHECK ((status='REVOKED') = (revoked_at IS NOT NULL))
);
CREATE INDEX ix_fw_auth_oauth_grant_subject
    ON fw_auth_oauth_grant(human_node_id, human_session_id, status);
CREATE INDEX ix_fw_auth_oauth_grant_client
    ON fw_auth_oauth_grant(client_id, status, created_at DESC);

CREATE TABLE fw_auth_oauth_authorization_code (
    id UUID PRIMARY KEY,
    code_hash CHAR(64) NOT NULL UNIQUE,
    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    redirect_uri VARCHAR(2048) NOT NULL,
    code_challenge VARCHAR(128) NOT NULL,
    code_challenge_method VARCHAR(8) NOT NULL,
    resource_uri VARCHAR(2048) NOT NULL,
    scopes JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_auth_oauth_code_pkce
      CHECK (code_challenge_method='S256'),
    CONSTRAINT ck_fw_auth_oauth_code_scopes_array
      CHECK (jsonb_typeof(scopes)='array'),
    CONSTRAINT ck_fw_auth_oauth_code_expiry
      CHECK (expires_at > created_at)
);
CREATE INDEX ix_fw_auth_oauth_code_expiry
    ON fw_auth_oauth_authorization_code(expires_at);

CREATE TABLE fw_auth_oauth_access_token (
    id UUID PRIMARY KEY,
    token_hash CHAR(64) NOT NULL UNIQUE,
    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    human_node_id UUID NOT NULL,
    human_session_id UUID NOT NULL,
    resource_uri VARCHAR(2048) NOT NULL,
    scopes JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_auth_oauth_access_scopes_array
      CHECK (jsonb_typeof(scopes)='array'),
    CONSTRAINT ck_fw_auth_oauth_access_expiry
      CHECK (expires_at > created_at)
);
CREATE INDEX ix_fw_auth_oauth_access_grant
    ON fw_auth_oauth_access_token(grant_id, expires_at);
CREATE INDEX ix_fw_auth_oauth_access_session
    ON fw_auth_oauth_access_token(human_session_id, expires_at);

CREATE TABLE fw_auth_oauth_refresh_token (
    id UUID PRIMARY KEY,
    token_hash CHAR(64) NOT NULL UNIQUE,
    family_id UUID NOT NULL,
    grant_id UUID NOT NULL REFERENCES fw_auth_oauth_grant(id),
    client_id VARCHAR(96) NOT NULL REFERENCES fw_auth_oauth_client(client_id),
    human_node_id UUID NOT NULL,
    human_session_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    replaced_by_id UUID REFERENCES fw_auth_oauth_refresh_token(id),
    CONSTRAINT ck_fw_auth_oauth_refresh_expiry
      CHECK (expires_at > created_at),
    CONSTRAINT ck_fw_auth_oauth_refresh_replacement
      CHECK (replaced_by_id IS NULL OR consumed_at IS NOT NULL)
);
CREATE INDEX ix_fw_auth_oauth_refresh_family
    ON fw_auth_oauth_refresh_token(family_id);
CREATE INDEX ix_fw_auth_oauth_refresh_grant
    ON fw_auth_oauth_refresh_token(grant_id, expires_at);
