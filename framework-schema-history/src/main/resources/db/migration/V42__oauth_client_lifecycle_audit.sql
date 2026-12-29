CREATE TABLE fw_auth_oauth_client_audit_event (
    id UUID PRIMARY KEY,
    client_record_id UUID NOT NULL REFERENCES fw_auth_oauth_client(id),
    client_id VARCHAR(96) NOT NULL,
    actor_type VARCHAR(16) NOT NULL,
    actor_node_id UUID NOT NULL REFERENCES fw_node(id),
    operation VARCHAR(24) NOT NULL,
    before_status VARCHAR(16),
    after_status VARCHAR(16) NOT NULL,
    before_revision BIGINT,
    after_revision BIGINT NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    correlation_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_auth_oauth_client_audit_actor
      CHECK (actor_type = 'HUMAN'),
    CONSTRAINT ck_fw_auth_oauth_client_audit_operation
      CHECK (operation IN ('CREATE','ROTATE_SECRET','REVOKE')),
    CONSTRAINT ck_fw_auth_oauth_client_audit_status
      CHECK (
        (before_status IS NULL OR before_status IN ('ACTIVE','SUSPENDED','REVOKED'))
        AND after_status IN ('ACTIVE','SUSPENDED','REVOKED')
      ),
    CONSTRAINT ck_fw_auth_oauth_client_audit_revision
      CHECK (
        (operation = 'CREATE' AND before_status IS NULL AND after_status = 'ACTIVE'
          AND before_revision IS NULL AND after_revision = 1)
        OR
        (operation = 'ROTATE_SECRET' AND before_status = 'ACTIVE' AND after_status = 'ACTIVE'
          AND before_revision > 0 AND after_revision = before_revision + 1)
        OR
        (operation = 'REVOKE' AND before_status IN ('ACTIVE','SUSPENDED') AND after_status = 'REVOKED'
          AND before_revision > 0 AND after_revision = before_revision + 1)
      ),
    CONSTRAINT ck_fw_auth_oauth_client_audit_reason
      CHECK (
        (operation = 'CREATE' AND reason_code = 'ADMIN_CREATED')
        OR (operation = 'ROTATE_SECRET' AND reason_code = 'ADMIN_ROTATED_SECRET')
        OR (operation = 'REVOKE' AND reason_code = 'ADMIN_REVOKED')
      )
);

CREATE INDEX ix_fw_auth_oauth_client_audit_client_time
    ON fw_auth_oauth_client_audit_event(client_record_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_client_audit_actor_time
    ON fw_auth_oauth_client_audit_event(actor_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_client_audit_public_id_time
    ON fw_auth_oauth_client_audit_event(client_id, occurred_at DESC);
