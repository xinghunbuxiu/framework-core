-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_integration_connection
    ADD CONSTRAINT pk_fw_plugin_integration_connection PRIMARY KEY (owner_app_code, connection_id);
ALTER TABLE ONLY public.fw_plugin_integration_sync_job
    ADD CONSTRAINT pk_fw_plugin_integration_sync_job PRIMARY KEY (owner_app_code, job_id);
ALTER TABLE ONLY public.fw_plugin_integration_sync_mapping
    ADD CONSTRAINT pk_fw_plugin_integration_sync_mapping PRIMARY KEY (owner_app_code, connection_id, resource_type);
ALTER TABLE ONLY public.fw_plugin_integration_sync_resource
    ADD CONSTRAINT pk_fw_plugin_integration_sync_resource PRIMARY KEY (owner_app_code, connection_id, resource_type);
ALTER TABLE ONLY public.fw_plugin_integration_webhook_event
    ADD CONSTRAINT pk_fw_plugin_integration_webhook_event PRIMARY KEY (owner_app_code, event_id);
CREATE INDEX ix_fw_plugin_integration_connection_connector ON public.fw_plugin_integration_connection USING btree (connector_id, status);
CREATE INDEX ix_fw_plugin_integration_connection_owner ON public.fw_plugin_integration_connection USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_integration_sync_connection_status ON public.fw_plugin_integration_sync_job USING btree (connection_id, status, created_at);
CREATE INDEX ix_fw_plugin_integration_sync_mapping_connection ON public.fw_plugin_integration_sync_mapping USING btree (connection_id, created_at);
CREATE INDEX ix_fw_plugin_integration_sync_resource_connection ON public.fw_plugin_integration_sync_resource USING btree (connection_id, created_at);
CREATE INDEX ix_fw_plugin_integration_webhook_connection_status ON public.fw_plugin_integration_webhook_event USING btree (connection_id, status, created_at);
ALTER TABLE ONLY public.fw_plugin_integration_sync_job
    ADD CONSTRAINT fk_fw_plugin_integration_sync_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);
ALTER TABLE ONLY public.fw_plugin_integration_sync_mapping
    ADD CONSTRAINT fk_fw_plugin_integration_sync_mapping_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);
ALTER TABLE ONLY public.fw_plugin_integration_sync_resource
    ADD CONSTRAINT fk_fw_plugin_integration_sync_resource_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);
ALTER TABLE ONLY public.fw_plugin_integration_webhook_event
    ADD CONSTRAINT fk_fw_plugin_integration_webhook_connection FOREIGN KEY (owner_app_code, connection_id) REFERENCES public.fw_plugin_integration_connection(owner_app_code, connection_id);
