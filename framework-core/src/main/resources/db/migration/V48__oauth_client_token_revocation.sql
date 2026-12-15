ALTER TABLE fw_auth_oauth_grant_audit_event
    ADD COLUMN actor_client_id VARCHAR(96)
        REFERENCES fw_auth_oauth_client(client_id),
    ADD COLUMN trigger_access_token_id UUID
        REFERENCES fw_auth_oauth_access_token(id),
    ADD COLUMN trigger_refresh_token_id UUID
        REFERENCES fw_auth_oauth_refresh_token(id);

ALTER TABLE fw_auth_oauth_grant_audit_event
    DROP CONSTRAINT ck_fw_auth_oauth_grant_audit_actor,
    DROP CONSTRAINT ck_fw_auth_oauth_grant_audit_operation;

ALTER TABLE fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT ck_fw_auth_oauth_grant_audit_actor
      CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL
          AND actor_system_code IS NULL AND actor_client_id IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL
          AND actor_system_code IS NOT NULL AND actor_client_id IS NULL)
        OR
        (actor_type = 'OAUTH_CLIENT' AND actor_node_id IS NULL
          AND actor_system_code IS NULL AND actor_client_id IS NOT NULL
          AND actor_client_id = client_id)
      ),
    ADD CONSTRAINT ck_fw_auth_oauth_grant_audit_operation
      CHECK (
        (operation = 'CREATE' AND actor_type = 'HUMAN'
          AND actor_client_id IS NULL
          AND trigger_access_token_id IS NULL AND trigger_refresh_token_id IS NULL
          AND before_status IS NULL AND after_status = 'ACTIVE'
          AND reason_code = 'HUMAN_CONSENT_APPROVED')
        OR
        (operation = 'REVOKE_SESSION' AND actor_type = 'SYSTEM'
          AND actor_client_id IS NULL
          AND trigger_access_token_id IS NULL AND trigger_refresh_token_id IS NULL
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND actor_system_code = 'HUMAN_SESSION_TEARDOWN'
          AND reason_code = 'HUMAN_SESSION_TEARDOWN')
        OR
        (operation = 'REVOKE_REFRESH_FAMILY' AND actor_type = 'SYSTEM'
          AND actor_client_id IS NULL
          AND trigger_access_token_id IS NULL AND trigger_refresh_token_id IS NULL
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND actor_system_code = 'OAUTH_REFRESH_SECURITY'
          AND reason_code IN ('REFRESH_REUSE_DETECTED','REFRESH_ROTATION_CONFLICT'))
        OR
        (operation = 'REVOKE_CLIENT' AND actor_type = 'OAUTH_CLIENT'
          AND actor_client_id = client_id
          AND actor_system_code IS NULL AND actor_node_id IS NULL
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND reason_code = 'RFC7009_CLIENT_REQUESTED_REVOCATION'
          AND ((trigger_access_token_id IS NOT NULL AND trigger_refresh_token_id IS NULL)
            OR (trigger_access_token_id IS NULL AND trigger_refresh_token_id IS NOT NULL)))
      );

CREATE INDEX ix_fw_auth_oauth_grant_audit_actor_client_time
    ON fw_auth_oauth_grant_audit_event(actor_client_id, occurred_at DESC)
    WHERE actor_client_id IS NOT NULL;
