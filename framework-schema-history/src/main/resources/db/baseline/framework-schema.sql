--
-- PostgreSQL database dump
--



SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: fw_app_action_request_review; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_app_action_request_review (
    request_relation_id uuid NOT NULL,
    decision character varying(8) NOT NULL,
    reviewed_by_human_node_id uuid NOT NULL,
    decision_reason character varying(1000),
    grant_relation_id uuid,
    reviewed_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_fw_app_action_request_review_decision CHECK (((decision)::text = ANY ((ARRAY['APPROVED'::character varying, 'REJECTED'::character varying])::text[]))),
    CONSTRAINT ck_fw_app_action_request_review_grant CHECK (((((decision)::text = 'APPROVED'::text) AND (grant_relation_id IS NOT NULL)) OR (((decision)::text = 'REJECTED'::text) AND (grant_relation_id IS NULL)))),
    CONSTRAINT ck_fw_app_action_request_review_reason CHECK (((decision_reason IS NULL) OR (length(btrim((decision_reason)::text)) > 0)))
);


--
-- Name: fw_auth_client_credential; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_gate_delegated_human_assertion; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_credential; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_credential_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_login_captcha; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_refresh_token; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_refresh_token_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_session; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_human_session_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_access_token; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_authorization_code; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_client; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_client_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_code_exchange_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_dynamic_registration_attempt; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_grant; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_grant_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_pending_authorization; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_refresh_token; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_oauth_refresh_token_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_auth_service_credential_audit_event; Type: TABLE; Schema: public; Owner: -
--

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


--
-- Name: fw_authz_decision_event; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_authz_decision_event (
    id uuid NOT NULL,
    target_node_id uuid NOT NULL,
    action_id character varying(255) NOT NULL,
    service_identity_node_id uuid,
    app_node_id uuid,
    human_node_id uuid,
    client_id character varying(255),
    decision character varying(8) NOT NULL,
    reason_code character varying(64) NOT NULL,
    evaluated_at timestamp with time zone NOT NULL,
    correlation_id uuid,
    CONSTRAINT ck_fw_authz_decision_event_decision CHECK (((decision)::text = ANY ((ARRAY['ALLOW'::character varying, 'DENY'::character varying])::text[]))),
    CONSTRAINT ck_fw_authz_decision_event_principal CHECK ((((decision)::text = 'DENY'::text) OR (service_identity_node_id IS NOT NULL) OR (app_node_id IS NOT NULL) OR (human_node_id IS NOT NULL))),
    CONSTRAINT ck_fw_authz_decision_event_reason CHECK (((reason_code)::text ~ '^[A-Z][A-Z0-9_]{1,63}$'::text))
);


--
-- Name: fw_core_schema_lineage; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_core_schema_lineage (
    lineage character varying(16) NOT NULL,
    CONSTRAINT fw_core_schema_lineage_lineage_check CHECK (((lineage)::text = ANY ((ARRAY['core'::character varying, 'legacy'::character varying])::text[])))
);


