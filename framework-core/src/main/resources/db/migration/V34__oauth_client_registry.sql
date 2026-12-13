CREATE TABLE fw_auth_oauth_client (
    id UUID PRIMARY KEY,
    client_id VARCHAR(96) NOT NULL UNIQUE,
    client_secret_hash CHAR(64),
    client_name VARCHAR(200) NOT NULL,
    client_type VARCHAR(16) NOT NULL,
    token_endpoint_auth_method VARCHAR(32) NOT NULL,
    redirect_uris JSONB NOT NULL,
    grant_types JSONB NOT NULL,
    response_types JSONB NOT NULL,
    allowed_scopes JSONB NOT NULL,
    allowed_resources JSONB NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_by_human_node_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_auth_oauth_client_type
      CHECK (client_type IN ('PUBLIC','CONFIDENTIAL')),
    CONSTRAINT ck_fw_auth_oauth_client_auth_method
      CHECK (token_endpoint_auth_method IN ('none','client_secret_basic')),
    CONSTRAINT ck_fw_auth_oauth_client_secret
      CHECK (
        (client_type='PUBLIC' AND client_secret_hash IS NULL AND token_endpoint_auth_method='none')
        OR
        (client_type='CONFIDENTIAL' AND client_secret_hash IS NOT NULL
          AND token_endpoint_auth_method='client_secret_basic')
      ),
    CONSTRAINT ck_fw_auth_oauth_client_status
      CHECK (status IN ('ACTIVE','SUSPENDED','REVOKED')),
    CONSTRAINT ck_fw_auth_oauth_client_revision CHECK (revision > 0),
    CONSTRAINT ck_fw_auth_oauth_client_revoked_at
      CHECK ((status='REVOKED') = (revoked_at IS NOT NULL)),
    CONSTRAINT ck_fw_auth_oauth_client_redirects_array
      CHECK (jsonb_typeof(redirect_uris)='array'),
    CONSTRAINT ck_fw_auth_oauth_client_grants_array
      CHECK (jsonb_typeof(grant_types)='array'),
    CONSTRAINT ck_fw_auth_oauth_client_responses_array
      CHECK (jsonb_typeof(response_types)='array'),
    CONSTRAINT ck_fw_auth_oauth_client_scopes_array
      CHECK (jsonb_typeof(allowed_scopes)='array'),
    CONSTRAINT ck_fw_auth_oauth_client_resources_array
      CHECK (jsonb_typeof(allowed_resources)='array')
);

CREATE INDEX ix_fw_auth_oauth_client_status
    ON fw_auth_oauth_client(status, created_at DESC);
CREATE INDEX ix_fw_auth_oauth_client_creator
    ON fw_auth_oauth_client(created_by_human_node_id, status);
