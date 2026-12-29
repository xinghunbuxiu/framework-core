-- Authentication-owned initial schema. No credentials or user data are bundled.
CREATE TABLE public.fw_auth_client_credential (
    id uuid NOT NULL,
    client_id character varying(80) NOT NULL,
    secret_hash character(64) NOT NULL,
    instance_node_id uuid NOT NULL,
    identity_node_id uuid NOT NULL,
    app_node_id uuid NOT NULL,
    app_revision bigint NOT NULL,
    instance_revision bigint NOT NULL,
    identity_revision bigint NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    expires_at timestamp with time zone,
    revoked_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_client_credential_identity_distinct CHECK ((instance_node_id <> identity_node_id)),
    CONSTRAINT ck_fw_auth_client_credential_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_auth_client_credential_revoked_at CHECK ((((status)::text = 'REVOKED'::text) = (revoked_at IS NOT NULL))),
    CONSTRAINT ck_fw_auth_client_credential_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_gate_delegated_human_assertion (
    id uuid NOT NULL,
    jti character varying(64) NOT NULL,
    assertion_hash character(64) NOT NULL,
    audience_uri character varying(2048) NOT NULL,
    service_client_id character varying(96) NOT NULL,
    service_node_id uuid NOT NULL,
    oauth_access_token_id uuid NOT NULL,
    grant_id uuid NOT NULL,
    oauth_client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    human_credential_id uuid NOT NULL,
    correlation_id uuid,
    issued_at timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_gate_delegated_assertion_expiry CHECK ((expires_at > issued_at)),
    CONSTRAINT ck_fw_auth_gate_delegated_assertion_ttl CHECK ((expires_at <= (issued_at + '00:01:00'::interval)))
);
CREATE TABLE public.fw_auth_human_credential (
    id uuid NOT NULL,
    human_identity_node_id uuid NOT NULL,
    credential_type character varying(24) NOT NULL,
    identifier character varying(254) NOT NULL,
    normalized_identifier character varying(254) NOT NULL,
    password_hash character varying(512) NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    failed_attempts integer DEFAULT 0 NOT NULL,
    locked_until timestamp with time zone,
    last_authenticated_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_credential_failed_attempts CHECK ((failed_attempts >= 0)),
    CONSTRAINT ck_fw_auth_human_credential_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_auth_human_credential_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_human_credential_type CHECK (((credential_type)::text = 'PASSWORD'::text))
);
CREATE TABLE public.fw_auth_human_credential_audit_event (
    id uuid NOT NULL,
    credential_id uuid NOT NULL,
    human_node_id uuid NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_node_id uuid,
    actor_system_code character varying(64),
    operation character varying(16) NOT NULL,
    before_status character varying(24),
    after_status character varying(24) NOT NULL,
    before_failed_attempts integer,
    after_failed_attempts integer NOT NULL,
    before_locked_until timestamp with time zone,
    after_locked_until timestamp with time zone,
    reason_code character varying(64) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_credential_audit_actor CHECK (((((actor_type)::text = 'SYSTEM'::text) AND (actor_node_id IS NULL) AND ((actor_system_code)::text = ANY ((ARRAY['HUMAN_IDENTITY_PROVISIONING'::character varying, 'HUMAN_AUTHENTICATION_POLICY'::character varying])::text[]))) OR (((actor_type)::text = 'HUMAN'::text) AND (actor_node_id = human_node_id) AND (actor_system_code IS NULL)))),
    CONSTRAINT ck_fw_auth_human_credential_audit_operation CHECK (((((operation)::text = 'CREATE'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND ((actor_system_code)::text = 'HUMAN_IDENTITY_PROVISIONING'::text) AND (before_status IS NULL) AND ((after_status)::text = 'ACTIVE'::text) AND (before_failed_attempts IS NULL) AND (after_failed_attempts = 0) AND (before_locked_until IS NULL) AND (after_locked_until IS NULL) AND ((reason_code)::text = 'IDENTITY_PROVISIONED'::text)) OR (((operation)::text = 'LOCK'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND ((actor_system_code)::text = 'HUMAN_AUTHENTICATION_POLICY'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'ACTIVE'::text) AND (before_failed_attempts IS NOT NULL) AND (after_failed_attempts >= 10) AND ((before_locked_until IS NULL) OR (before_locked_until <= occurred_at)) AND (after_locked_until > occurred_at) AND ((reason_code)::text = 'FAILED_ATTEMPTS_THRESHOLD_REACHED'::text)) OR (((operation)::text = 'UNLOCK'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND ((actor_system_code)::text = 'HUMAN_AUTHENTICATION_POLICY'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'ACTIVE'::text) AND (before_failed_attempts >= 10) AND (after_failed_attempts = 0) AND (before_locked_until IS NOT NULL) AND (before_locked_until <= occurred_at) AND (after_locked_until IS NULL) AND ((reason_code)::text = 'SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY'::text)) OR (((operation)::text = 'CHANGE_PASSWORD'::text) AND ((actor_type)::text = 'HUMAN'::text) AND (actor_node_id = human_node_id) AND (actor_system_code IS NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'ACTIVE'::text) AND (before_failed_attempts IS NOT NULL) AND (after_failed_attempts = 0) AND ((before_locked_until IS NULL) OR (before_locked_until <= occurred_at)) AND (after_locked_until IS NULL) AND ((reason_code)::text = 'PASSWORD_CHANGED'::text))))
);
CREATE TABLE public.fw_auth_human_login_captcha (
    id uuid NOT NULL,
    answer_hash character(64) NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_login_captcha_answer_hash CHECK ((answer_hash ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_fw_auth_human_login_captcha_attempts CHECK ((attempts >= 0))
);
CREATE TABLE public.fw_auth_human_refresh_token (
    id uuid NOT NULL,
    session_id uuid NOT NULL,
    token_hash character(64) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    replaced_by_id uuid,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_refresh_token_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'ROTATED'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_human_refresh_token_audit_event (
    id uuid NOT NULL,
    token_id uuid NOT NULL,
    related_token_id uuid,
    session_id uuid NOT NULL,
    human_node_id uuid NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_node_id uuid,
    actor_system_code character varying(64),
    operation character varying(16) NOT NULL,
    before_status character varying(16),
    after_status character varying(16) NOT NULL,
    reason_code character varying(64) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_refresh_token_audit_actor CHECK (((((actor_type)::text = 'HUMAN'::text) AND (actor_node_id IS NOT NULL) AND (actor_node_id = human_node_id) AND (actor_system_code IS NULL)) OR (((actor_type)::text = 'SYSTEM'::text) AND (actor_node_id IS NULL) AND ((actor_system_code)::text = ANY ((ARRAY['HUMAN_REFRESH_SECURITY'::character varying, 'HUMAN_CREDENTIAL_LIFECYCLE'::character varying, 'AUTH_NATURAL_EXPIRY'::character varying])::text[]))))),
    CONSTRAINT ck_fw_auth_human_refresh_token_audit_operation CHECK (((((operation)::text = 'ISSUE'::text) AND ((actor_type)::text = 'HUMAN'::text) AND (related_token_id IS NULL) AND (before_status IS NULL) AND ((after_status)::text = 'ACTIVE'::text) AND ((reason_code)::text = 'SESSION_CREATED'::text)) OR (((operation)::text = 'ROTATE'::text) AND ((actor_type)::text = 'HUMAN'::text) AND (related_token_id IS NOT NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'ROTATED'::text) AND ((reason_code)::text = 'REFRESH_TOKEN_ROTATED'::text)) OR (((operation)::text = 'REVOKE'::text) AND ((actor_type)::text = 'HUMAN'::text) AND (related_token_id IS NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((reason_code)::text = ANY ((ARRAY['USER_LOGOUT'::character varying, 'SESSION_REPLACED'::character varying])::text[]))) OR (((operation)::text = 'REVOKE'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND (related_token_id IS NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((((actor_system_code)::text = 'HUMAN_REFRESH_SECURITY'::text) AND ((reason_code)::text = ANY ((ARRAY['REFRESH_REUSE_DETECTED'::character varying, 'REFRESH_ROTATION_CONFLICT'::character varying])::text[]))) OR (((actor_system_code)::text = 'HUMAN_CREDENTIAL_LIFECYCLE'::text) AND ((reason_code)::text = 'PASSWORD_CHANGED'::text)))) OR (((operation)::text = 'EXPIRE'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND ((actor_system_code)::text = 'AUTH_NATURAL_EXPIRY'::text) AND (related_token_id IS NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'EXPIRED'::text) AND ((reason_code)::text = 'REFRESH_TOKEN_EXPIRED'::text))))
);
CREATE TABLE public.fw_auth_human_session (
    id uuid NOT NULL,
    human_identity_node_id uuid NOT NULL,
    human_credential_id uuid NOT NULL,
    identity_revision bigint NOT NULL,
    credential_revision bigint NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_session_revisions CHECK (((identity_revision > 0) AND (credential_revision > 0))),
    CONSTRAINT ck_fw_auth_human_session_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_human_session_audit_event (
    id uuid NOT NULL,
    session_id uuid NOT NULL,
    human_node_id uuid NOT NULL,
    credential_id uuid NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_node_id uuid,
    actor_system_code character varying(64),
    operation character varying(16) NOT NULL,
    before_status character varying(16),
    after_status character varying(16) NOT NULL,
    reason_code character varying(64) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_human_session_audit_actor CHECK (((((actor_type)::text = 'HUMAN'::text) AND (actor_node_id IS NOT NULL) AND (actor_node_id = human_node_id) AND (actor_system_code IS NULL)) OR (((actor_type)::text = 'SYSTEM'::text) AND (actor_node_id IS NULL) AND ((actor_system_code)::text = ANY ((ARRAY['HUMAN_REFRESH_SECURITY'::character varying, 'HUMAN_CREDENTIAL_LIFECYCLE'::character varying, 'AUTH_NATURAL_EXPIRY'::character varying])::text[]))))),
    CONSTRAINT ck_fw_auth_human_session_audit_operation CHECK (((((operation)::text = 'CREATE'::text) AND ((actor_type)::text = 'HUMAN'::text) AND (before_status IS NULL) AND ((after_status)::text = 'ACTIVE'::text) AND ((reason_code)::text = 'LOGIN_SUCCEEDED'::text)) OR (((operation)::text = 'REVOKE'::text) AND ((actor_type)::text = 'HUMAN'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((reason_code)::text = ANY ((ARRAY['USER_LOGOUT'::character varying, 'SESSION_REPLACED'::character varying])::text[]))) OR (((operation)::text = 'REVOKE'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((((actor_system_code)::text = 'HUMAN_REFRESH_SECURITY'::text) AND ((reason_code)::text = ANY ((ARRAY['REFRESH_REUSE_DETECTED'::character varying, 'REFRESH_ROTATION_CONFLICT'::character varying])::text[]))) OR (((actor_system_code)::text = 'HUMAN_CREDENTIAL_LIFECYCLE'::text) AND ((reason_code)::text = 'PASSWORD_CHANGED'::text)))) OR (((operation)::text = 'EXPIRE'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND ((actor_system_code)::text = 'AUTH_NATURAL_EXPIRY'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'EXPIRED'::text) AND ((reason_code)::text = 'SESSION_EXPIRED'::text))))
);
CREATE TABLE public.fw_auth_oauth_access_token (
    id uuid NOT NULL,
    token_hash character(64) NOT NULL,
    grant_id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    resource_uri character varying(2048) NOT NULL,
    scopes jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT ck_fw_auth_oauth_access_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_fw_auth_oauth_access_scopes_array CHECK ((jsonb_typeof(scopes) = 'array'::text))
);
CREATE TABLE public.fw_auth_oauth_authorization_code (
    id uuid NOT NULL,
    code_hash character(64) NOT NULL,
    grant_id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    redirect_uri character varying(2048) NOT NULL,
    code_challenge character varying(128) NOT NULL,
    code_challenge_method character varying(8) NOT NULL,
    resource_uri character varying(2048) NOT NULL,
    scopes jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    CONSTRAINT ck_fw_auth_oauth_code_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_fw_auth_oauth_code_pkce CHECK (((code_challenge_method)::text = 'S256'::text)),
    CONSTRAINT ck_fw_auth_oauth_code_scopes_array CHECK ((jsonb_typeof(scopes) = 'array'::text))
);
CREATE TABLE public.fw_auth_oauth_client (
    id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    client_secret_hash character(64),
    client_name character varying(200) NOT NULL,
    client_type character varying(16) NOT NULL,
    token_endpoint_auth_method character varying(32) NOT NULL,
    redirect_uris jsonb NOT NULL,
    grant_types jsonb NOT NULL,
    response_types jsonb NOT NULL,
    allowed_scopes jsonb NOT NULL,
    allowed_resources jsonb NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_by_node_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    revoked_at timestamp with time zone,
    registration_source character varying(16) DEFAULT 'ADMIN'::character varying NOT NULL,
    CONSTRAINT ck_fw_auth_oauth_client_auth_method CHECK (((token_endpoint_auth_method)::text = ANY ((ARRAY['none'::character varying, 'client_secret_basic'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_oauth_client_grants_array CHECK ((jsonb_typeof(grant_types) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_client_redirects_array CHECK ((jsonb_typeof(redirect_uris) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_client_registration_source CHECK (((registration_source)::text = ANY ((ARRAY['ADMIN'::character varying, 'DYNAMIC'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_oauth_client_resources_array CHECK ((jsonb_typeof(allowed_resources) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_client_responses_array CHECK ((jsonb_typeof(response_types) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_client_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_auth_oauth_client_revoked_at CHECK ((((status)::text = 'REVOKED'::text) = (revoked_at IS NOT NULL))),
    CONSTRAINT ck_fw_auth_oauth_client_scopes_array CHECK ((jsonb_typeof(allowed_scopes) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_client_secret CHECK (((((client_type)::text = 'PUBLIC'::text) AND (client_secret_hash IS NULL) AND ((token_endpoint_auth_method)::text = 'none'::text)) OR (((client_type)::text = 'CONFIDENTIAL'::text) AND (client_secret_hash IS NOT NULL) AND ((token_endpoint_auth_method)::text = 'client_secret_basic'::text)))),
    CONSTRAINT ck_fw_auth_oauth_client_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_oauth_client_type CHECK (((client_type)::text = ANY ((ARRAY['PUBLIC'::character varying, 'CONFIDENTIAL'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_oauth_client_audit_event (
    id uuid NOT NULL,
    client_record_id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_node_id uuid NOT NULL,
    operation character varying(24) NOT NULL,
    before_status character varying(16),
    after_status character varying(16) NOT NULL,
    before_revision bigint,
    after_revision bigint NOT NULL,
    reason_code character varying(64) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_oauth_client_audit_actor CHECK (((actor_type)::text = ANY ((ARRAY['HUMAN'::character varying, 'SYSTEM'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_oauth_client_audit_create_actor CHECK ((((operation)::text <> 'CREATE'::text) OR (((reason_code)::text = 'ADMIN_CREATED'::text) AND ((actor_type)::text = 'HUMAN'::text)) OR (((reason_code)::text = 'DYNAMIC_REGISTERED'::text) AND ((actor_type)::text = 'SYSTEM'::text)))),
    CONSTRAINT ck_fw_auth_oauth_client_audit_operation CHECK (((operation)::text = ANY ((ARRAY['CREATE'::character varying, 'ROTATE_SECRET'::character varying, 'REVOKE'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_oauth_client_audit_reason CHECK (((((operation)::text = 'CREATE'::text) AND ((reason_code)::text = ANY ((ARRAY['ADMIN_CREATED'::character varying, 'DYNAMIC_REGISTERED'::character varying])::text[]))) OR (((operation)::text = 'ROTATE_SECRET'::text) AND ((reason_code)::text = 'ADMIN_ROTATED_SECRET'::text)) OR (((operation)::text = 'REVOKE'::text) AND ((reason_code)::text = 'ADMIN_REVOKED'::text)))),
    CONSTRAINT ck_fw_auth_oauth_client_audit_revision CHECK (((((operation)::text = 'CREATE'::text) AND (before_status IS NULL) AND ((after_status)::text = 'ACTIVE'::text) AND (before_revision IS NULL) AND (after_revision = 1)) OR (((operation)::text = 'ROTATE_SECRET'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'ACTIVE'::text) AND (before_revision > 0) AND (after_revision = (before_revision + 1))) OR (((operation)::text = 'REVOKE'::text) AND ((before_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[])) AND ((after_status)::text = 'REVOKED'::text) AND (before_revision > 0) AND (after_revision = (before_revision + 1))))),
    CONSTRAINT ck_fw_auth_oauth_client_audit_status CHECK ((((before_status IS NULL) OR ((before_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying])::text[]))) AND ((after_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying])::text[]))))
);
CREATE TABLE public.fw_auth_oauth_code_exchange_audit_event (
    id uuid NOT NULL,
    authorization_code_id uuid,
    grant_id uuid,
    client_id character varying(96),
    outcome character varying(16) NOT NULL,
    reason_code character varying(64) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_code_grant CHECK (((authorization_code_id IS NULL) = (grant_id IS NULL))),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_outcome CHECK (((outcome)::text = ANY ((ARRAY['SUCCEEDED'::character varying, 'REJECTED'::character varying, 'REPLAYED'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_reason CHECK (((length((reason_code)::text) >= 1) AND (length((reason_code)::text) <= 64))),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_replay CHECK ((((outcome)::text <> 'REPLAYED'::text) OR ((reason_code)::text = 'CODE_REPLAYED'::text))),
    CONSTRAINT ck_fw_auth_oauth_code_exchange_audit_success CHECK ((((outcome)::text <> 'SUCCEEDED'::text) OR ((authorization_code_id IS NOT NULL) AND (grant_id IS NOT NULL) AND ((reason_code)::text = 'CODE_EXCHANGED'::text))))
);
CREATE TABLE public.fw_auth_oauth_dynamic_registration_attempt (
    id uuid NOT NULL,
    outcome character varying(16) NOT NULL,
    client_record_id uuid,
    reason_code character varying(64),
    correlation_id uuid,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    completed_at timestamp with time zone,
    CONSTRAINT ck_fw_auth_oauth_dynamic_registration_completion CHECK (((((outcome)::text = 'PENDING'::text) AND (client_record_id IS NULL) AND (reason_code IS NULL) AND (completed_at IS NULL)) OR (((outcome)::text = 'REGISTERED'::text) AND (client_record_id IS NOT NULL) AND ((reason_code)::text = 'DYNAMIC_REGISTERED'::text) AND (completed_at IS NOT NULL)) OR (((outcome)::text = 'REJECTED'::text) AND (client_record_id IS NULL) AND (reason_code IS NOT NULL) AND (completed_at IS NOT NULL)))),
    CONSTRAINT ck_fw_auth_oauth_dynamic_registration_outcome CHECK (((outcome)::text = ANY ((ARRAY['PENDING'::character varying, 'REGISTERED'::character varying, 'REJECTED'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_oauth_grant (
    id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    resource_uri character varying(2048) NOT NULL,
    scopes jsonb NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT ck_fw_auth_oauth_grant_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_fw_auth_oauth_grant_revoked_at CHECK ((((status)::text = 'REVOKED'::text) = (revoked_at IS NOT NULL))),
    CONSTRAINT ck_fw_auth_oauth_grant_scopes_array CHECK ((jsonb_typeof(scopes) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_grant_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_oauth_grant_audit_event (
    id uuid NOT NULL,
    grant_id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_node_id uuid,
    actor_system_code character varying(64),
    operation character varying(32) NOT NULL,
    before_status character varying(16),
    after_status character varying(16) NOT NULL,
    reason_code character varying(64) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    actor_client_id character varying(96),
    trigger_access_token_id uuid,
    trigger_refresh_token_id uuid,
    CONSTRAINT ck_fw_auth_oauth_grant_audit_actor CHECK (((((actor_type)::text = 'HUMAN'::text) AND (actor_node_id IS NOT NULL) AND (actor_system_code IS NULL) AND (actor_client_id IS NULL)) OR (((actor_type)::text = 'SYSTEM'::text) AND (actor_node_id IS NULL) AND (actor_system_code IS NOT NULL) AND (actor_client_id IS NULL)) OR (((actor_type)::text = 'OAUTH_CLIENT'::text) AND (actor_node_id IS NULL) AND (actor_system_code IS NULL) AND (actor_client_id IS NOT NULL) AND ((actor_client_id)::text = (client_id)::text)))),
    CONSTRAINT ck_fw_auth_oauth_grant_audit_operation CHECK (((((operation)::text = 'CREATE'::text) AND ((actor_type)::text = 'HUMAN'::text) AND (actor_client_id IS NULL) AND (trigger_access_token_id IS NULL) AND (trigger_refresh_token_id IS NULL) AND (before_status IS NULL) AND ((after_status)::text = 'ACTIVE'::text) AND ((reason_code)::text = 'HUMAN_CONSENT_APPROVED'::text)) OR (((operation)::text = 'REVOKE_SESSION'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND (actor_client_id IS NULL) AND (trigger_access_token_id IS NULL) AND (trigger_refresh_token_id IS NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((actor_system_code)::text = 'HUMAN_SESSION_TEARDOWN'::text) AND ((reason_code)::text = 'HUMAN_SESSION_TEARDOWN'::text)) OR (((operation)::text = 'REVOKE_REFRESH_FAMILY'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND (actor_client_id IS NULL) AND (trigger_access_token_id IS NULL) AND (trigger_refresh_token_id IS NULL) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((actor_system_code)::text = 'OAUTH_REFRESH_SECURITY'::text) AND ((reason_code)::text = ANY ((ARRAY['REFRESH_REUSE_DETECTED'::character varying, 'REFRESH_ROTATION_CONFLICT'::character varying])::text[]))) OR (((operation)::text = 'REVOKE_CLIENT'::text) AND ((actor_type)::text = 'OAUTH_CLIENT'::text) AND ((actor_client_id)::text = (client_id)::text) AND (actor_system_code IS NULL) AND (actor_node_id IS NULL) AND (((trigger_access_token_id IS NOT NULL) AND (trigger_refresh_token_id IS NULL)) OR ((trigger_access_token_id IS NULL) AND (trigger_refresh_token_id IS NOT NULL))) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text) AND ((reason_code)::text = 'RFC7009_CLIENT_REQUESTED_REVOCATION'::text)) OR (((operation)::text = 'EXPIRE'::text) AND ((actor_type)::text = 'SYSTEM'::text) AND (actor_client_id IS NULL) AND (trigger_access_token_id IS NULL) AND (trigger_refresh_token_id IS NULL) AND ((actor_system_code)::text = 'AUTH_NATURAL_EXPIRY'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'EXPIRED'::text) AND ((reason_code)::text = 'GRANT_EXPIRED'::text))))
);
CREATE TABLE public.fw_auth_oauth_pending_authorization (
    id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    redirect_uri character varying(2048) NOT NULL,
    resource_uri character varying(2048) NOT NULL,
    scopes jsonb NOT NULL,
    code_challenge character varying(128) NOT NULL,
    code_challenge_method character varying(8) NOT NULL,
    state_value character varying(512) NOT NULL,
    csrf_token_hash character(64) NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    decided_at timestamp with time zone,
    CONSTRAINT ck_fw_auth_oauth_pending_decision CHECK ((((status)::text = 'PENDING'::text) = (decided_at IS NULL))),
    CONSTRAINT ck_fw_auth_oauth_pending_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_fw_auth_oauth_pending_pkce CHECK (((code_challenge_method)::text = 'S256'::text)),
    CONSTRAINT ck_fw_auth_oauth_pending_scopes CHECK ((jsonb_typeof(scopes) = 'array'::text)),
    CONSTRAINT ck_fw_auth_oauth_pending_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'DENIED'::character varying, 'EXPIRED'::character varying])::text[])))
);
CREATE TABLE public.fw_auth_oauth_refresh_token (
    id uuid NOT NULL,
    token_hash character(64) NOT NULL,
    family_id uuid NOT NULL,
    grant_id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone,
    revoked_at timestamp with time zone,
    replaced_by_id uuid,
    CONSTRAINT ck_fw_auth_oauth_refresh_expiry CHECK ((expires_at > created_at)),
    CONSTRAINT ck_fw_auth_oauth_refresh_replacement CHECK (((replaced_by_id IS NULL) OR (consumed_at IS NOT NULL)))
);
CREATE TABLE public.fw_auth_oauth_refresh_token_audit_event (
    id uuid NOT NULL,
    refresh_token_id uuid NOT NULL,
    previous_refresh_token_id uuid,
    grant_id uuid NOT NULL,
    client_id character varying(96) NOT NULL,
    human_node_id uuid NOT NULL,
    human_session_id uuid NOT NULL,
    operation character varying(16) NOT NULL,
    reason_code character varying(48) NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_oauth_refresh_token_audit_operation CHECK (((((operation)::text = 'ISSUE'::text) AND (previous_refresh_token_id IS NULL) AND ((reason_code)::text = 'AUTHORIZATION_CODE_EXCHANGE'::text)) OR (((operation)::text = 'ROTATE'::text) AND (previous_refresh_token_id IS NOT NULL) AND (previous_refresh_token_id <> refresh_token_id) AND ((reason_code)::text = 'REFRESH_TOKEN_ROTATION'::text))))
);
CREATE TABLE public.fw_auth_service_credential_audit_event (
    id uuid NOT NULL,
    credential_id uuid NOT NULL,
    related_credential_id uuid,
    actor_type character varying(16) NOT NULL,
    actor_node_id uuid,
    actor_system_code character varying(64),
    operation character varying(24) NOT NULL,
    before_status character varying(24),
    after_status character varying(24) NOT NULL,
    reason_code character varying(64) NOT NULL,
    app_node_id uuid NOT NULL,
    instance_node_id uuid NOT NULL,
    identity_node_id uuid NOT NULL,
    correlation_id uuid,
    occurred_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_auth_service_credential_audit_actor CHECK (((((actor_type)::text = 'HUMAN'::text) AND (actor_node_id IS NOT NULL) AND (actor_system_code IS NULL)) OR (((actor_type)::text = 'SYSTEM'::text) AND (actor_node_id IS NULL) AND (actor_system_code IS NOT NULL)))),
    CONSTRAINT ck_fw_auth_service_credential_audit_after_status CHECK (((after_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_service_credential_audit_before_status CHECK (((before_status IS NULL) OR ((before_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))),
    CONSTRAINT ck_fw_auth_service_credential_audit_operation CHECK (((operation)::text = ANY ((ARRAY['CREATE'::character varying, 'ROTATE'::character varying, 'SUSPEND'::character varying, 'RESUME'::character varying, 'REVOKE'::character varying, 'EXPIRE'::character varying])::text[]))),
    CONSTRAINT ck_fw_auth_service_credential_audit_reason CHECK (((length((reason_code)::text) >= 1) AND (length((reason_code)::text) <= 64))),
    CONSTRAINT ck_fw_auth_service_credential_audit_related CHECK ((((operation)::text = 'ROTATE'::text) = (related_credential_id IS NOT NULL))),
    CONSTRAINT ck_fw_auth_service_credential_audit_transition CHECK (((((operation)::text = 'CREATE'::text) AND (before_status IS NULL) AND ((after_status)::text = 'ACTIVE'::text)) OR (((operation)::text = 'ROTATE'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'REVOKED'::text)) OR (((operation)::text = 'SUSPEND'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'SUSPENDED'::text)) OR (((operation)::text = 'RESUME'::text) AND ((before_status)::text = 'SUSPENDED'::text) AND ((after_status)::text = 'ACTIVE'::text)) OR (((operation)::text = 'REVOKE'::text) AND ((before_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[])) AND ((after_status)::text = 'REVOKED'::text)) OR (((operation)::text = 'EXPIRE'::text) AND ((before_status)::text = 'ACTIVE'::text) AND ((after_status)::text = 'EXPIRED'::text))))
);
ALTER TABLE ONLY public.fw_auth_client_credential
    ADD CONSTRAINT fw_auth_client_credential_client_id_key UNIQUE (client_id);
ALTER TABLE ONLY public.fw_auth_client_credential
    ADD CONSTRAINT fw_auth_client_credential_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_assertion_hash_key UNIQUE (assertion_hash);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_jti_key UNIQUE (jti);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_credential
    ADD CONSTRAINT fw_auth_human_credential_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_login_captcha
    ADD CONSTRAINT fw_auth_human_login_captcha_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token
    ADD CONSTRAINT fw_auth_human_refresh_token_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token
    ADD CONSTRAINT fw_auth_human_refresh_token_token_hash_key UNIQUE (token_hash);
ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_human_session
    ADD CONSTRAINT fw_auth_human_session_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_token_hash_key UNIQUE (token_hash);
ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_code_hash_key UNIQUE (code_hash);
ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_client_audit_event
    ADD CONSTRAINT fw_auth_oauth_client_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_client
    ADD CONSTRAINT fw_auth_oauth_client_client_id_key UNIQUE (client_id);
ALTER TABLE ONLY public.fw_auth_oauth_client
    ADD CONSTRAINT fw_auth_oauth_client_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_code_exchange_audit_event
    ADD CONSTRAINT fw_auth_oauth_code_exchange_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_dynamic_registration_attempt
    ADD CONSTRAINT fw_auth_oauth_dynamic_registration_attempt_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT fw_auth_oauth_grant_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_pending_authorization
    ADD CONSTRAINT fw_auth_oauth_pending_authorization_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_token_hash_key UNIQUE (token_hash);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_client_resource UNIQUE (id, client_id, resource_uri);
ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_identity UNIQUE (id, client_id, human_node_id, human_session_id);
ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_identity_resource UNIQUE (id, client_id, human_node_id, human_session_id, resource_uri);
CREATE INDEX ix_fw_auth_client_credential_expiry ON public.fw_auth_client_credential USING btree (expires_at) WHERE (((status)::text = 'ACTIVE'::text) AND (expires_at IS NOT NULL));
CREATE INDEX ix_fw_auth_client_credential_identity_status ON public.fw_auth_client_credential USING btree (identity_node_id, status);
CREATE INDEX ix_fw_auth_gate_delegated_assertion_expiry ON public.fw_auth_gate_delegated_human_assertion USING btree (expires_at) WHERE (consumed_at IS NULL);
CREATE INDEX ix_fw_auth_gate_delegated_assertion_human ON public.fw_auth_gate_delegated_human_assertion USING btree (human_node_id, human_session_id, issued_at DESC);
CREATE INDEX ix_fw_auth_gate_delegated_assertion_oauth ON public.fw_auth_gate_delegated_human_assertion USING btree (oauth_access_token_id, grant_id);
CREATE INDEX ix_fw_auth_gate_delegated_assertion_service ON public.fw_auth_gate_delegated_human_assertion USING btree (service_client_id, service_node_id, issued_at DESC);
CREATE INDEX ix_fw_auth_human_credential_audit_credential_time ON public.fw_auth_human_credential_audit_event USING btree (credential_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_credential_audit_human_time ON public.fw_auth_human_credential_audit_event USING btree (human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_credential_identity_status ON public.fw_auth_human_credential USING btree (human_identity_node_id, status);
CREATE INDEX ix_fw_auth_human_login_captcha_expiry ON public.fw_auth_human_login_captcha USING btree (expires_at, consumed_at);
CREATE INDEX ix_fw_auth_human_refresh_token_audit_human_time ON public.fw_auth_human_refresh_token_audit_event USING btree (human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_refresh_token_audit_related_token ON public.fw_auth_human_refresh_token_audit_event USING btree (related_token_id) WHERE (related_token_id IS NOT NULL);
CREATE INDEX ix_fw_auth_human_refresh_token_audit_session_time ON public.fw_auth_human_refresh_token_audit_event USING btree (session_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_refresh_token_session ON public.fw_auth_human_refresh_token USING btree (session_id, status);
CREATE INDEX ix_fw_auth_human_session_audit_credential_time ON public.fw_auth_human_session_audit_event USING btree (credential_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_session_audit_human_time ON public.fw_auth_human_session_audit_event USING btree (human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_session_audit_session_time ON public.fw_auth_human_session_audit_event USING btree (session_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_human_session_credential ON public.fw_auth_human_session USING btree (human_credential_id, status);
CREATE INDEX ix_fw_auth_human_session_identity_status ON public.fw_auth_human_session USING btree (human_identity_node_id, status, expires_at);
CREATE INDEX ix_fw_auth_oauth_access_grant ON public.fw_auth_oauth_access_token USING btree (grant_id, expires_at);
CREATE INDEX ix_fw_auth_oauth_access_session ON public.fw_auth_oauth_access_token USING btree (human_session_id, expires_at);
CREATE INDEX ix_fw_auth_oauth_client_audit_actor_time ON public.fw_auth_oauth_client_audit_event USING btree (actor_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_client_audit_client_time ON public.fw_auth_oauth_client_audit_event USING btree (client_record_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_client_audit_public_id_time ON public.fw_auth_oauth_client_audit_event USING btree (client_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_client_creator_source ON public.fw_auth_oauth_client USING btree (created_by_node_id, registration_source, status);
CREATE INDEX ix_fw_auth_oauth_client_status ON public.fw_auth_oauth_client USING btree (status, created_at DESC);
CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_client_time ON public.fw_auth_oauth_code_exchange_audit_event USING btree (client_id, occurred_at DESC) WHERE (client_id IS NOT NULL);
CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_code_time ON public.fw_auth_oauth_code_exchange_audit_event USING btree (authorization_code_id, occurred_at DESC) WHERE (authorization_code_id IS NOT NULL);
CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_grant_time ON public.fw_auth_oauth_code_exchange_audit_event USING btree (grant_id, occurred_at DESC) WHERE (grant_id IS NOT NULL);
CREATE INDEX ix_fw_auth_oauth_code_expiry ON public.fw_auth_oauth_authorization_code USING btree (expires_at);
CREATE INDEX ix_fw_auth_oauth_dynamic_registration_window ON public.fw_auth_oauth_dynamic_registration_attempt USING btree (created_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_actor_client_time ON public.fw_auth_oauth_grant_audit_event USING btree (actor_client_id, occurred_at DESC) WHERE (actor_client_id IS NOT NULL);
CREATE INDEX ix_fw_auth_oauth_grant_audit_client_time ON public.fw_auth_oauth_grant_audit_event USING btree (client_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_grant_time ON public.fw_auth_oauth_grant_audit_event USING btree (grant_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_human_time ON public.fw_auth_oauth_grant_audit_event USING btree (human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_audit_session_time ON public.fw_auth_oauth_grant_audit_event USING btree (human_session_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_client ON public.fw_auth_oauth_grant USING btree (client_id, status, created_at DESC);
CREATE INDEX ix_fw_auth_oauth_grant_subject ON public.fw_auth_oauth_grant USING btree (human_node_id, human_session_id, status);
CREATE INDEX ix_fw_auth_oauth_pending_client ON public.fw_auth_oauth_pending_authorization USING btree (client_id, created_at DESC);
CREATE INDEX ix_fw_auth_oauth_pending_session ON public.fw_auth_oauth_pending_authorization USING btree (human_session_id, status, expires_at);
CREATE INDEX ix_fw_auth_oauth_refresh_family ON public.fw_auth_oauth_refresh_token USING btree (family_id);
CREATE INDEX ix_fw_auth_oauth_refresh_grant ON public.fw_auth_oauth_refresh_token USING btree (grant_id, expires_at);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_client_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (client_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_grant_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (grant_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_human_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (human_node_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_session_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (human_session_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_service_credential_audit_actor_time ON public.fw_auth_service_credential_audit_event USING btree (actor_node_id, occurred_at DESC) WHERE (actor_node_id IS NOT NULL);
CREATE INDEX ix_fw_auth_service_credential_audit_credential_time ON public.fw_auth_service_credential_audit_event USING btree (credential_id, occurred_at DESC);
CREATE INDEX ix_fw_auth_service_credential_audit_time ON public.fw_auth_service_credential_audit_event USING btree (occurred_at DESC);
CREATE UNIQUE INDEX uq_fw_auth_client_credential_active_instance ON public.fw_auth_client_credential USING btree (instance_node_id) WHERE ((status)::text = 'ACTIVE'::text);
CREATE UNIQUE INDEX uq_fw_auth_human_credential_identifier ON public.fw_auth_human_credential USING btree (credential_type, normalized_identifier);
CREATE UNIQUE INDEX uq_fw_auth_human_refresh_token_audit_token_operation ON public.fw_auth_human_refresh_token_audit_event USING btree (token_id, operation);
ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fk_fw_auth_oauth_access_grant_binding FOREIGN KEY (grant_id, client_id, human_node_id, human_session_id, resource_uri) REFERENCES public.fw_auth_oauth_grant(id, client_id, human_node_id, human_session_id, resource_uri);
ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fk_fw_auth_oauth_code_grant_binding FOREIGN KEY (grant_id, client_id, resource_uri) REFERENCES public.fw_auth_oauth_grant(id, client_id, resource_uri);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fk_fw_auth_oauth_refresh_grant_binding FOREIGN KEY (grant_id, client_id, human_node_id, human_session_id) REFERENCES public.fw_auth_oauth_grant(id, client_id, human_node_id, human_session_id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_asserti_oauth_access_token_id_fkey FOREIGN KEY (oauth_access_token_id) REFERENCES public.fw_auth_oauth_access_token(id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_human_credential_id_fkey FOREIGN KEY (human_credential_id) REFERENCES public.fw_auth_human_credential(id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_human_session_id_fkey FOREIGN KEY (human_session_id) REFERENCES public.fw_auth_human_session(id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_oauth_client_id_fkey FOREIGN KEY (oauth_client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_service_node_id_fkey FOREIGN KEY (service_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_credential_id_fkey FOREIGN KEY (credential_id) REFERENCES public.fw_auth_human_credential(id);
ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_related_token_id_fkey FOREIGN KEY (related_token_id) REFERENCES public.fw_auth_human_refresh_token(id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_session_id_fkey FOREIGN KEY (session_id) REFERENCES public.fw_auth_human_session(id);
ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_token_id_fkey FOREIGN KEY (token_id) REFERENCES public.fw_auth_human_refresh_token(id);
ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_credential_id_fkey FOREIGN KEY (credential_id) REFERENCES public.fw_auth_human_credential(id);
ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_session_id_fkey FOREIGN KEY (session_id) REFERENCES public.fw_auth_human_session(id);
ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_oauth_client_audit_event
    ADD CONSTRAINT fw_auth_oauth_client_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_oauth_client_audit_event
    ADD CONSTRAINT fw_auth_oauth_client_audit_event_client_record_id_fkey FOREIGN KEY (client_record_id) REFERENCES public.fw_auth_oauth_client(id);
ALTER TABLE ONLY public.fw_auth_oauth_code_exchange_audit_event
    ADD CONSTRAINT fw_auth_oauth_code_exchange_audit_ev_authorization_code_id_fkey FOREIGN KEY (authorization_code_id) REFERENCES public.fw_auth_oauth_authorization_code(id);
ALTER TABLE ONLY public.fw_auth_oauth_code_exchange_audit_event
    ADD CONSTRAINT fw_auth_oauth_code_exchange_audit_event_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_oauth_dynamic_registration_attempt
    ADD CONSTRAINT fw_auth_oauth_dynamic_registration_attemp_client_record_id_fkey FOREIGN KEY (client_record_id) REFERENCES public.fw_auth_oauth_client(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_actor_client_id_fkey FOREIGN KEY (actor_client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_human_session_id_fkey FOREIGN KEY (human_session_id) REFERENCES public.fw_auth_human_session(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_trigger_access_token_id_fkey FOREIGN KEY (trigger_access_token_id) REFERENCES public.fw_auth_oauth_access_token(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_trigger_refresh_token_id_fkey FOREIGN KEY (trigger_refresh_token_id) REFERENCES public.fw_auth_oauth_refresh_token(id);
ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT fw_auth_oauth_grant_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_pending_authorization
    ADD CONSTRAINT fw_auth_oauth_pending_authorization_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audi_previous_refresh_token_id_fkey FOREIGN KEY (previous_refresh_token_id) REFERENCES public.fw_auth_oauth_refresh_token(id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_human_session_id_fkey FOREIGN KEY (human_session_id) REFERENCES public.fw_auth_human_session(id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_refresh_token_id_fkey FOREIGN KEY (refresh_token_id) REFERENCES public.fw_auth_oauth_refresh_token(id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);
ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_replaced_by_id_fkey FOREIGN KEY (replaced_by_id) REFERENCES public.fw_auth_oauth_refresh_token(id);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_eve_related_credential_id_fkey FOREIGN KEY (related_credential_id) REFERENCES public.fw_auth_client_credential(id);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_app_node_id_fkey FOREIGN KEY (app_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_credential_id_fkey FOREIGN KEY (credential_id) REFERENCES public.fw_auth_client_credential(id);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_identity_node_id_fkey FOREIGN KEY (identity_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_instance_node_id_fkey FOREIGN KEY (instance_node_id) REFERENCES public.fw_node(id);