--
-- Name: fw_node; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_node (
    id uuid NOT NULL,
    type_id uuid NOT NULL,
    name character varying(200) NOT NULL,
    status character varying(24) DEFAULT 'PENDING'::character varying NOT NULL,
    owner_node_id uuid NOT NULL,
    parent_node_id uuid,
    description text,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    deleted_at timestamp with time zone,
    archived_at timestamp with time zone,
    archived_from_status character varying(24),
    CONSTRAINT ck_fw_node_archive_metadata CHECK (((((status)::text = 'ARCHIVED'::text) AND (archived_at IS NOT NULL) AND ((archived_from_status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACTIVE'::character varying, 'SUSPENDED'::character varying, 'DISABLED'::character varying])::text[]))) OR (((status)::text <> 'ARCHIVED'::text) AND (archived_at IS NULL) AND (archived_from_status IS NULL)))),
    CONSTRAINT ck_fw_node_platform_root_shape CHECK ((((type_id = '00000000-0000-4000-8000-000000000001'::uuid) AND (owner_node_id = id) AND (parent_node_id IS NULL)) OR ((type_id <> '00000000-0000-4000-8000-000000000001'::uuid) AND (owner_node_id <> id) AND (parent_node_id IS NOT NULL) AND (parent_node_id <> id)))),
    CONSTRAINT ck_fw_node_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_node_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACTIVE'::character varying, 'SUSPENDED'::character varying, 'DISABLED'::character varying, 'ARCHIVED'::character varying, 'TOMBSTONED'::character varying])::text[]))),
    CONSTRAINT ck_fw_node_tombstone_timestamp CHECK ((((status)::text = 'TOMBSTONED'::text) = (deleted_at IS NOT NULL)))
);


--
-- Name: fw_identity_state; Type: VIEW; Schema: public; Owner: -
--

CREATE VIEW public.fw_identity_state AS
 SELECT fw_node.id,
    fw_node.type_id,
    fw_node.status,
    fw_node.revision
   FROM public.fw_node;


--
-- Name: fw_node_attr; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_node_attr (
    node_id uuid NOT NULL,
    attributes jsonb DEFAULT '{}'::jsonb NOT NULL,
    version bigint DEFAULT 1 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_node_attr_attributes_object CHECK ((jsonb_typeof(attributes) = 'object'::text)),
    CONSTRAINT ck_fw_node_attr_version CHECK ((version > 0))
);


--
-- Name: fw_node_relation; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_node_relation (
    id uuid NOT NULL,
    source_node_id uuid NOT NULL,
    relation_type character varying(120) NOT NULL,
    target_node_id uuid NOT NULL,
    declared_by_node_id uuid NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    uniqueness_key jsonb NOT NULL,
    valid_from timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    valid_until timestamp with time zone,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    source_node_type_id uuid NOT NULL,
    attributes jsonb NOT NULL,
    allow_self boolean NOT NULL,
    CONSTRAINT ck_fw_node_relation_attributes_object CHECK ((jsonb_typeof(attributes) = 'object'::text)),
    CONSTRAINT ck_fw_node_relation_key_object CHECK ((jsonb_typeof(uniqueness_key) = 'object'::text)),
    CONSTRAINT ck_fw_node_relation_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_node_relation_self_policy CHECK ((allow_self OR (source_node_id <> target_node_id))),
    CONSTRAINT ck_fw_node_relation_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT ck_fw_node_relation_validity CHECK (((valid_until IS NULL) OR (valid_until > valid_from)))
);


--
-- Name: fw_node_relation_audit_event; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_node_relation_audit_event (
    id uuid NOT NULL,
    relation_id uuid,
    actor_kind character varying(16) NOT NULL,
    actor_node_id uuid NOT NULL,
    declared_by_node_id uuid,
    operation character varying(32) NOT NULL,
    decision character varying(8) NOT NULL,
    decision_context jsonb NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    CONSTRAINT ck_fw_node_relation_audit_actor_kind CHECK (((actor_kind)::text = ANY ((ARRAY['HUMAN'::character varying, 'SERVICE'::character varying, 'FRAMEWORK'::character varying])::text[]))),
    CONSTRAINT ck_fw_node_relation_audit_context_object CHECK ((jsonb_typeof(decision_context) = 'object'::text)),
    CONSTRAINT ck_fw_node_relation_audit_decision CHECK (((decision)::text = ANY ((ARRAY['ALLOW'::character varying, 'DENY'::character varying])::text[]))),
    CONSTRAINT ck_fw_node_relation_audit_operation CHECK (((operation)::text = ANY ((ARRAY['CREATE'::character varying, 'UPDATE_VALIDITY'::character varying, 'SUSPEND'::character varying, 'ACTIVATE'::character varying, 'REVOKE'::character varying, 'EXPIRE'::character varying])::text[])))
);


--
-- Name: fw_node_type; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_node_type (
    id uuid NOT NULL,
    namespace character varying(160) NOT NULL,
    code character varying(120) NOT NULL,
    name character varying(200) NOT NULL,
    registered_by_node_id uuid NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    schema_version integer DEFAULT 1 NOT NULL,
    attributes_schema jsonb DEFAULT '{"type": "object"}'::jsonb NOT NULL,
    relation_rules jsonb DEFAULT '{"outgoing": []}'::jsonb NOT NULL,
    lifecycle_rules jsonb DEFAULT '{}'::jsonb NOT NULL,
    parent_rules jsonb DEFAULT '{}'::jsonb NOT NULL,
    description text,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_node_type_attributes_schema_object CHECK ((jsonb_typeof(attributes_schema) = 'object'::text)),
    CONSTRAINT ck_fw_node_type_lifecycle_rules_object CHECK ((jsonb_typeof(lifecycle_rules) = 'object'::text)),
    CONSTRAINT ck_fw_node_type_namespace CHECK ((((namespace)::text = 'SYS'::text) OR ((namespace)::text ~ '^APP\.[a-z0-9][a-z0-9_-]*(\.[a-z0-9][a-z0-9_-]*)*$'::text))),
    CONSTRAINT ck_fw_node_type_parent_rules_object CHECK ((jsonb_typeof(parent_rules) = 'object'::text)),
    CONSTRAINT ck_fw_node_type_platform_identity CHECK (((((namespace)::text = 'SYS'::text) AND ((code)::text = 'PLATFORM'::text)) = (id = '00000000-0000-4000-8000-000000000001'::uuid))),
    CONSTRAINT ck_fw_node_type_relation_rules_object CHECK ((jsonb_typeof(relation_rules) = 'object'::text)),
    CONSTRAINT ck_fw_node_type_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_node_type_schema_version CHECK ((schema_version > 0)),
    CONSTRAINT ck_fw_node_type_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: fw_platform_bootstrap_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_platform_bootstrap_state (
    state_key character varying(64) NOT NULL,
    status character varying(16) NOT NULL,
    human_node_id uuid,
    completed_at timestamp with time zone,
    CONSTRAINT ck_fw_platform_bootstrap_state_key CHECK (((state_key)::text = 'INITIAL_ADMINISTRATOR'::text)),
    CONSTRAINT ck_fw_platform_bootstrap_state_status CHECK (((((status)::text = 'PENDING'::text) AND (human_node_id IS NULL) AND (completed_at IS NULL)) OR (((status)::text = 'COMPLETED'::text) AND (human_node_id IS NOT NULL) AND (completed_at IS NOT NULL))))
);


--
-- Name: fw_platform_role_catalog_entry; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_platform_role_catalog_entry (
    role_key character varying(80) NOT NULL,
    role_node_id uuid NOT NULL,
    catalog_version integer NOT NULL,
    CONSTRAINT ck_fw_platform_role_catalog_key CHECK (((role_key)::text ~ '^[a-z][a-z0-9-]{1,79}$'::text)),
    CONSTRAINT ck_fw_platform_role_catalog_version CHECK ((catalog_version > 0))
);


--
-- Name: fw_plugin_ai_invocation; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_ai_invocation (
    invocation_id character varying(64) NOT NULL,
    model_id character varying(128) NOT NULL,
    input_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    output_json jsonb,
    last_error character varying(1000),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_ai_invocation_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_ai_invocation_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_ai_model; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_ai_model (
    model_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    provider_ref character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_ai_model_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_ai_model_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_device; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_device (
    device_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    device_kind character varying(32) NOT NULL,
    external_ref character varying(128),
    credential_secret_ref character varying(256),
    owner_app_code character varying(200) NOT NULL,
    framework_node_id character varying(64),
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    last_seen_at timestamp with time zone,
    presence character varying(16) DEFAULT 'UNKNOWN'::character varying NOT NULL,
    CONSTRAINT ck_fw_plugin_device_kind CHECK (((device_kind)::text = ANY ((ARRAY['TERMINAL'::character varying, 'PRINTER'::character varying, 'SCANNER'::character varying, 'GATEWAY'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_device_presence CHECK (((presence)::text = ANY ((ARRAY['UNKNOWN'::character varying, 'ONLINE'::character varying, 'OFFLINE'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_device_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_device_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_device_command; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_device_command (
    command_id character varying(64) NOT NULL,
    device_id character varying(128) NOT NULL,
    command_type character varying(64) NOT NULL,
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    result_json jsonb,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_device_command_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_device_command_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'DISPATCHED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_device_use; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_device_use (
    scope_ref character varying(128) NOT NULL,
    device_id character varying(128) NOT NULL,
    source_node_id character varying(64),
    target_node_id character varying(64),
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    relation_id uuid,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_device_use_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_device_use_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_event_delivery; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_event_delivery (
    delivery_id character varying(64) NOT NULL,
    event_id character varying(64) NOT NULL,
    subscription_id character varying(128) NOT NULL,
    consumer_ref character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    attempt_count integer DEFAULT 0 NOT NULL,
    last_error character varying(1000),
    CONSTRAINT ck_fw_plugin_event_delivery_attempt CHECK ((attempt_count >= 0)),
    CONSTRAINT ck_fw_plugin_event_delivery_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_event_delivery_status CHECK (((status)::text = ANY ((ARRAY['CLAIMED'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_event_outbox; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_event_outbox (
    event_id character varying(64) NOT NULL,
    event_type_id character varying(200) NOT NULL,
    payload_json jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    schema_version integer DEFAULT 1 NOT NULL,
    producer_ref character varying(200),
    occurred_at timestamp with time zone,
    correlation_id character varying(128),
    attempt_count integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    last_error character varying(1000),
    CONSTRAINT ck_fw_plugin_event_outbox_attempt CHECK ((attempt_count >= 0)),
    CONSTRAINT ck_fw_plugin_event_outbox_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_event_outbox_schema_version CHECK ((schema_version >= 1)),
    CONSTRAINT ck_fw_plugin_event_outbox_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_event_subscription; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_event_subscription (
    subscription_id character varying(128) NOT NULL,
    event_type_id character varying(200) NOT NULL,
    consumer_ref character varying(200) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_event_subscription_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_event_subscription_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_event_type; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_event_type (
    event_type_id character varying(200) NOT NULL,
    display_name character varying(200) NOT NULL,
    schema_version integer DEFAULT 1 NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    retention_days integer,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_event_type_retention CHECK (((retention_days IS NULL) OR (retention_days > 0))),
    CONSTRAINT ck_fw_plugin_event_type_schema_version CHECK ((schema_version >= 1)),
    CONSTRAINT ck_fw_plugin_event_type_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_installation; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_installation (
    plugin_id character varying(200) NOT NULL,
    plugin_version character varying(64) NOT NULL,
    artifact_sha256 character(64) NOT NULL,
    artifact_key character varying(160) NOT NULL,
    status character varying(24) NOT NULL,
    failure_code character varying(80),
    revision bigint DEFAULT 1 NOT NULL,
    installed_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_installation_failure CHECK (((((status)::text = 'FAILED'::text) AND (failure_code IS NOT NULL)) OR (((status)::text <> 'FAILED'::text) AND (failure_code IS NULL)))),
    CONSTRAINT ck_fw_plugin_installation_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_installation_sha256 CHECK ((artifact_sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_fw_plugin_installation_status CHECK (((status)::text = ANY ((ARRAY['STAGED'::character varying, 'PROVISIONED'::character varying, 'STARTED'::character varying, 'ACTIVE'::character varying, 'DISABLING'::character varying, 'DISABLED'::character varying, 'UNINSTALLING'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_integration_connection; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_integration_connection (
    connection_id character varying(128) NOT NULL,
    connector_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    secret_ref character varying(200) NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    config_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT ck_fw_plugin_integration_connection_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_integration_connection_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_integration_sync_job; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_integration_sync_job (
    job_id character varying(64) NOT NULL,
    connection_id character varying(128) NOT NULL,
    direction character varying(16) NOT NULL,
    resource_type character varying(128) NOT NULL,
    request_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    http_status integer,
    response_json jsonb,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_integration_sync_direction CHECK (((direction)::text = ANY ((ARRAY['INBOUND'::character varying, 'OUTBOUND'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_integration_sync_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_integration_sync_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_integration_sync_mapping; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_integration_sync_mapping (
    connection_id character varying(128) NOT NULL,
    resource_type character varying(128) NOT NULL,
    spec_json jsonb NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_integration_sync_mapping_revision CHECK ((revision > 0))
);


--
-- Name: fw_plugin_integration_sync_resource; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_integration_sync_resource (
    connection_id character varying(128) NOT NULL,
    resource_type character varying(128) NOT NULL,
    http_method character varying(16) NOT NULL,
    path character varying(512) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    headers_json jsonb NOT NULL,
    query_json jsonb NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_integration_sync_resource_method CHECK (((http_method)::text = ANY ((ARRAY['GET'::character varying, 'POST'::character varying, 'PUT'::character varying, 'PATCH'::character varying, 'DELETE'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_integration_sync_resource_path CHECK ((((path)::text ~~ '/%'::text) AND ((path)::text !~~ '%://%'::text) AND ((path)::text !~~ '//%'::text))),
    CONSTRAINT ck_fw_plugin_integration_sync_resource_revision CHECK ((revision > 0))
);


--
-- Name: fw_plugin_integration_webhook_event; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_integration_webhook_event (
    event_id character varying(64) NOT NULL,
    connection_id character varying(128) NOT NULL,
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_integration_webhook_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_integration_webhook_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_messaging_channel; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_messaging_channel (
    channel_id character varying(128) NOT NULL,
    channel_kind character varying(16) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_messaging_channel_kind CHECK (((channel_kind)::text = ANY ((ARRAY['EMAIL'::character varying, 'SMS'::character varying, 'IN_APP'::character varying, 'PUSH'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_messaging_channel_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_messaging_channel_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_messaging_inbox; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_messaging_inbox (
    inbox_id character varying(64) NOT NULL,
    message_id character varying(64) NOT NULL,
    recipient_ref character varying(200) NOT NULL,
    subject character varying(500),
    body_json jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL
);


--
-- Name: fw_plugin_messaging_message; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_messaging_message (
    message_id character varying(64) NOT NULL,
    channel_id character varying(128) NOT NULL,
    recipient_ref character varying(200) NOT NULL,
    subject character varying(500),
    body_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    provider_ref character varying(64),
    provider_message_id character varying(128),
    last_error character varying(1000),
    locked_until timestamp with time zone,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_messaging_message_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_messaging_message_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'SENDING'::character varying, 'SENT'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying])::text[])))
);


--
-- Name: fw_plugin_messaging_receipt; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_messaging_receipt (
    receipt_id character varying(64) NOT NULL,
    message_id character varying(64) NOT NULL,
    provider_ref character varying(64) NOT NULL,
    outcome character varying(16) NOT NULL,
    provider_message_id character varying(128),
    raw_payload_json jsonb,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_messaging_receipt_outcome CHECK (((outcome)::text = ANY ((ARRAY['SENT'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying, 'BOUNCED'::character varying])::text[])))
);


--
-- Name: fw_plugin_node_binding; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_node_binding (
    plugin_id character varying(200) NOT NULL,
    contribution_key character varying(80) NOT NULL,
    node_id uuid NOT NULL,
    node_type_id uuid NOT NULL,
    status character varying(16) DEFAULT 'BOUND'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    CONSTRAINT ck_fw_plugin_node_binding_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_node_binding_status CHECK (((status)::text = ANY ((ARRAY['BOUND'::character varying, 'RELEASED'::character varying])::text[])))
);


--
-- Name: fw_plugin_organization_data_scope; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_organization_data_scope (
    scope_id character varying(128) NOT NULL,
    member_id character varying(128) NOT NULL,
    scope_kind character varying(32) NOT NULL,
    unit_ids_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_organization_data_scope_kind CHECK (((scope_kind)::text = ANY ((ARRAY['SELF_UNIT'::character varying, 'UNIT_SUBTREE'::character varying, 'UNIT_LIST'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_organization_data_scope_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_organization_data_scope_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_organization_member; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_organization_member (
    member_id character varying(128) NOT NULL,
    human_ref character varying(200) NOT NULL,
    unit_id character varying(128) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_organization_member_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_organization_member_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_organization_unit; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_organization_unit (
    unit_id character varying(128) NOT NULL,
    unit_kind character varying(32) NOT NULL,
    display_name character varying(200) NOT NULL,
    parent_unit_id character varying(128),
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    framework_node_id character varying(64),
    parent_relation_id uuid,
    CONSTRAINT ck_fw_plugin_organization_unit_kind CHECK (((unit_kind)::text = ANY ((ARRAY['MERCHANT'::character varying, 'ORGANIZATION'::character varying, 'STORE'::character varying, 'CENTRAL_WAREHOUSE'::character varying, 'CENTRAL_KITCHEN'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_organization_unit_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_organization_unit_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_payment_account; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_payment_account (
    account_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    channel character varying(32) NOT NULL,
    merchant_no character varying(128) NOT NULL,
    channel_app_id character varying(128),
    notify_url character varying(500),
    api_secret_ref character varying(200) NOT NULL,
    certificate_secret_ref character varying(200),
    owner_app_code character varying(200) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    framework_node_id character varying(64),
    CONSTRAINT ck_fw_plugin_payment_account_channel CHECK (((channel)::text = ANY ((ARRAY['WECHAT'::character varying, 'ALIPAY'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_payment_account_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_account_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_payment_account_use; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_payment_account_use (
    scope_ref character varying(128) NOT NULL,
    account_id character varying(128) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    source_node_id character varying(64),
    target_node_id character varying(64),
    relation_id uuid,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_payment_account_use_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_account_use_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_payment_order; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_payment_order (
    order_id character varying(64) NOT NULL,
    account_id character varying(128) NOT NULL,
    amount_minor bigint NOT NULL,
    currency character varying(3) NOT NULL,
    subject character varying(200),
    biz_ref character varying(128),
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    channel_trade_id character varying(128),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_payment_order_amount CHECK ((amount_minor > 0)),
    CONSTRAINT ck_fw_plugin_payment_order_currency CHECK (((currency)::text ~ '^[A-Z]{3}$'::text)),
    CONSTRAINT ck_fw_plugin_payment_order_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_order_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_payment_refund; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_payment_refund (
    refund_id character varying(64) NOT NULL,
    order_id character varying(64) NOT NULL,
    amount_minor bigint NOT NULL,
    reason character varying(500),
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    channel_refund_id character varying(128),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_payment_refund_amount CHECK ((amount_minor > 0)),
    CONSTRAINT ck_fw_plugin_payment_refund_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_refund_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_publisher_key; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_publisher_key (
    key_id character varying(64) NOT NULL,
    display_name character varying(200) NOT NULL,
    public_key_ed25519 character varying(512) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT ck_fw_plugin_publisher_key_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_publisher_key_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying])::text[])))
);


--
-- Name: fw_plugin_reporting_export; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_reporting_export (
    export_id character varying(64) NOT NULL,
    report_id character varying(128) NOT NULL,
    params_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    artifact_json jsonb,
    last_error character varying(1000),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_reporting_export_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_reporting_export_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_reporting_report; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_reporting_report (
    report_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_reporting_report_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_reporting_report_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_scheduler_job; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_scheduler_job (
    job_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    cron_expression character varying(120) NOT NULL,
    status character varying(16) NOT NULL,
    last_run_at timestamp with time zone,
    last_run_status character varying(16),
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    fire_event_type_id character varying(200),
    fire_payload_json jsonb,
    fire_gate_action_id character varying(200),
    fire_gate_payload_json jsonb,
    timezone character varying(64) DEFAULT 'UTC'::character varying NOT NULL,
    misfire_policy character varying(16) DEFAULT 'FIRE_ONCE'::character varying NOT NULL,
    next_run_at timestamp with time zone,
    locked_until timestamp with time zone,
    consecutive_failures integer DEFAULT 0 NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_scheduler_job_consecutive_failures CHECK ((consecutive_failures >= 0)),
    CONSTRAINT ck_fw_plugin_scheduler_job_fire_payload CHECK ((((fire_event_type_id IS NULL) AND (fire_payload_json IS NULL)) OR ((fire_event_type_id IS NOT NULL) AND (char_length(TRIM(BOTH FROM fire_event_type_id)) > 0)))),
    CONSTRAINT ck_fw_plugin_scheduler_job_gate_payload CHECK ((((fire_gate_action_id IS NULL) AND (fire_gate_payload_json IS NULL)) OR ((fire_gate_action_id IS NOT NULL) AND (char_length(TRIM(BOTH FROM fire_gate_action_id)) > 0)))),
    CONSTRAINT ck_fw_plugin_scheduler_job_last_run_status CHECK (((last_run_status IS NULL) OR ((last_run_status)::text = ANY ((ARRAY['OK'::character varying, 'FAILED'::character varying])::text[])))),
    CONSTRAINT ck_fw_plugin_scheduler_job_misfire CHECK (((misfire_policy)::text = ANY ((ARRAY['SKIP'::character varying, 'FIRE_ONCE'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_scheduler_job_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_scheduler_job_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_scheduler_run; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_scheduler_run (
    run_id character varying(64) NOT NULL,
    job_id character varying(128) NOT NULL,
    status character varying(16) NOT NULL,
    fire_kind character varying(16) NOT NULL,
    started_at timestamp with time zone NOT NULL,
    finished_at timestamp with time zone,
    error character varying(1000),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_scheduler_run_fire_kind CHECK (((fire_kind)::text = ANY ((ARRAY['EVENT'::character varying, 'GATE'::character varying, 'BOTH'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_scheduler_run_status CHECK (((status)::text = ANY ((ARRAY['OK'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_search_document; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_search_document (
    index_id character varying(128) NOT NULL,
    document_id character varying(128) NOT NULL,
    body_json jsonb NOT NULL,
    revision bigint NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_search_document_revision CHECK ((revision > 0))
);


--
-- Name: fw_plugin_search_index; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_search_index (
    index_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_search_index_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_search_index_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_search_query; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_search_query (
    query_id character varying(64) NOT NULL,
    index_id character varying(128) NOT NULL,
    query_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    result_json jsonb,
    last_error character varying(1000),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_search_query_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_search_query_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: fw_plugin_service_grant; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_service_grant (
    plugin_id character varying(200) NOT NULL,
    service_id character varying(200) NOT NULL,
    contract_version character varying(64) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    granted_at timestamp with time zone,
    revoked_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_service_grant_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_service_grant_service_id CHECK (((service_id)::text ~ '^[a-z][a-z0-9]*(\.[a-z][a-z0-9_-]*)+$'::text)),
    CONSTRAINT ck_fw_plugin_service_grant_status CHECK (((status)::text = ANY ((ARRAY['GRANTED'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_service_grant_timestamps CHECK (((((status)::text = 'GRANTED'::text) AND (granted_at IS NOT NULL) AND (revoked_at IS NULL)) OR (((status)::text = 'REVOKED'::text) AND (granted_at IS NOT NULL) AND (revoked_at IS NOT NULL))))
);


--
-- Name: fw_plugin_storage_object; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_storage_object (
    object_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    content_type character varying(200) NOT NULL,
    size_bytes bigint NOT NULL,
    content_sha256 character varying(64) NOT NULL,
    storage_key character varying(200) NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    provider_id character varying(128) NOT NULL,
    expires_at timestamp with time zone,
    CONSTRAINT ck_fw_plugin_storage_object_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_storage_object_size CHECK ((size_bytes >= 0)),
    CONSTRAINT ck_fw_plugin_storage_object_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying, 'PENDING'::character varying])::text[])))
);


--
-- Name: fw_plugin_storage_provider; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_storage_provider (
    provider_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    provider_type character varying(32) NOT NULL,
    endpoint character varying(500),
    region character varying(128),
    bucket_name character varying(200),
    prefix character varying(200),
    domain character varying(500),
    credential_secret_ref character varying(200),
    is_default boolean DEFAULT false NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    connection_id character varying(128),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_storage_provider_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_storage_provider_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_storage_provider_type CHECK (((provider_type)::text = ANY ((ARRAY['LOCAL'::character varying, 'S3'::character varying])::text[])))
);


--
-- Name: fw_plugin_workflow_definition; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_workflow_definition (
    definition_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    graph_json jsonb DEFAULT '{"edges": [{"to": "end", "from": "start"}], "nodes": [{"id": "start", "type": "START"}, {"id": "end", "type": "END"}]}'::jsonb NOT NULL,
    graph_version integer DEFAULT 1 NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_workflow_definition_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_workflow_definition_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_workflow_instance; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_workflow_instance (
    instance_id character varying(64) NOT NULL,
    definition_id character varying(128) NOT NULL,
    business_key character varying(200),
    input_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    current_node_id character varying(64),
    context_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    graph_json jsonb,
    graph_version integer,
    locked_until timestamp with time zone,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_workflow_instance_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_workflow_instance_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'RUNNING'::character varying, 'WAITING'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[])))
);


--
-- Name: fw_plugin_workflow_step; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_workflow_step (
    step_id character varying(64) NOT NULL,
    instance_id character varying(64) NOT NULL,
    node_id character varying(64) NOT NULL,
    node_type character varying(32) NOT NULL,
    status character varying(16) NOT NULL,
    detail_json jsonb,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_workflow_step_status CHECK (((status)::text = ANY ((ARRAY['OK'::character varying, 'FAILED'::character varying, 'WAITING'::character varying])::text[])))
);


--
-- Name: fw_plugin_workflow_task; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_plugin_workflow_task (
    task_id character varying(64) NOT NULL,
    instance_id character varying(64) NOT NULL,
    node_id character varying(64) NOT NULL,
    status character varying(16) NOT NULL,
    assignee_ref character varying(200),
    output_json jsonb,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    completed_at timestamp with time zone,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_workflow_task_status CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'COMPLETED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: fw_runtime_event; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_runtime_event (
    id uuid NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    event_type character varying(100) NOT NULL,
    severity character varying(10) NOT NULL,
    correlation_id uuid,
    parent_correlation_id uuid,
    component character varying(100) NOT NULL,
    operation character varying(150) NOT NULL,
    outcome character varying(16) NOT NULL,
    reason_code character varying(100),
    http_status smallint,
    duration_ms bigint,
    human_node_id uuid,
    app_node_id uuid,
    service_identity_node_id uuid,
    diagnostic_message character varying(1000),
    CONSTRAINT ck_fw_runtime_event_duration CHECK (((duration_ms IS NULL) OR (duration_ms >= 0))),
    CONSTRAINT ck_fw_runtime_event_http_status CHECK (((http_status IS NULL) OR ((http_status >= 100) AND (http_status <= 599)))),
    CONSTRAINT ck_fw_runtime_event_outcome CHECK (((outcome)::text = ANY ((ARRAY['STARTED'::character varying, 'SUCCEEDED'::character varying, 'REJECTED'::character varying, 'FAILED'::character varying, 'OBSERVED'::character varying])::text[]))),
    CONSTRAINT ck_fw_runtime_event_severity CHECK (((severity)::text = ANY ((ARRAY['TRACE'::character varying, 'DEBUG'::character varying, 'INFO'::character varying, 'WARN'::character varying, 'ERROR'::character varying])::text[])))
);


--
-- Name: fw_secret_material; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_secret_material (
    ref_id character varying(200) NOT NULL,
    cipher_b64 text NOT NULL,
    nonce_b64 character varying(64) NOT NULL,
    key_version character varying(32) DEFAULT 'v1'::character varying NOT NULL,
    content_sha256 character varying(64) NOT NULL,
    byte_length integer NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_secret_material_byte_length CHECK ((byte_length > 0))
);


--
-- Name: fw_secret_ref; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.fw_secret_ref (
    ref_id character varying(200) NOT NULL,
    ref_kind character varying(16) NOT NULL,
    usage_type character varying(32) NOT NULL,
    provider character varying(32) DEFAULT 'MANAGED'::character varying NOT NULL,
    provider_ref character varying(500),
    owner_app_code character varying(200),
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    remark character varying(1000),
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_secret_ref_kind CHECK (((ref_kind)::text = ANY ((ARRAY['SECRET'::character varying, 'CERTIFICATE'::character varying])::text[]))),
    CONSTRAINT ck_fw_secret_ref_provider CHECK (((provider)::text = ANY ((ARRAY['MANAGED'::character varying, 'ENV'::character varying])::text[]))),
    CONSTRAINT ck_fw_secret_ref_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_secret_ref_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[]))),
    CONSTRAINT ck_fw_secret_ref_usage CHECK (((usage_type)::text = ANY ((ARRAY['INTEGRATION'::character varying, 'WEBHOOK'::character varying, 'JWT'::character varying, 'PAYMENT'::character varying, 'DEVICE'::character varying, 'OTHER'::character varying])::text[])))
);


--
-- Name: fw_app_action_request_review fw_app_action_request_review_grant_relation_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_grant_relation_id_key UNIQUE (grant_relation_id);


--
-- Name: fw_app_action_request_review fw_app_action_request_review_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_pkey PRIMARY KEY (request_relation_id);


--
-- Name: fw_auth_client_credential fw_auth_client_credential_client_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_client_credential
    ADD CONSTRAINT fw_auth_client_credential_client_id_key UNIQUE (client_id);


--
-- Name: fw_auth_client_credential fw_auth_client_credential_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_client_credential
    ADD CONSTRAINT fw_auth_client_credential_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_assertion_hash_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_assertion_hash_key UNIQUE (assertion_hash);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_jti_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_jti_key UNIQUE (jti);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_credential_audit_event fw_auth_human_credential_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_credential fw_auth_human_credential_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_credential
    ADD CONSTRAINT fw_auth_human_credential_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_login_captcha fw_auth_human_login_captcha_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_login_captcha
    ADD CONSTRAINT fw_auth_human_login_captcha_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_refresh_token_audit_event fw_auth_human_refresh_token_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_refresh_token fw_auth_human_refresh_token_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token
    ADD CONSTRAINT fw_auth_human_refresh_token_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_refresh_token fw_auth_human_refresh_token_token_hash_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token
    ADD CONSTRAINT fw_auth_human_refresh_token_token_hash_key UNIQUE (token_hash);


--
-- Name: fw_auth_human_session_audit_event fw_auth_human_session_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_human_session fw_auth_human_session_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_session
    ADD CONSTRAINT fw_auth_human_session_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_access_token fw_auth_oauth_access_token_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_access_token fw_auth_oauth_access_token_token_hash_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_token_hash_key UNIQUE (token_hash);


--
-- Name: fw_auth_oauth_authorization_code fw_auth_oauth_authorization_code_code_hash_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_code_hash_key UNIQUE (code_hash);


--
-- Name: fw_auth_oauth_authorization_code fw_auth_oauth_authorization_code_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_client_audit_event fw_auth_oauth_client_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_client_audit_event
    ADD CONSTRAINT fw_auth_oauth_client_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_client fw_auth_oauth_client_client_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_client
    ADD CONSTRAINT fw_auth_oauth_client_client_id_key UNIQUE (client_id);


--
-- Name: fw_auth_oauth_client fw_auth_oauth_client_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_client
    ADD CONSTRAINT fw_auth_oauth_client_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_code_exchange_audit_event fw_auth_oauth_code_exchange_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_code_exchange_audit_event
    ADD CONSTRAINT fw_auth_oauth_code_exchange_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_dynamic_registration_attempt fw_auth_oauth_dynamic_registration_attempt_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_dynamic_registration_attempt
    ADD CONSTRAINT fw_auth_oauth_dynamic_registration_attempt_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_grant fw_auth_oauth_grant_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT fw_auth_oauth_grant_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_pending_authorization fw_auth_oauth_pending_authorization_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_pending_authorization
    ADD CONSTRAINT fw_auth_oauth_pending_authorization_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_refresh_token fw_auth_oauth_refresh_token_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_pkey PRIMARY KEY (id);


--
-- Name: fw_auth_oauth_refresh_token fw_auth_oauth_refresh_token_token_hash_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_token_hash_key UNIQUE (token_hash);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_authz_decision_event fw_authz_decision_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_pkey PRIMARY KEY (id);


--
-- Name: fw_core_schema_lineage fw_core_schema_lineage_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_core_schema_lineage
    ADD CONSTRAINT fw_core_schema_lineage_pkey PRIMARY KEY (lineage);


--
-- Name: fw_node_attr fw_node_attr_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_attr
    ADD CONSTRAINT fw_node_attr_pkey PRIMARY KEY (node_id);


--
-- Name: fw_node fw_node_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node
    ADD CONSTRAINT fw_node_pkey PRIMARY KEY (id);


--
-- Name: fw_node_relation_audit_event fw_node_relation_audit_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_pkey PRIMARY KEY (id);


--
-- Name: fw_node_relation fw_node_relation_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_relation
    ADD CONSTRAINT fw_node_relation_pkey PRIMARY KEY (id);


--
-- Name: fw_node_type fw_node_type_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_type
    ADD CONSTRAINT fw_node_type_pkey PRIMARY KEY (id);


--
-- Name: fw_platform_bootstrap_state fw_platform_bootstrap_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_platform_bootstrap_state
    ADD CONSTRAINT fw_platform_bootstrap_state_pkey PRIMARY KEY (state_key);


--
-- Name: fw_platform_role_catalog_entry fw_platform_role_catalog_entry_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_platform_role_catalog_entry
    ADD CONSTRAINT fw_platform_role_catalog_entry_pkey PRIMARY KEY (role_key);


--
-- Name: fw_platform_role_catalog_entry fw_platform_role_catalog_entry_role_node_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_platform_role_catalog_entry
    ADD CONSTRAINT fw_platform_role_catalog_entry_role_node_id_key UNIQUE (role_node_id);


--
-- Name: fw_plugin_installation fw_plugin_installation_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_installation
    ADD CONSTRAINT fw_plugin_installation_pkey PRIMARY KEY (plugin_id);


--
-- Name: fw_plugin_service_grant fw_plugin_service_grant_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_service_grant
    ADD CONSTRAINT fw_plugin_service_grant_pkey PRIMARY KEY (plugin_id, service_id);


--
-- Name: fw_runtime_event fw_runtime_event_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_pkey PRIMARY KEY (id);


--
-- Name: fw_plugin_ai_invocation pk_fw_plugin_ai_invocation; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_ai_invocation
    ADD CONSTRAINT pk_fw_plugin_ai_invocation PRIMARY KEY (owner_app_code, invocation_id);


--
-- Name: fw_plugin_ai_model pk_fw_plugin_ai_model; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_ai_model
    ADD CONSTRAINT pk_fw_plugin_ai_model PRIMARY KEY (owner_app_code, model_id);


--
-- Name: fw_plugin_device pk_fw_plugin_device; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_device
    ADD CONSTRAINT pk_fw_plugin_device PRIMARY KEY (owner_app_code, device_id);


--
-- Name: fw_plugin_device_command pk_fw_plugin_device_command; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_device_command
    ADD CONSTRAINT pk_fw_plugin_device_command PRIMARY KEY (owner_app_code, command_id);


--
-- Name: fw_plugin_device_use pk_fw_plugin_device_use; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_device_use
    ADD CONSTRAINT pk_fw_plugin_device_use PRIMARY KEY (owner_app_code, scope_ref, device_id);


--
-- Name: fw_plugin_event_delivery pk_fw_plugin_event_delivery; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_event_delivery
    ADD CONSTRAINT pk_fw_plugin_event_delivery PRIMARY KEY (delivery_id);


--
-- Name: fw_plugin_event_outbox pk_fw_plugin_event_outbox; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_event_outbox
    ADD CONSTRAINT pk_fw_plugin_event_outbox PRIMARY KEY (event_id);


--
-- Name: fw_plugin_event_subscription pk_fw_plugin_event_subscription; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_event_subscription
    ADD CONSTRAINT pk_fw_plugin_event_subscription PRIMARY KEY (subscription_id);


--
-- Name: fw_plugin_event_type pk_fw_plugin_event_type; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_event_type
    ADD CONSTRAINT pk_fw_plugin_event_type PRIMARY KEY (event_type_id);


--
-- Name: fw_plugin_integration_connection pk_fw_plugin_integration_connection; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_connection
    ADD CONSTRAINT pk_fw_plugin_integration_connection PRIMARY KEY (owner_app_code, connection_id);


--
-- Name: fw_plugin_integration_sync_job pk_fw_plugin_integration_sync_job; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_sync_job
    ADD CONSTRAINT pk_fw_plugin_integration_sync_job PRIMARY KEY (owner_app_code, job_id);


--
-- Name: fw_plugin_integration_sync_mapping pk_fw_plugin_integration_sync_mapping; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_sync_mapping
    ADD CONSTRAINT pk_fw_plugin_integration_sync_mapping PRIMARY KEY (owner_app_code, connection_id, resource_type);


--
-- Name: fw_plugin_integration_sync_resource pk_fw_plugin_integration_sync_resource; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_sync_resource
    ADD CONSTRAINT pk_fw_plugin_integration_sync_resource PRIMARY KEY (owner_app_code, connection_id, resource_type);


--
-- Name: fw_plugin_integration_webhook_event pk_fw_plugin_integration_webhook_event; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_webhook_event
    ADD CONSTRAINT pk_fw_plugin_integration_webhook_event PRIMARY KEY (owner_app_code, event_id);


--
-- Name: fw_plugin_messaging_channel pk_fw_plugin_messaging_channel; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_channel
    ADD CONSTRAINT pk_fw_plugin_messaging_channel PRIMARY KEY (owner_app_code, channel_id);


--
-- Name: fw_plugin_messaging_inbox pk_fw_plugin_messaging_inbox; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_inbox
    ADD CONSTRAINT pk_fw_plugin_messaging_inbox PRIMARY KEY (owner_app_code, inbox_id);


--
-- Name: fw_plugin_messaging_message pk_fw_plugin_messaging_message; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_message
    ADD CONSTRAINT pk_fw_plugin_messaging_message PRIMARY KEY (owner_app_code, message_id);


--
-- Name: fw_plugin_messaging_receipt pk_fw_plugin_messaging_receipt; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_receipt
    ADD CONSTRAINT pk_fw_plugin_messaging_receipt PRIMARY KEY (owner_app_code, receipt_id);


--
-- Name: fw_plugin_node_binding pk_fw_plugin_node_binding; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_node_binding
    ADD CONSTRAINT pk_fw_plugin_node_binding PRIMARY KEY (plugin_id, contribution_key);


--
-- Name: fw_plugin_organization_data_scope pk_fw_plugin_organization_data_scope; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_organization_data_scope
    ADD CONSTRAINT pk_fw_plugin_organization_data_scope PRIMARY KEY (scope_id);


--
-- Name: fw_plugin_organization_member pk_fw_plugin_organization_member; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_organization_member
    ADD CONSTRAINT pk_fw_plugin_organization_member PRIMARY KEY (member_id);


--
-- Name: fw_plugin_organization_unit pk_fw_plugin_organization_unit; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_organization_unit
    ADD CONSTRAINT pk_fw_plugin_organization_unit PRIMARY KEY (unit_id);


--
-- Name: fw_plugin_payment_account pk_fw_plugin_payment_account; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_payment_account
    ADD CONSTRAINT pk_fw_plugin_payment_account PRIMARY KEY (owner_app_code, account_id);


--
-- Name: fw_plugin_payment_account_use pk_fw_plugin_payment_account_use; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_payment_account_use
    ADD CONSTRAINT pk_fw_plugin_payment_account_use PRIMARY KEY (owner_app_code, scope_ref, account_id);


--
-- Name: fw_plugin_payment_order pk_fw_plugin_payment_order; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_payment_order
    ADD CONSTRAINT pk_fw_plugin_payment_order PRIMARY KEY (owner_app_code, order_id);


--
-- Name: fw_plugin_payment_refund pk_fw_plugin_payment_refund; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_payment_refund
    ADD CONSTRAINT pk_fw_plugin_payment_refund PRIMARY KEY (owner_app_code, refund_id);


--
-- Name: fw_plugin_publisher_key pk_fw_plugin_publisher_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_publisher_key
    ADD CONSTRAINT pk_fw_plugin_publisher_key PRIMARY KEY (key_id);


--
-- Name: fw_plugin_reporting_export pk_fw_plugin_reporting_export; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_reporting_export
    ADD CONSTRAINT pk_fw_plugin_reporting_export PRIMARY KEY (owner_app_code, export_id);


--
-- Name: fw_plugin_reporting_report pk_fw_plugin_reporting_report; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_reporting_report
    ADD CONSTRAINT pk_fw_plugin_reporting_report PRIMARY KEY (owner_app_code, report_id);


--
-- Name: fw_plugin_scheduler_job pk_fw_plugin_scheduler_job; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_scheduler_job
    ADD CONSTRAINT pk_fw_plugin_scheduler_job PRIMARY KEY (owner_app_code, job_id);


--
-- Name: fw_plugin_scheduler_run pk_fw_plugin_scheduler_run; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_scheduler_run
    ADD CONSTRAINT pk_fw_plugin_scheduler_run PRIMARY KEY (owner_app_code, run_id);


--
-- Name: fw_plugin_search_document pk_fw_plugin_search_document; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_search_document
    ADD CONSTRAINT pk_fw_plugin_search_document PRIMARY KEY (owner_app_code, index_id, document_id);


--
-- Name: fw_plugin_search_index pk_fw_plugin_search_index; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_search_index
    ADD CONSTRAINT pk_fw_plugin_search_index PRIMARY KEY (owner_app_code, index_id);


--
-- Name: fw_plugin_search_query pk_fw_plugin_search_query; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_search_query
    ADD CONSTRAINT pk_fw_plugin_search_query PRIMARY KEY (owner_app_code, query_id);


--
-- Name: fw_plugin_storage_object pk_fw_plugin_storage_object; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_storage_object
    ADD CONSTRAINT pk_fw_plugin_storage_object PRIMARY KEY (owner_app_code, object_id);


--
-- Name: fw_plugin_storage_provider pk_fw_plugin_storage_provider; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_storage_provider
    ADD CONSTRAINT pk_fw_plugin_storage_provider PRIMARY KEY (owner_app_code, provider_id);


--
-- Name: fw_plugin_workflow_definition pk_fw_plugin_workflow_definition; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_definition
    ADD CONSTRAINT pk_fw_plugin_workflow_definition PRIMARY KEY (owner_app_code, definition_id);


--
-- Name: fw_plugin_workflow_instance pk_fw_plugin_workflow_instance; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_instance
    ADD CONSTRAINT pk_fw_plugin_workflow_instance PRIMARY KEY (owner_app_code, instance_id);


--
-- Name: fw_plugin_workflow_step pk_fw_plugin_workflow_step; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_step
    ADD CONSTRAINT pk_fw_plugin_workflow_step PRIMARY KEY (owner_app_code, step_id);


--
-- Name: fw_plugin_workflow_task pk_fw_plugin_workflow_task; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_task
    ADD CONSTRAINT pk_fw_plugin_workflow_task PRIMARY KEY (owner_app_code, task_id);


--
-- Name: fw_secret_material pk_fw_secret_material; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_secret_material
    ADD CONSTRAINT pk_fw_secret_material PRIMARY KEY (ref_id);


--
-- Name: fw_secret_ref pk_fw_secret_ref; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_secret_ref
    ADD CONSTRAINT pk_fw_secret_ref PRIMARY KEY (ref_id);


--
-- Name: fw_auth_oauth_grant uq_fw_auth_oauth_grant_client_resource; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_client_resource UNIQUE (id, client_id, resource_uri);


--
-- Name: fw_auth_oauth_grant uq_fw_auth_oauth_grant_identity; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_identity UNIQUE (id, client_id, human_node_id, human_session_id);


--
-- Name: fw_auth_oauth_grant uq_fw_auth_oauth_grant_identity_resource; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_identity_resource UNIQUE (id, client_id, human_node_id, human_session_id, resource_uri);


--
-- Name: fw_node_type uq_fw_node_type_namespace_code; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_type
    ADD CONSTRAINT uq_fw_node_type_namespace_code UNIQUE (namespace, code);


--
-- Name: fw_plugin_messaging_inbox uq_fw_plugin_messaging_inbox_message; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_inbox
    ADD CONSTRAINT uq_fw_plugin_messaging_inbox_message UNIQUE (owner_app_code, message_id);


--
-- Name: fw_plugin_messaging_receipt uq_fw_plugin_messaging_receipt_idempotent; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_receipt
    ADD CONSTRAINT uq_fw_plugin_messaging_receipt_idempotent UNIQUE (owner_app_code, message_id, provider_ref, outcome);


--
-- Name: fw_plugin_node_binding uq_fw_plugin_node_binding_node; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_node_binding
    ADD CONSTRAINT uq_fw_plugin_node_binding_node UNIQUE (node_id);


--
-- Name: fw_plugin_publisher_key uq_fw_plugin_publisher_key_material; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_publisher_key
    ADD CONSTRAINT uq_fw_plugin_publisher_key_material UNIQUE (public_key_ed25519);


--
-- Name: fw_plugin_event_delivery ux_fw_plugin_event_delivery_event_sub; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_event_delivery
    ADD CONSTRAINT ux_fw_plugin_event_delivery_event_sub UNIQUE (event_id, subscription_id);


--
-- Name: idx_fw_app_action_request_review_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_app_action_request_review_human_time ON public.fw_app_action_request_review USING btree (reviewed_by_human_node_id, reviewed_at DESC);


--
-- Name: idx_fw_authz_decision_app_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_authz_decision_app_time ON public.fw_authz_decision_event USING btree (app_node_id, evaluated_at DESC, id) WHERE (app_node_id IS NOT NULL);


--
-- Name: idx_fw_authz_decision_correlation; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_authz_decision_correlation ON public.fw_authz_decision_event USING btree (correlation_id) WHERE (correlation_id IS NOT NULL);


--
-- Name: idx_fw_authz_decision_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_authz_decision_human_time ON public.fw_authz_decision_event USING btree (human_node_id, evaluated_at DESC, id) WHERE (human_node_id IS NOT NULL);


--
-- Name: idx_fw_authz_decision_target_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_authz_decision_target_time ON public.fw_authz_decision_event USING btree (target_node_id, action_id, evaluated_at DESC, id);


--
-- Name: idx_fw_node_relation_audit_actor_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_node_relation_audit_actor_time ON public.fw_node_relation_audit_event USING btree (actor_node_id, occurred_at DESC, id);


--
-- Name: idx_fw_node_relation_audit_relation_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_node_relation_audit_relation_time ON public.fw_node_relation_audit_event USING btree (relation_id, occurred_at DESC, id);


--
-- Name: idx_fw_runtime_event_app_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_runtime_event_app_time ON public.fw_runtime_event USING btree (app_node_id, occurred_at DESC, id) WHERE (app_node_id IS NOT NULL);


--
-- Name: idx_fw_runtime_event_correlation; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_runtime_event_correlation ON public.fw_runtime_event USING btree (correlation_id, occurred_at, id);


--
-- Name: idx_fw_runtime_event_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_runtime_event_human_time ON public.fw_runtime_event USING btree (human_node_id, occurred_at DESC, id) WHERE (human_node_id IS NOT NULL);


--
-- Name: idx_fw_runtime_event_type_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_fw_runtime_event_type_time ON public.fw_runtime_event USING btree (event_type, occurred_at DESC, id);


--
-- Name: ix_fw_auth_client_credential_expiry; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_client_credential_expiry ON public.fw_auth_client_credential USING btree (expires_at) WHERE (((status)::text = 'ACTIVE'::text) AND (expires_at IS NOT NULL));


--
-- Name: ix_fw_auth_client_credential_identity_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_client_credential_identity_status ON public.fw_auth_client_credential USING btree (identity_node_id, status);


--
-- Name: ix_fw_auth_gate_delegated_assertion_expiry; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_gate_delegated_assertion_expiry ON public.fw_auth_gate_delegated_human_assertion USING btree (expires_at) WHERE (consumed_at IS NULL);


--
-- Name: ix_fw_auth_gate_delegated_assertion_human; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_gate_delegated_assertion_human ON public.fw_auth_gate_delegated_human_assertion USING btree (human_node_id, human_session_id, issued_at DESC);


--
-- Name: ix_fw_auth_gate_delegated_assertion_oauth; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_gate_delegated_assertion_oauth ON public.fw_auth_gate_delegated_human_assertion USING btree (oauth_access_token_id, grant_id);


--
-- Name: ix_fw_auth_gate_delegated_assertion_service; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_gate_delegated_assertion_service ON public.fw_auth_gate_delegated_human_assertion USING btree (service_client_id, service_node_id, issued_at DESC);


--
-- Name: ix_fw_auth_human_credential_audit_credential_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_credential_audit_credential_time ON public.fw_auth_human_credential_audit_event USING btree (credential_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_credential_audit_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_credential_audit_human_time ON public.fw_auth_human_credential_audit_event USING btree (human_node_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_credential_identity_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_credential_identity_status ON public.fw_auth_human_credential USING btree (human_identity_node_id, status);


--
-- Name: ix_fw_auth_human_login_captcha_expiry; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_login_captcha_expiry ON public.fw_auth_human_login_captcha USING btree (expires_at, consumed_at);


--
-- Name: ix_fw_auth_human_refresh_token_audit_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_refresh_token_audit_human_time ON public.fw_auth_human_refresh_token_audit_event USING btree (human_node_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_refresh_token_audit_related_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_refresh_token_audit_related_token ON public.fw_auth_human_refresh_token_audit_event USING btree (related_token_id) WHERE (related_token_id IS NOT NULL);


--
-- Name: ix_fw_auth_human_refresh_token_audit_session_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_refresh_token_audit_session_time ON public.fw_auth_human_refresh_token_audit_event USING btree (session_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_refresh_token_session; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_refresh_token_session ON public.fw_auth_human_refresh_token USING btree (session_id, status);


--
-- Name: ix_fw_auth_human_session_audit_credential_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_session_audit_credential_time ON public.fw_auth_human_session_audit_event USING btree (credential_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_session_audit_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_session_audit_human_time ON public.fw_auth_human_session_audit_event USING btree (human_node_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_session_audit_session_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_session_audit_session_time ON public.fw_auth_human_session_audit_event USING btree (session_id, occurred_at DESC);


--
-- Name: ix_fw_auth_human_session_credential; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_session_credential ON public.fw_auth_human_session USING btree (human_credential_id, status);


--
-- Name: ix_fw_auth_human_session_identity_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_human_session_identity_status ON public.fw_auth_human_session USING btree (human_identity_node_id, status, expires_at);


--
-- Name: ix_fw_auth_oauth_access_grant; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_access_grant ON public.fw_auth_oauth_access_token USING btree (grant_id, expires_at);


--
-- Name: ix_fw_auth_oauth_access_session; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_access_session ON public.fw_auth_oauth_access_token USING btree (human_session_id, expires_at);


--
-- Name: ix_fw_auth_oauth_client_audit_actor_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_client_audit_actor_time ON public.fw_auth_oauth_client_audit_event USING btree (actor_node_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_client_audit_client_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_client_audit_client_time ON public.fw_auth_oauth_client_audit_event USING btree (client_record_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_client_audit_public_id_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_client_audit_public_id_time ON public.fw_auth_oauth_client_audit_event USING btree (client_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_client_creator_source; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_client_creator_source ON public.fw_auth_oauth_client USING btree (created_by_node_id, registration_source, status);


--
-- Name: ix_fw_auth_oauth_client_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_client_status ON public.fw_auth_oauth_client USING btree (status, created_at DESC);


--
-- Name: ix_fw_auth_oauth_code_exchange_audit_client_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_client_time ON public.fw_auth_oauth_code_exchange_audit_event USING btree (client_id, occurred_at DESC) WHERE (client_id IS NOT NULL);


--
-- Name: ix_fw_auth_oauth_code_exchange_audit_code_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_code_time ON public.fw_auth_oauth_code_exchange_audit_event USING btree (authorization_code_id, occurred_at DESC) WHERE (authorization_code_id IS NOT NULL);


--
-- Name: ix_fw_auth_oauth_code_exchange_audit_grant_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_code_exchange_audit_grant_time ON public.fw_auth_oauth_code_exchange_audit_event USING btree (grant_id, occurred_at DESC) WHERE (grant_id IS NOT NULL);


--
-- Name: ix_fw_auth_oauth_code_expiry; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_code_expiry ON public.fw_auth_oauth_authorization_code USING btree (expires_at);


--
-- Name: ix_fw_auth_oauth_dynamic_registration_window; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_dynamic_registration_window ON public.fw_auth_oauth_dynamic_registration_attempt USING btree (created_at DESC);


--
-- Name: ix_fw_auth_oauth_grant_audit_actor_client_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_audit_actor_client_time ON public.fw_auth_oauth_grant_audit_event USING btree (actor_client_id, occurred_at DESC) WHERE (actor_client_id IS NOT NULL);


--
-- Name: ix_fw_auth_oauth_grant_audit_client_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_audit_client_time ON public.fw_auth_oauth_grant_audit_event USING btree (client_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_grant_audit_grant_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_audit_grant_time ON public.fw_auth_oauth_grant_audit_event USING btree (grant_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_grant_audit_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_audit_human_time ON public.fw_auth_oauth_grant_audit_event USING btree (human_node_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_grant_audit_session_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_audit_session_time ON public.fw_auth_oauth_grant_audit_event USING btree (human_session_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_grant_client; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_client ON public.fw_auth_oauth_grant USING btree (client_id, status, created_at DESC);


--
-- Name: ix_fw_auth_oauth_grant_subject; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_grant_subject ON public.fw_auth_oauth_grant USING btree (human_node_id, human_session_id, status);


--
-- Name: ix_fw_auth_oauth_pending_client; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_pending_client ON public.fw_auth_oauth_pending_authorization USING btree (client_id, created_at DESC);


--
-- Name: ix_fw_auth_oauth_pending_session; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_pending_session ON public.fw_auth_oauth_pending_authorization USING btree (human_session_id, status, expires_at);


--
-- Name: ix_fw_auth_oauth_refresh_family; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_refresh_family ON public.fw_auth_oauth_refresh_token USING btree (family_id);


--
-- Name: ix_fw_auth_oauth_refresh_grant; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_refresh_grant ON public.fw_auth_oauth_refresh_token USING btree (grant_id, expires_at);


--
-- Name: ix_fw_auth_oauth_refresh_token_audit_client_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_client_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (client_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_refresh_token_audit_grant_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_grant_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (grant_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_refresh_token_audit_human_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_human_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (human_node_id, occurred_at DESC);


--
-- Name: ix_fw_auth_oauth_refresh_token_audit_session_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_oauth_refresh_token_audit_session_time ON public.fw_auth_oauth_refresh_token_audit_event USING btree (human_session_id, occurred_at DESC);


--
-- Name: ix_fw_auth_service_credential_audit_actor_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_service_credential_audit_actor_time ON public.fw_auth_service_credential_audit_event USING btree (actor_node_id, occurred_at DESC) WHERE (actor_node_id IS NOT NULL);


--
-- Name: ix_fw_auth_service_credential_audit_credential_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_service_credential_audit_credential_time ON public.fw_auth_service_credential_audit_event USING btree (credential_id, occurred_at DESC);


--
-- Name: ix_fw_auth_service_credential_audit_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_auth_service_credential_audit_time ON public.fw_auth_service_credential_audit_event USING btree (occurred_at DESC);


--
-- Name: ix_fw_node_owner_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_owner_status ON public.fw_node USING btree (owner_node_id, status);


--
-- Name: ix_fw_node_parent_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_parent_status ON public.fw_node USING btree (parent_node_id, status) WHERE (parent_node_id IS NOT NULL);


--
-- Name: ix_fw_node_relation_declarer_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_relation_declarer_status ON public.fw_node_relation USING btree (declared_by_node_id, status);


--
-- Name: ix_fw_node_relation_source_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_relation_source_status ON public.fw_node_relation USING btree (source_node_id, status, relation_type);


--
-- Name: ix_fw_node_relation_source_type_relation_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_relation_source_type_relation_status ON public.fw_node_relation USING btree (source_node_type_id, relation_type, status, source_node_id);


--
-- Name: ix_fw_node_relation_target_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_relation_target_status ON public.fw_node_relation USING btree (target_node_id, status, relation_type);


--
-- Name: ix_fw_node_relation_target_type_relation_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_relation_target_type_relation_status ON public.fw_node_relation USING btree (source_node_type_id, relation_type, status, target_node_id);


--
-- Name: ix_fw_node_type_registrar_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_type_registrar_status ON public.fw_node_type USING btree (registered_by_node_id, status);


--
-- Name: ix_fw_node_type_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_node_type_status ON public.fw_node USING btree (type_id, status);


--
-- Name: ix_fw_plugin_ai_invocation_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_ai_invocation_accepted ON public.fw_plugin_ai_invocation USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_ai_invocation_model; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_ai_invocation_model ON public.fw_plugin_ai_invocation USING btree (model_id, created_at);


--
-- Name: ix_fw_plugin_ai_invocation_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_ai_invocation_owner_accepted ON public.fw_plugin_ai_invocation USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_ai_model_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_ai_model_active ON public.fw_plugin_ai_model USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_ai_model_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_ai_model_id ON public.fw_plugin_ai_model USING btree (model_id);


--
-- Name: ix_fw_plugin_ai_model_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_ai_model_owner_active ON public.fw_plugin_ai_model USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_device_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_active ON public.fw_plugin_device USING btree (device_kind, status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_device_command_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_command_accepted ON public.fw_plugin_device_command USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_device_command_device_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_command_device_status ON public.fw_plugin_device_command USING btree (device_id, status, created_at);


--
-- Name: ix_fw_plugin_device_command_dispatched; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_command_dispatched ON public.fw_plugin_device_command USING btree (status, updated_at) WHERE ((status)::text = 'DISPATCHED'::text);


--
-- Name: ix_fw_plugin_device_command_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_command_owner_accepted ON public.fw_plugin_device_command USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_device_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_id ON public.fw_plugin_device USING btree (device_id);


--
-- Name: ix_fw_plugin_device_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_owner_active ON public.fw_plugin_device USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_device_presence; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_presence ON public.fw_plugin_device USING btree (presence, last_seen_at) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_device_use_owner_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_use_owner_scope ON public.fw_plugin_device_use USING btree (owner_app_code, scope_ref, status);


--
-- Name: ix_fw_plugin_device_use_relation; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_use_relation ON public.fw_plugin_device_use USING btree (relation_id) WHERE (relation_id IS NOT NULL);


--
-- Name: ix_fw_plugin_device_use_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_device_use_scope ON public.fw_plugin_device_use USING btree (scope_ref, status);


--
-- Name: ix_fw_plugin_event_delivery_event; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_event_delivery_event ON public.fw_plugin_event_delivery USING btree (event_id);


--
-- Name: ix_fw_plugin_event_outbox_failed; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_event_outbox_failed ON public.fw_plugin_event_outbox USING btree (updated_at DESC, created_at DESC) WHERE ((status)::text = 'FAILED'::text);


--
-- Name: ix_fw_plugin_event_outbox_pending; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_event_outbox_pending ON public.fw_plugin_event_outbox USING btree (next_attempt_at, created_at) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: ix_fw_plugin_event_subscription_active_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_event_subscription_active_type ON public.fw_plugin_event_subscription USING btree (event_type_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_installation_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_installation_status ON public.fw_plugin_installation USING btree (status, plugin_id);


--
-- Name: ix_fw_plugin_integration_connection_connector; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_integration_connection_connector ON public.fw_plugin_integration_connection USING btree (connector_id, status);


--
-- Name: ix_fw_plugin_integration_connection_owner; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_integration_connection_owner ON public.fw_plugin_integration_connection USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_integration_sync_connection_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_integration_sync_connection_status ON public.fw_plugin_integration_sync_job USING btree (connection_id, status, created_at);


--
-- Name: ix_fw_plugin_integration_sync_mapping_connection; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_integration_sync_mapping_connection ON public.fw_plugin_integration_sync_mapping USING btree (connection_id, created_at);


--
-- Name: ix_fw_plugin_integration_sync_resource_connection; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_integration_sync_resource_connection ON public.fw_plugin_integration_sync_resource USING btree (connection_id, created_at);


--
-- Name: ix_fw_plugin_integration_webhook_connection_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_integration_webhook_connection_status ON public.fw_plugin_integration_webhook_event USING btree (connection_id, status, created_at);


--
-- Name: ix_fw_plugin_messaging_channel_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_channel_active ON public.fw_plugin_messaging_channel USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_messaging_channel_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_channel_id ON public.fw_plugin_messaging_channel USING btree (channel_id);


--
-- Name: ix_fw_plugin_messaging_channel_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_channel_owner_active ON public.fw_plugin_messaging_channel USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_messaging_inbox_recipient; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_inbox_recipient ON public.fw_plugin_messaging_inbox USING btree (recipient_ref, created_at DESC);


--
-- Name: ix_fw_plugin_messaging_message_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_message_accepted ON public.fw_plugin_messaging_message USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_messaging_message_channel; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_message_channel ON public.fw_plugin_messaging_message USING btree (channel_id, created_at);


--
-- Name: ix_fw_plugin_messaging_message_dead; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_message_dead ON public.fw_plugin_messaging_message USING btree (updated_at DESC, created_at DESC) WHERE ((status)::text = ANY (ARRAY['FAILED'::text, 'UNKNOWN'::text]));


--
-- Name: ix_fw_plugin_messaging_message_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_message_owner_accepted ON public.fw_plugin_messaging_message USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_messaging_receipt_message; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_messaging_receipt_message ON public.fw_plugin_messaging_receipt USING btree (message_id, created_at DESC);


--
-- Name: ix_fw_plugin_node_binding_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_node_binding_status ON public.fw_plugin_node_binding USING btree (status, plugin_id);


--
-- Name: ix_fw_plugin_organization_member_human; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_organization_member_human ON public.fw_plugin_organization_member USING btree (human_ref, status);


--
-- Name: ix_fw_plugin_organization_unit_kind; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_organization_unit_kind ON public.fw_plugin_organization_unit USING btree (unit_kind, status);


--
-- Name: ix_fw_plugin_organization_unit_parent; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_organization_unit_parent ON public.fw_plugin_organization_unit USING btree (parent_unit_id, status);


--
-- Name: ix_fw_plugin_payment_account_channel; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_channel ON public.fw_plugin_payment_account USING btree (channel, status);


--
-- Name: ix_fw_plugin_payment_account_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_id ON public.fw_plugin_payment_account USING btree (account_id);


--
-- Name: ix_fw_plugin_payment_account_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_owner_active ON public.fw_plugin_payment_account USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_payment_account_use_nodes; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_use_nodes ON public.fw_plugin_payment_account_use USING btree (source_node_id, target_node_id) WHERE ((source_node_id IS NOT NULL) AND (target_node_id IS NOT NULL));


--
-- Name: ix_fw_plugin_payment_account_use_owner_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_use_owner_scope ON public.fw_plugin_payment_account_use USING btree (owner_app_code, scope_ref, status);


--
-- Name: ix_fw_plugin_payment_account_use_relation; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_use_relation ON public.fw_plugin_payment_account_use USING btree (relation_id) WHERE (relation_id IS NOT NULL);


--
-- Name: ix_fw_plugin_payment_account_use_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_account_use_scope ON public.fw_plugin_payment_account_use USING btree (scope_ref, status);


--
-- Name: ix_fw_plugin_payment_order_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_order_accepted ON public.fw_plugin_payment_order USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_payment_order_account; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_order_account ON public.fw_plugin_payment_order USING btree (account_id, created_at);


--
-- Name: ix_fw_plugin_payment_order_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_order_owner_accepted ON public.fw_plugin_payment_order USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_payment_refund_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_refund_accepted ON public.fw_plugin_payment_refund USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_payment_refund_order; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_refund_order ON public.fw_plugin_payment_refund USING btree (order_id, created_at);


--
-- Name: ix_fw_plugin_payment_refund_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_payment_refund_owner_accepted ON public.fw_plugin_payment_refund USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_publisher_key_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_publisher_key_active ON public.fw_plugin_publisher_key USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_reporting_export_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_reporting_export_accepted ON public.fw_plugin_reporting_export USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_reporting_export_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_reporting_export_owner_accepted ON public.fw_plugin_reporting_export USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_reporting_export_report; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_reporting_export_report ON public.fw_plugin_reporting_export USING btree (report_id, created_at);


--
-- Name: ix_fw_plugin_reporting_report_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_reporting_report_active ON public.fw_plugin_reporting_report USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_reporting_report_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_reporting_report_owner_active ON public.fw_plugin_reporting_report USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_scheduler_job_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_scheduler_job_active ON public.fw_plugin_scheduler_job USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_scheduler_job_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_scheduler_job_id ON public.fw_plugin_scheduler_job USING btree (job_id);


--
-- Name: ix_fw_plugin_scheduler_job_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_scheduler_job_owner_active ON public.fw_plugin_scheduler_job USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_scheduler_run_job_started; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_scheduler_run_job_started ON public.fw_plugin_scheduler_run USING btree (job_id, started_at DESC);


--
-- Name: ix_fw_plugin_scheduler_run_owner_job_started; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_scheduler_run_owner_job_started ON public.fw_plugin_scheduler_run USING btree (owner_app_code, job_id, started_at DESC);


--
-- Name: ix_fw_plugin_search_document_index_updated; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_document_index_updated ON public.fw_plugin_search_document USING btree (index_id, updated_at DESC);


--
-- Name: ix_fw_plugin_search_index_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_index_active ON public.fw_plugin_search_index USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_search_index_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_index_id ON public.fw_plugin_search_index USING btree (index_id);


--
-- Name: ix_fw_plugin_search_index_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_index_owner_active ON public.fw_plugin_search_index USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_search_query_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_query_accepted ON public.fw_plugin_search_query USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_search_query_index; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_query_index ON public.fw_plugin_search_query USING btree (index_id, created_at);


--
-- Name: ix_fw_plugin_search_query_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_search_query_owner_accepted ON public.fw_plugin_search_query USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_service_grant_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_service_grant_status ON public.fw_plugin_service_grant USING btree (plugin_id, status, service_id);


--
-- Name: ix_fw_plugin_storage_object_owner; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_object_owner ON public.fw_plugin_storage_object USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_storage_object_pending_expires; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_object_pending_expires ON public.fw_plugin_storage_object USING btree (expires_at) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: ix_fw_plugin_storage_object_provider; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_object_provider ON public.fw_plugin_storage_object USING btree (provider_id, status);


--
-- Name: ix_fw_plugin_storage_object_sha; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_object_sha ON public.fw_plugin_storage_object USING btree (content_sha256);


--
-- Name: ix_fw_plugin_storage_provider_connection; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_provider_connection ON public.fw_plugin_storage_provider USING btree (connection_id) WHERE (connection_id IS NOT NULL);


--
-- Name: ix_fw_plugin_storage_provider_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_provider_id ON public.fw_plugin_storage_provider USING btree (provider_id);


--
-- Name: ix_fw_plugin_storage_provider_owner; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_provider_owner ON public.fw_plugin_storage_provider USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_storage_provider_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_storage_provider_status ON public.fw_plugin_storage_provider USING btree (status, provider_type);


--
-- Name: ix_fw_plugin_workflow_definition_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_definition_active ON public.fw_plugin_workflow_definition USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ix_fw_plugin_workflow_definition_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_definition_id ON public.fw_plugin_workflow_definition USING btree (definition_id);


--
-- Name: ix_fw_plugin_workflow_definition_owner_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_definition_owner_active ON public.fw_plugin_workflow_definition USING btree (owner_app_code, status);


--
-- Name: ix_fw_plugin_workflow_instance_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_instance_accepted ON public.fw_plugin_workflow_instance USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_workflow_instance_definition; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_instance_definition ON public.fw_plugin_workflow_instance USING btree (definition_id, created_at);


--
-- Name: ix_fw_plugin_workflow_instance_owner_accepted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_instance_owner_accepted ON public.fw_plugin_workflow_instance USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);


--
-- Name: ix_fw_plugin_workflow_instance_running; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_instance_running ON public.fw_plugin_workflow_instance USING btree (status, updated_at) WHERE ((status)::text = ANY ((ARRAY['RUNNING'::character varying, 'WAITING'::character varying])::text[]));


--
-- Name: ix_fw_plugin_workflow_step_instance; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_step_instance ON public.fw_plugin_workflow_step USING btree (instance_id, created_at);


--
-- Name: ix_fw_plugin_workflow_task_instance; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_task_instance ON public.fw_plugin_workflow_task USING btree (instance_id, created_at DESC);


--
-- Name: ix_fw_plugin_workflow_task_open; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_task_open ON public.fw_plugin_workflow_task USING btree (status, created_at) WHERE ((status)::text = 'OPEN'::text);


--
-- Name: ix_fw_plugin_workflow_task_owner_open; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_plugin_workflow_task_owner_open ON public.fw_plugin_workflow_task USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'OPEN'::text);


--
-- Name: ix_fw_secret_material_updated; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_secret_material_updated ON public.fw_secret_material USING btree (updated_at DESC);


--
-- Name: ix_fw_secret_ref_owner; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_secret_ref_owner ON public.fw_secret_ref USING btree (owner_app_code, status);


--
-- Name: ix_fw_secret_ref_usage; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_fw_secret_ref_usage ON public.fw_secret_ref USING btree (usage_type, status);


--
-- Name: uq_fw_auth_client_credential_active_instance; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_fw_auth_client_credential_active_instance ON public.fw_auth_client_credential USING btree (instance_node_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: uq_fw_auth_human_credential_identifier; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_fw_auth_human_credential_identifier ON public.fw_auth_human_credential USING btree (credential_type, normalized_identifier);


--
-- Name: uq_fw_auth_human_refresh_token_audit_token_operation; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_fw_auth_human_refresh_token_audit_token_operation ON public.fw_auth_human_refresh_token_audit_event USING btree (token_id, operation);


--
-- Name: uq_fw_node_relation_live_key; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_fw_node_relation_live_key ON public.fw_node_relation USING btree (uniqueness_key) WHERE ((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[]));


--
-- Name: uq_fw_node_single_platform; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_fw_node_single_platform ON public.fw_node USING btree (type_id) WHERE (type_id = '00000000-0000-4000-8000-000000000001'::uuid);


--
-- Name: ux_fw_node_attr_app_code; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_node_attr_app_code ON public.fw_node_attr USING btree (((attributes ->> 'appCode'::text))) WHERE ((attributes ? 'appCode'::text) AND (NULLIF(btrim((attributes ->> 'appCode'::text)), ''::text) IS NOT NULL));


--
-- Name: ux_fw_plugin_device_framework_node; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_plugin_device_framework_node ON public.fw_plugin_device USING btree (framework_node_id) WHERE (framework_node_id IS NOT NULL);


--
-- Name: ux_fw_plugin_organization_data_scope_active_member; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_plugin_organization_data_scope_active_member ON public.fw_plugin_organization_data_scope USING btree (member_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ux_fw_plugin_organization_member_active_pair; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_plugin_organization_member_active_pair ON public.fw_plugin_organization_member USING btree (human_ref, unit_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: ux_fw_plugin_organization_unit_framework_node; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_plugin_organization_unit_framework_node ON public.fw_plugin_organization_unit USING btree (framework_node_id) WHERE (framework_node_id IS NOT NULL);


--
-- Name: ux_fw_plugin_payment_account_framework_node; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_plugin_payment_account_framework_node ON public.fw_plugin_payment_account USING btree (framework_node_id) WHERE (framework_node_id IS NOT NULL);


--
-- Name: ux_fw_plugin_storage_provider_default_per_app; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_fw_plugin_storage_provider_default_per_app ON public.fw_plugin_storage_provider USING btree (COALESCE(owner_app_code, ''::character varying)) WHERE ((is_default = true) AND ((status)::text = 'ACTIVE'::text));


--
-- Name: fw_auth_oauth_access_token fk_fw_auth_oauth_access_grant_binding; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fk_fw_auth_oauth_access_grant_binding FOREIGN KEY (grant_id, client_id, human_node_id, human_session_id, resource_uri) REFERENCES public.fw_auth_oauth_grant(id, client_id, human_node_id, human_session_id, resource_uri);


--
-- Name: fw_auth_oauth_authorization_code fk_fw_auth_oauth_code_grant_binding; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fk_fw_auth_oauth_code_grant_binding FOREIGN KEY (grant_id, client_id, resource_uri) REFERENCES public.fw_auth_oauth_grant(id, client_id, resource_uri);


--
-- Name: fw_auth_oauth_refresh_token fk_fw_auth_oauth_refresh_grant_binding; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fk_fw_auth_oauth_refresh_grant_binding FOREIGN KEY (grant_id, client_id, human_node_id, human_session_id) REFERENCES public.fw_auth_oauth_grant(id, client_id, human_node_id, human_session_id);


--
-- Name: fw_node_relation fk_fw_node_relation_source_node_type; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_relation
    ADD CONSTRAINT fk_fw_node_relation_source_node_type FOREIGN KEY (source_node_type_id) REFERENCES public.fw_node_type(id);


--
-- Name: fw_platform_role_catalog_entry fk_fw_platform_role_catalog_node; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_platform_role_catalog_entry
    ADD CONSTRAINT fk_fw_platform_role_catalog_node FOREIGN KEY (role_node_id) REFERENCES public.fw_node(id) ON DELETE RESTRICT;


--
-- Name: fw_plugin_ai_invocation fk_fw_plugin_ai_invocation_model; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_ai_invocation
    ADD CONSTRAINT fk_fw_plugin_ai_invocation_model FOREIGN KEY (owner_app_code, model_id) REFERENCES public.fw_plugin_ai_model(owner_app_code, model_id);


--
-- Name: fw_plugin_device_command fk_fw_plugin_device_command_device; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_device_command
    ADD CONSTRAINT fk_fw_plugin_device_command_device FOREIGN KEY (owner_app_code, device_id) REFERENCES public.fw_plugin_device(owner_app_code, device_id);


--
-- Name: fw_plugin_device_use fk_fw_plugin_device_use_device; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_device_use
    ADD CONSTRAINT fk_fw_plugin_device_use_device FOREIGN KEY (owner_app_code, device_id) REFERENCES public.fw_plugin_device(owner_app_code, device_id);


--
-- Name: fw_plugin_integration_sync_job fk_fw_plugin_integration_sync_connection; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_sync_job
    ADD CONSTRAINT fk_fw_plugin_integration_sync_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);


--
-- Name: fw_plugin_integration_sync_mapping fk_fw_plugin_integration_sync_mapping_connection; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_sync_mapping
    ADD CONSTRAINT fk_fw_plugin_integration_sync_mapping_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);


--
-- Name: fw_plugin_integration_sync_resource fk_fw_plugin_integration_sync_resource_connection; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_sync_resource
    ADD CONSTRAINT fk_fw_plugin_integration_sync_resource_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);


--
-- Name: fw_plugin_integration_webhook_event fk_fw_plugin_integration_webhook_connection; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_integration_webhook_event
    ADD CONSTRAINT fk_fw_plugin_integration_webhook_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);


--
-- Name: fw_plugin_messaging_inbox fk_fw_plugin_messaging_inbox_message; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_inbox
    ADD CONSTRAINT fk_fw_plugin_messaging_inbox_message FOREIGN KEY (owner_app_code, message_id) REFERENCES public.fw_plugin_messaging_message(owner_app_code, message_id);


--
-- Name: fw_plugin_messaging_message fk_fw_plugin_messaging_message_channel; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_message
    ADD CONSTRAINT fk_fw_plugin_messaging_message_channel FOREIGN KEY (owner_app_code, channel_id) REFERENCES public.fw_plugin_messaging_channel(owner_app_code, channel_id);


--
-- Name: fw_plugin_messaging_receipt fk_fw_plugin_messaging_receipt_message; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_messaging_receipt
    ADD CONSTRAINT fk_fw_plugin_messaging_receipt_message FOREIGN KEY (owner_app_code, message_id) REFERENCES public.fw_plugin_messaging_message(owner_app_code, message_id);


--
-- Name: fw_plugin_organization_data_scope fk_fw_plugin_organization_data_scope_member; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_organization_data_scope
    ADD CONSTRAINT fk_fw_plugin_organization_data_scope_member FOREIGN KEY (member_id) REFERENCES public.fw_plugin_organization_member(member_id);


--
-- Name: fw_plugin_organization_member fk_fw_plugin_organization_member_unit; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_organization_member
    ADD CONSTRAINT fk_fw_plugin_organization_member_unit FOREIGN KEY (unit_id) REFERENCES public.fw_plugin_organization_unit(unit_id);


--
-- Name: fw_plugin_organization_unit fk_fw_plugin_organization_unit_parent; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_organization_unit
    ADD CONSTRAINT fk_fw_plugin_organization_unit_parent FOREIGN KEY (parent_unit_id) REFERENCES public.fw_plugin_organization_unit(unit_id);


--
-- Name: fw_plugin_payment_order fk_fw_plugin_payment_order_account; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_payment_order
    ADD CONSTRAINT fk_fw_plugin_payment_order_account FOREIGN KEY (owner_app_code, account_id) REFERENCES public.fw_plugin_payment_account(owner_app_code, account_id);


--
-- Name: fw_plugin_payment_refund fk_fw_plugin_payment_refund_order; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_payment_refund
    ADD CONSTRAINT fk_fw_plugin_payment_refund_order FOREIGN KEY (owner_app_code, order_id) REFERENCES public.fw_plugin_payment_order(owner_app_code, order_id);


--
-- Name: fw_plugin_reporting_export fk_fw_plugin_reporting_export_report; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_reporting_export
    ADD CONSTRAINT fk_fw_plugin_reporting_export_report FOREIGN KEY (owner_app_code, report_id) REFERENCES public.fw_plugin_reporting_report(owner_app_code, report_id);


--
-- Name: fw_plugin_scheduler_run fk_fw_plugin_scheduler_run_job; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_scheduler_run
    ADD CONSTRAINT fk_fw_plugin_scheduler_run_job FOREIGN KEY (owner_app_code, job_id) REFERENCES public.fw_plugin_scheduler_job(owner_app_code, job_id);


--
-- Name: fw_plugin_search_document fk_fw_plugin_search_document_index; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_search_document
    ADD CONSTRAINT fk_fw_plugin_search_document_index FOREIGN KEY (owner_app_code, index_id) REFERENCES public.fw_plugin_search_index(owner_app_code, index_id);


--
-- Name: fw_plugin_search_query fk_fw_plugin_search_query_index; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_search_query
    ADD CONSTRAINT fk_fw_plugin_search_query_index FOREIGN KEY (owner_app_code, index_id) REFERENCES public.fw_plugin_search_index(owner_app_code, index_id);


--
-- Name: fw_plugin_workflow_instance fk_fw_plugin_workflow_instance_definition; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_instance
    ADD CONSTRAINT fk_fw_plugin_workflow_instance_definition FOREIGN KEY (owner_app_code, definition_id) REFERENCES public.fw_plugin_workflow_definition(owner_app_code, definition_id);


--
-- Name: fw_plugin_workflow_step fk_fw_plugin_workflow_step_instance; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_step
    ADD CONSTRAINT fk_fw_plugin_workflow_step_instance FOREIGN KEY (owner_app_code, instance_id) REFERENCES public.fw_plugin_workflow_instance(owner_app_code, instance_id);


--
-- Name: fw_plugin_workflow_task fk_fw_plugin_workflow_task_instance; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_plugin_workflow_task
    ADD CONSTRAINT fk_fw_plugin_workflow_task_instance FOREIGN KEY (owner_app_code, instance_id) REFERENCES public.fw_plugin_workflow_instance(owner_app_code, instance_id);


--
-- Name: fw_secret_material fk_fw_secret_material_ref; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_secret_material
    ADD CONSTRAINT fk_fw_secret_material_ref FOREIGN KEY (ref_id) REFERENCES public.fw_secret_ref(ref_id) ON DELETE CASCADE;


--
-- Name: fw_app_action_request_review fw_app_action_request_review_grant_relation_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_grant_relation_id_fkey FOREIGN KEY (grant_relation_id) REFERENCES public.fw_node_relation(id);


--
-- Name: fw_app_action_request_review fw_app_action_request_review_request_relation_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_request_relation_id_fkey FOREIGN KEY (request_relation_id) REFERENCES public.fw_node_relation(id);


--
-- Name: fw_app_action_request_review fw_app_action_request_review_reviewed_by_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_reviewed_by_human_node_id_fkey FOREIGN KEY (reviewed_by_human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_asserti_oauth_access_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_asserti_oauth_access_token_id_fkey FOREIGN KEY (oauth_access_token_id) REFERENCES public.fw_auth_oauth_access_token(id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_human_credential_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_human_credential_id_fkey FOREIGN KEY (human_credential_id) REFERENCES public.fw_auth_human_credential(id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_human_session_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_human_session_id_fkey FOREIGN KEY (human_session_id) REFERENCES public.fw_auth_human_session(id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_oauth_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_oauth_client_id_fkey FOREIGN KEY (oauth_client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_gate_delegated_human_assertion fw_auth_gate_delegated_human_assertion_service_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_gate_delegated_human_assertion
    ADD CONSTRAINT fw_auth_gate_delegated_human_assertion_service_node_id_fkey FOREIGN KEY (service_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_credential_audit_event fw_auth_human_credential_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_credential_audit_event fw_auth_human_credential_audit_event_credential_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_credential_id_fkey FOREIGN KEY (credential_id) REFERENCES public.fw_auth_human_credential(id);


--
-- Name: fw_auth_human_credential_audit_event fw_auth_human_credential_audit_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_credential_audit_event
    ADD CONSTRAINT fw_auth_human_credential_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_refresh_token_audit_event fw_auth_human_refresh_token_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_refresh_token_audit_event fw_auth_human_refresh_token_audit_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_refresh_token_audit_event fw_auth_human_refresh_token_audit_event_related_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_related_token_id_fkey FOREIGN KEY (related_token_id) REFERENCES public.fw_auth_human_refresh_token(id);


--
-- Name: fw_auth_human_refresh_token_audit_event fw_auth_human_refresh_token_audit_event_session_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_session_id_fkey FOREIGN KEY (session_id) REFERENCES public.fw_auth_human_session(id);


--
-- Name: fw_auth_human_refresh_token_audit_event fw_auth_human_refresh_token_audit_event_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_human_refresh_token_audit_event_token_id_fkey FOREIGN KEY (token_id) REFERENCES public.fw_auth_human_refresh_token(id);


--
-- Name: fw_auth_human_session_audit_event fw_auth_human_session_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_session_audit_event fw_auth_human_session_audit_event_credential_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_credential_id_fkey FOREIGN KEY (credential_id) REFERENCES public.fw_auth_human_credential(id);


--
-- Name: fw_auth_human_session_audit_event fw_auth_human_session_audit_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_human_session_audit_event fw_auth_human_session_audit_event_session_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_human_session_audit_event
    ADD CONSTRAINT fw_auth_human_session_audit_event_session_id_fkey FOREIGN KEY (session_id) REFERENCES public.fw_auth_human_session(id);


--
-- Name: fw_auth_oauth_access_token fw_auth_oauth_access_token_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_access_token fw_auth_oauth_access_token_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_access_token
    ADD CONSTRAINT fw_auth_oauth_access_token_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_oauth_authorization_code fw_auth_oauth_authorization_code_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_authorization_code fw_auth_oauth_authorization_code_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_authorization_code
    ADD CONSTRAINT fw_auth_oauth_authorization_code_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_oauth_client_audit_event fw_auth_oauth_client_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_client_audit_event
    ADD CONSTRAINT fw_auth_oauth_client_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_oauth_client_audit_event fw_auth_oauth_client_audit_event_client_record_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_client_audit_event
    ADD CONSTRAINT fw_auth_oauth_client_audit_event_client_record_id_fkey FOREIGN KEY (client_record_id) REFERENCES public.fw_auth_oauth_client(id);


--
-- Name: fw_auth_oauth_code_exchange_audit_event fw_auth_oauth_code_exchange_audit_ev_authorization_code_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_code_exchange_audit_event
    ADD CONSTRAINT fw_auth_oauth_code_exchange_audit_ev_authorization_code_id_fkey FOREIGN KEY (authorization_code_id) REFERENCES public.fw_auth_oauth_authorization_code(id);


--
-- Name: fw_auth_oauth_code_exchange_audit_event fw_auth_oauth_code_exchange_audit_event_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_code_exchange_audit_event
    ADD CONSTRAINT fw_auth_oauth_code_exchange_audit_event_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_oauth_dynamic_registration_attempt fw_auth_oauth_dynamic_registration_attemp_client_record_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_dynamic_registration_attempt
    ADD CONSTRAINT fw_auth_oauth_dynamic_registration_attemp_client_record_id_fkey FOREIGN KEY (client_record_id) REFERENCES public.fw_auth_oauth_client(id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_actor_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_actor_client_id_fkey FOREIGN KEY (actor_client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_human_session_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_human_session_id_fkey FOREIGN KEY (human_session_id) REFERENCES public.fw_auth_human_session(id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_trigger_access_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_trigger_access_token_id_fkey FOREIGN KEY (trigger_access_token_id) REFERENCES public.fw_auth_oauth_access_token(id);


--
-- Name: fw_auth_oauth_grant_audit_event fw_auth_oauth_grant_audit_event_trigger_refresh_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant_audit_event
    ADD CONSTRAINT fw_auth_oauth_grant_audit_event_trigger_refresh_token_id_fkey FOREIGN KEY (trigger_refresh_token_id) REFERENCES public.fw_auth_oauth_refresh_token(id);


--
-- Name: fw_auth_oauth_grant fw_auth_oauth_grant_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_grant
    ADD CONSTRAINT fw_auth_oauth_grant_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_pending_authorization fw_auth_oauth_pending_authorization_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_pending_authorization
    ADD CONSTRAINT fw_auth_oauth_pending_authorization_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audi_previous_refresh_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audi_previous_refresh_token_id_fkey FOREIGN KEY (previous_refresh_token_id) REFERENCES public.fw_auth_oauth_refresh_token(id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audit_event_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audit_event_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audit_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audit_event_human_session_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_human_session_id_fkey FOREIGN KEY (human_session_id) REFERENCES public.fw_auth_human_session(id);


--
-- Name: fw_auth_oauth_refresh_token_audit_event fw_auth_oauth_refresh_token_audit_event_refresh_token_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token_audit_event
    ADD CONSTRAINT fw_auth_oauth_refresh_token_audit_event_refresh_token_id_fkey FOREIGN KEY (refresh_token_id) REFERENCES public.fw_auth_oauth_refresh_token(id);


--
-- Name: fw_auth_oauth_refresh_token fw_auth_oauth_refresh_token_client_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_client_id_fkey FOREIGN KEY (client_id) REFERENCES public.fw_auth_oauth_client(client_id);


--
-- Name: fw_auth_oauth_refresh_token fw_auth_oauth_refresh_token_grant_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_grant_id_fkey FOREIGN KEY (grant_id) REFERENCES public.fw_auth_oauth_grant(id);


--
-- Name: fw_auth_oauth_refresh_token fw_auth_oauth_refresh_token_replaced_by_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_oauth_refresh_token
    ADD CONSTRAINT fw_auth_oauth_refresh_token_replaced_by_id_fkey FOREIGN KEY (replaced_by_id) REFERENCES public.fw_auth_oauth_refresh_token(id);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_eve_related_credential_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_eve_related_credential_id_fkey FOREIGN KEY (related_credential_id) REFERENCES public.fw_auth_client_credential(id);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_event_app_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_app_node_id_fkey FOREIGN KEY (app_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_event_credential_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_credential_id_fkey FOREIGN KEY (credential_id) REFERENCES public.fw_auth_client_credential(id);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_event_identity_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_identity_node_id_fkey FOREIGN KEY (identity_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_auth_service_credential_audit_event fw_auth_service_credential_audit_event_instance_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_auth_service_credential_audit_event
    ADD CONSTRAINT fw_auth_service_credential_audit_event_instance_node_id_fkey FOREIGN KEY (instance_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_authz_decision_event fw_authz_decision_event_app_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_app_node_id_fkey FOREIGN KEY (app_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_authz_decision_event fw_authz_decision_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_authz_decision_event fw_authz_decision_event_service_identity_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_service_identity_node_id_fkey FOREIGN KEY (service_identity_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_authz_decision_event fw_authz_decision_event_target_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_target_node_id_fkey FOREIGN KEY (target_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_node_relation_audit_event fw_node_relation_audit_event_actor_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_node_relation_audit_event fw_node_relation_audit_event_declared_by_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_declared_by_node_id_fkey FOREIGN KEY (declared_by_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_node_relation_audit_event fw_node_relation_audit_event_relation_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_relation_id_fkey FOREIGN KEY (relation_id) REFERENCES public.fw_node_relation(id);


--
-- Name: fw_platform_bootstrap_state fw_platform_bootstrap_state_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_platform_bootstrap_state
    ADD CONSTRAINT fw_platform_bootstrap_state_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);


--
-- Name: fw_runtime_event fw_runtime_event_app_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_app_node_id_fkey FOREIGN KEY (app_node_id) REFERENCES public.fw_node(id) ON DELETE SET NULL;


--
-- Name: fw_runtime_event fw_runtime_event_human_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id) ON DELETE SET NULL;


--
-- Name: fw_runtime_event fw_runtime_event_service_identity_node_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_service_identity_node_id_fkey FOREIGN KEY (service_identity_node_id) REFERENCES public.fw_node(id) ON DELETE SET NULL;


--
-- PostgreSQL database dump complete
--


