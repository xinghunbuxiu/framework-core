-- New platform lineage: Node/identity/authorization/runtime infrastructure only.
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
CREATE TABLE public.fw_node_attr (
    node_id uuid NOT NULL,
    attributes jsonb DEFAULT '{}'::jsonb NOT NULL,
    version bigint DEFAULT 1 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_node_attr_attributes_object CHECK ((jsonb_typeof(attributes) = 'object'::text)),
    CONSTRAINT ck_fw_node_attr_version CHECK ((version > 0))
);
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
CREATE TABLE public.fw_platform_bootstrap_state (
    state_key character varying(64) NOT NULL,
    status character varying(16) NOT NULL,
    human_node_id uuid,
    completed_at timestamp with time zone,
    CONSTRAINT ck_fw_platform_bootstrap_state_key CHECK (((state_key)::text = 'INITIAL_ADMINISTRATOR'::text)),
    CONSTRAINT ck_fw_platform_bootstrap_state_status CHECK (((((status)::text = 'PENDING'::text) AND (human_node_id IS NULL) AND (completed_at IS NULL)) OR (((status)::text = 'COMPLETED'::text) AND (human_node_id IS NOT NULL) AND (completed_at IS NOT NULL))))
);
CREATE TABLE public.fw_platform_role_catalog_entry (
    role_key character varying(80) NOT NULL,
    role_node_id uuid NOT NULL,
    catalog_version integer NOT NULL,
    CONSTRAINT ck_fw_platform_role_catalog_key CHECK (((role_key)::text ~ '^[a-z][a-z0-9-]{1,79}$'::text)),
    CONSTRAINT ck_fw_platform_role_catalog_version CHECK ((catalog_version > 0))
);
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
ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_grant_relation_id_key UNIQUE (grant_relation_id);
ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_pkey PRIMARY KEY (request_relation_id);
ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_node_attr
    ADD CONSTRAINT fw_node_attr_pkey PRIMARY KEY (node_id);
ALTER TABLE ONLY public.fw_node
    ADD CONSTRAINT fw_node_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_node_relation
    ADD CONSTRAINT fw_node_relation_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_node_type
    ADD CONSTRAINT fw_node_type_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_platform_bootstrap_state
    ADD CONSTRAINT fw_platform_bootstrap_state_pkey PRIMARY KEY (state_key);
ALTER TABLE ONLY public.fw_platform_role_catalog_entry
    ADD CONSTRAINT fw_platform_role_catalog_entry_pkey PRIMARY KEY (role_key);
ALTER TABLE ONLY public.fw_platform_role_catalog_entry
    ADD CONSTRAINT fw_platform_role_catalog_entry_role_node_id_key UNIQUE (role_node_id);
ALTER TABLE ONLY public.fw_plugin_installation
    ADD CONSTRAINT fw_plugin_installation_pkey PRIMARY KEY (plugin_id);
ALTER TABLE ONLY public.fw_plugin_service_grant
    ADD CONSTRAINT fw_plugin_service_grant_pkey PRIMARY KEY (plugin_id, service_id);
ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_pkey PRIMARY KEY (id);
ALTER TABLE ONLY public.fw_plugin_node_binding
    ADD CONSTRAINT pk_fw_plugin_node_binding PRIMARY KEY (plugin_id, contribution_key);
ALTER TABLE ONLY public.fw_plugin_publisher_key
    ADD CONSTRAINT pk_fw_plugin_publisher_key PRIMARY KEY (key_id);
ALTER TABLE ONLY public.fw_secret_material
    ADD CONSTRAINT pk_fw_secret_material PRIMARY KEY (ref_id);
ALTER TABLE ONLY public.fw_secret_ref
    ADD CONSTRAINT pk_fw_secret_ref PRIMARY KEY (ref_id);
ALTER TABLE ONLY public.fw_node_type
    ADD CONSTRAINT uq_fw_node_type_namespace_code UNIQUE (namespace, code);
