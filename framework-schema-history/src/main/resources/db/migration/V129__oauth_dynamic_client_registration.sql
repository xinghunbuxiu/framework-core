ALTER TABLE fw_auth_oauth_client
    RENAME COLUMN created_by_human_node_id TO created_by_node_id;

ALTER INDEX ix_fw_auth_oauth_client_creator
    RENAME TO ix_fw_auth_oauth_client_creator_source;

ALTER TABLE fw_auth_oauth_client
    ADD COLUMN registration_source VARCHAR(16) NOT NULL DEFAULT 'ADMIN',
    ADD CONSTRAINT ck_fw_auth_oauth_client_registration_source
      CHECK (registration_source IN ('ADMIN','DYNAMIC'));

DROP INDEX ix_fw_auth_oauth_client_creator_source;
CREATE INDEX ix_fw_auth_oauth_client_creator_source
    ON fw_auth_oauth_client(created_by_node_id, registration_source, status);

ALTER TABLE fw_auth_oauth_client_audit_event
    DROP CONSTRAINT ck_fw_auth_oauth_client_audit_actor,
    DROP CONSTRAINT ck_fw_auth_oauth_client_audit_reason;

ALTER TABLE fw_auth_oauth_client_audit_event
    ADD CONSTRAINT ck_fw_auth_oauth_client_audit_actor
      CHECK (actor_type IN ('HUMAN','SYSTEM')),
    ADD CONSTRAINT ck_fw_auth_oauth_client_audit_reason
      CHECK (
        (operation = 'CREATE' AND reason_code IN ('ADMIN_CREATED','DYNAMIC_REGISTERED'))
        OR (operation = 'ROTATE_SECRET' AND reason_code = 'ADMIN_ROTATED_SECRET')
        OR (operation = 'REVOKE' AND reason_code = 'ADMIN_REVOKED')
      ),
    ADD CONSTRAINT ck_fw_auth_oauth_client_audit_create_actor
      CHECK (
        operation <> 'CREATE'
        OR (reason_code = 'ADMIN_CREATED' AND actor_type = 'HUMAN')
        OR (reason_code = 'DYNAMIC_REGISTERED' AND actor_type = 'SYSTEM')
      );

CREATE TABLE fw_auth_oauth_dynamic_registration_attempt (
    id UUID PRIMARY KEY,
    outcome VARCHAR(16) NOT NULL,
    client_record_id UUID REFERENCES fw_auth_oauth_client(id),
    reason_code VARCHAR(64),
    correlation_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    CONSTRAINT ck_fw_auth_oauth_dynamic_registration_outcome
      CHECK (outcome IN ('PENDING','REGISTERED','REJECTED')),
    CONSTRAINT ck_fw_auth_oauth_dynamic_registration_completion
      CHECK (
        (outcome = 'PENDING' AND client_record_id IS NULL AND reason_code IS NULL AND completed_at IS NULL)
        OR (outcome = 'REGISTERED' AND client_record_id IS NOT NULL
            AND reason_code = 'DYNAMIC_REGISTERED' AND completed_at IS NOT NULL)
        OR (outcome = 'REJECTED' AND client_record_id IS NULL
            AND reason_code IS NOT NULL AND completed_at IS NOT NULL)
      )
);

CREATE INDEX ix_fw_auth_oauth_dynamic_registration_window
    ON fw_auth_oauth_dynamic_registration_attempt(created_at DESC);
