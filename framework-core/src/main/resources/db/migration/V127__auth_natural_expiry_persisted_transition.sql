-- ADR-0169: persist ACTIVE → EXPIRED for HUMAN session / refresh token; audit EXPIRE;
-- OAuth grant already allows EXPIRED status — extend grant audit for natural EXPIRE.

ALTER TABLE fw_auth_human_session
    DROP CONSTRAINT ck_fw_auth_human_session_status;
ALTER TABLE fw_auth_human_session
    ADD CONSTRAINT ck_fw_auth_human_session_status
        CHECK (status IN ('ACTIVE', 'REVOKED', 'EXPIRED'));

ALTER TABLE fw_auth_human_refresh_token
    DROP CONSTRAINT ck_fw_auth_human_refresh_token_status;
ALTER TABLE fw_auth_human_refresh_token
    ADD CONSTRAINT ck_fw_auth_human_refresh_token_status
        CHECK (status IN ('ACTIVE', 'ROTATED', 'REVOKED', 'EXPIRED'));

ALTER TABLE fw_auth_human_session_audit_event
    DROP CONSTRAINT ck_fw_auth_human_session_audit_actor,
    DROP CONSTRAINT ck_fw_auth_human_session_audit_operation;

ALTER TABLE fw_auth_human_session_audit_event
    ADD CONSTRAINT ck_fw_auth_human_session_audit_actor
    CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL
            AND actor_node_id = human_node_id AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL
            AND actor_system_code IN (
                'HUMAN_REFRESH_SECURITY',
                'HUMAN_CREDENTIAL_LIFECYCLE',
                'AUTH_NATURAL_EXPIRY'))
    ),
    ADD CONSTRAINT ck_fw_auth_human_session_audit_operation
    CHECK (
        (operation = 'CREATE' AND actor_type = 'HUMAN'
            AND before_status IS NULL AND after_status = 'ACTIVE'
            AND reason_code = 'LOGIN_SUCCEEDED')
        OR
        (operation = 'REVOKE' AND actor_type = 'HUMAN'
            AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
            AND reason_code IN ('USER_LOGOUT', 'SESSION_REPLACED'))
        OR
        (operation = 'REVOKE' AND actor_type = 'SYSTEM'
            AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
            AND (
                (actor_system_code = 'HUMAN_REFRESH_SECURITY'
                    AND reason_code IN ('REFRESH_REUSE_DETECTED', 'REFRESH_ROTATION_CONFLICT'))
                OR
                (actor_system_code = 'HUMAN_CREDENTIAL_LIFECYCLE'
                    AND reason_code = 'PASSWORD_CHANGED')
            ))
        OR
        (operation = 'EXPIRE' AND actor_type = 'SYSTEM'
            AND actor_system_code = 'AUTH_NATURAL_EXPIRY'
            AND before_status = 'ACTIVE' AND after_status = 'EXPIRED'
            AND reason_code = 'SESSION_EXPIRED')
    );

ALTER TABLE fw_auth_human_refresh_token_audit_event
    DROP CONSTRAINT ck_fw_auth_human_refresh_token_audit_actor,
    DROP CONSTRAINT ck_fw_auth_human_refresh_token_audit_operation;

ALTER TABLE fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT ck_fw_auth_human_refresh_token_audit_actor
    CHECK (
        (actor_type = 'HUMAN' AND actor_node_id IS NOT NULL
            AND actor_node_id = human_node_id AND actor_system_code IS NULL)
        OR
        (actor_type = 'SYSTEM' AND actor_node_id IS NULL
            AND actor_system_code IN (
                'HUMAN_REFRESH_SECURITY',
                'HUMAN_CREDENTIAL_LIFECYCLE',
                'AUTH_NATURAL_EXPIRY'))
    ),
    ADD CONSTRAINT ck_fw_auth_human_refresh_token_audit_operation
    CHECK (
        (operation = 'ISSUE' AND actor_type = 'HUMAN'
            AND related_token_id IS NULL
            AND before_status IS NULL AND after_status = 'ACTIVE'
            AND reason_code = 'SESSION_CREATED')
        OR
        (operation = 'ROTATE' AND actor_type = 'HUMAN'
            AND related_token_id IS NOT NULL
            AND before_status = 'ACTIVE' AND after_status = 'ROTATED'
            AND reason_code = 'REFRESH_TOKEN_ROTATED')
        OR
        (operation = 'REVOKE' AND actor_type = 'HUMAN'
            AND related_token_id IS NULL
            AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
            AND reason_code IN ('USER_LOGOUT', 'SESSION_REPLACED'))
        OR
        (operation = 'REVOKE' AND actor_type = 'SYSTEM'
            AND related_token_id IS NULL
            AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
            AND (
                (actor_system_code = 'HUMAN_REFRESH_SECURITY'
                    AND reason_code IN ('REFRESH_REUSE_DETECTED', 'REFRESH_ROTATION_CONFLICT'))
                OR
                (actor_system_code = 'HUMAN_CREDENTIAL_LIFECYCLE'
                    AND reason_code = 'PASSWORD_CHANGED')
            ))
        OR
        (operation = 'EXPIRE' AND actor_type = 'SYSTEM'
            AND actor_system_code = 'AUTH_NATURAL_EXPIRY'
            AND related_token_id IS NULL
            AND before_status = 'ACTIVE' AND after_status = 'EXPIRED'
            AND reason_code = 'REFRESH_TOKEN_EXPIRED')
    );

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
          AND reason_code IN ('REFRESH_REUSE_DETECTED', 'REFRESH_ROTATION_CONFLICT'))
        OR
        (operation = 'REVOKE_CLIENT' AND actor_type = 'OAUTH_CLIENT'
          AND actor_client_id = client_id
          AND actor_system_code IS NULL AND actor_node_id IS NULL
          AND ((trigger_access_token_id IS NOT NULL AND trigger_refresh_token_id IS NULL)
            OR (trigger_access_token_id IS NULL AND trigger_refresh_token_id IS NOT NULL))
          AND before_status = 'ACTIVE' AND after_status = 'REVOKED'
          AND reason_code = 'RFC7009_CLIENT_REQUESTED_REVOCATION')
        OR
        (operation = 'EXPIRE' AND actor_type = 'SYSTEM'
          AND actor_client_id IS NULL
          AND trigger_access_token_id IS NULL AND trigger_refresh_token_id IS NULL
          AND actor_system_code = 'AUTH_NATURAL_EXPIRY'
          AND before_status = 'ACTIVE' AND after_status = 'EXPIRED'
          AND reason_code = 'GRANT_EXPIRED')
      );