ALTER TABLE ONLY public.fw_plugin_node_binding
    ADD CONSTRAINT uq_fw_plugin_node_binding_node UNIQUE (node_id);
ALTER TABLE ONLY public.fw_plugin_publisher_key
    ADD CONSTRAINT uq_fw_plugin_publisher_key_material UNIQUE (public_key_ed25519);
CREATE INDEX idx_fw_app_action_request_review_human_time ON public.fw_app_action_request_review USING btree (reviewed_by_human_node_id, reviewed_at DESC);
CREATE INDEX idx_fw_authz_decision_app_time ON public.fw_authz_decision_event USING btree (app_node_id, evaluated_at DESC, id) WHERE (app_node_id IS NOT NULL);
CREATE INDEX idx_fw_authz_decision_correlation ON public.fw_authz_decision_event USING btree (correlation_id) WHERE (correlation_id IS NOT NULL);
CREATE INDEX idx_fw_authz_decision_human_time ON public.fw_authz_decision_event USING btree (human_node_id, evaluated_at DESC, id) WHERE (human_node_id IS NOT NULL);
CREATE INDEX idx_fw_authz_decision_target_time ON public.fw_authz_decision_event USING btree (target_node_id, action_id, evaluated_at DESC, id);
CREATE INDEX idx_fw_node_relation_audit_actor_time ON public.fw_node_relation_audit_event USING btree (actor_node_id, occurred_at DESC, id);
CREATE INDEX idx_fw_node_relation_audit_relation_time ON public.fw_node_relation_audit_event USING btree (relation_id, occurred_at DESC, id);
CREATE INDEX idx_fw_runtime_event_app_time ON public.fw_runtime_event USING btree (app_node_id, occurred_at DESC, id) WHERE (app_node_id IS NOT NULL);
CREATE INDEX idx_fw_runtime_event_correlation ON public.fw_runtime_event USING btree (correlation_id, occurred_at, id);
CREATE INDEX idx_fw_runtime_event_human_time ON public.fw_runtime_event USING btree (human_node_id, occurred_at DESC, id) WHERE (human_node_id IS NOT NULL);
CREATE INDEX idx_fw_runtime_event_type_time ON public.fw_runtime_event USING btree (event_type, occurred_at DESC, id);
CREATE INDEX ix_fw_node_owner_status ON public.fw_node USING btree (owner_node_id, status);
CREATE INDEX ix_fw_node_parent_status ON public.fw_node USING btree (parent_node_id, status) WHERE (parent_node_id IS NOT NULL);
CREATE INDEX ix_fw_node_relation_declarer_status ON public.fw_node_relation USING btree (declared_by_node_id, status);
CREATE INDEX ix_fw_node_relation_source_status ON public.fw_node_relation USING btree (source_node_id, status, relation_type);
CREATE INDEX ix_fw_node_relation_source_type_relation_status ON public.fw_node_relation USING btree (source_node_type_id, relation_type, status, source_node_id);
CREATE INDEX ix_fw_node_relation_target_status ON public.fw_node_relation USING btree (target_node_id, status, relation_type);
CREATE INDEX ix_fw_node_relation_target_type_relation_status ON public.fw_node_relation USING btree (source_node_type_id, relation_type, status, target_node_id);
CREATE INDEX ix_fw_node_type_registrar_status ON public.fw_node_type USING btree (registered_by_node_id, status);
CREATE INDEX ix_fw_node_type_status ON public.fw_node USING btree (type_id, status);
CREATE INDEX ix_fw_plugin_installation_status ON public.fw_plugin_installation USING btree (status, plugin_id);
CREATE INDEX ix_fw_plugin_node_binding_status ON public.fw_plugin_node_binding USING btree (status, plugin_id);
CREATE INDEX ix_fw_plugin_publisher_key_active ON public.fw_plugin_publisher_key USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_service_grant_status ON public.fw_plugin_service_grant USING btree (plugin_id, status, service_id);
CREATE INDEX ix_fw_secret_material_updated ON public.fw_secret_material USING btree (updated_at DESC);
CREATE INDEX ix_fw_secret_ref_owner ON public.fw_secret_ref USING btree (owner_app_code, status);
CREATE INDEX ix_fw_secret_ref_usage ON public.fw_secret_ref USING btree (usage_type, status);
CREATE UNIQUE INDEX uq_fw_node_relation_live_key ON public.fw_node_relation USING btree (uniqueness_key) WHERE ((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUSPENDED'::character varying])::text[]));
CREATE UNIQUE INDEX uq_fw_node_single_platform ON public.fw_node USING btree (type_id) WHERE (type_id = '00000000-0000-4000-8000-000000000001'::uuid);
CREATE UNIQUE INDEX ux_fw_node_attr_app_code ON public.fw_node_attr USING btree (((attributes ->> 'appCode'::text))) WHERE ((attributes ? 'appCode'::text) AND (NULLIF(btrim((attributes ->> 'appCode'::text)), ''::text) IS NOT NULL));
ALTER TABLE ONLY public.fw_node_relation
    ADD CONSTRAINT fk_fw_node_relation_source_node_type FOREIGN KEY (source_node_type_id) REFERENCES public.fw_node_type(id);
ALTER TABLE ONLY public.fw_platform_role_catalog_entry
    ADD CONSTRAINT fk_fw_platform_role_catalog_node FOREIGN KEY (role_node_id) REFERENCES public.fw_node(id) ON DELETE RESTRICT;
ALTER TABLE ONLY public.fw_secret_material
    ADD CONSTRAINT fk_fw_secret_material_ref FOREIGN KEY (ref_id) REFERENCES public.fw_secret_ref(ref_id) ON DELETE CASCADE;
ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_grant_relation_id_fkey FOREIGN KEY (grant_relation_id) REFERENCES public.fw_node_relation(id);
ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_request_relation_id_fkey FOREIGN KEY (request_relation_id) REFERENCES public.fw_node_relation(id);
ALTER TABLE ONLY public.fw_app_action_request_review
    ADD CONSTRAINT fw_app_action_request_review_reviewed_by_human_node_id_fkey FOREIGN KEY (reviewed_by_human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_app_node_id_fkey FOREIGN KEY (app_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_service_identity_node_id_fkey FOREIGN KEY (service_identity_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_authz_decision_event
    ADD CONSTRAINT fw_authz_decision_event_target_node_id_fkey FOREIGN KEY (target_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_actor_node_id_fkey FOREIGN KEY (actor_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_declared_by_node_id_fkey FOREIGN KEY (declared_by_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_node_relation_audit_event
    ADD CONSTRAINT fw_node_relation_audit_event_relation_id_fkey FOREIGN KEY (relation_id) REFERENCES public.fw_node_relation(id);
ALTER TABLE ONLY public.fw_platform_bootstrap_state
    ADD CONSTRAINT fw_platform_bootstrap_state_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id);
ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_app_node_id_fkey FOREIGN KEY (app_node_id) REFERENCES public.fw_node(id) ON DELETE SET NULL;
ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_human_node_id_fkey FOREIGN KEY (human_node_id) REFERENCES public.fw_node(id) ON DELETE SET NULL;
ALTER TABLE ONLY public.fw_runtime_event
    ADD CONSTRAINT fw_runtime_event_service_identity_node_id_fkey FOREIGN KEY (service_identity_node_id) REFERENCES public.fw_node(id) ON DELETE SET NULL;

INSERT INTO fw_platform_bootstrap_state(state_key,status) VALUES ('INITIAL_ADMINISTRATOR','PENDING');
CREATE TABLE fw_core_schema_lineage(lineage VARCHAR(16) PRIMARY KEY CHECK (lineage IN ('legacy','core','platform')));
INSERT INTO fw_core_schema_lineage(lineage) VALUES ('platform');
