-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_device
    ADD CONSTRAINT pk_fw_plugin_device PRIMARY KEY (owner_app_code, device_id);
ALTER TABLE ONLY public.fw_plugin_device_command
    ADD CONSTRAINT pk_fw_plugin_device_command PRIMARY KEY (owner_app_code, command_id);
ALTER TABLE ONLY public.fw_plugin_device_use
    ADD CONSTRAINT pk_fw_plugin_device_use PRIMARY KEY (owner_app_code, scope_ref, device_id);
CREATE INDEX ix_fw_plugin_device_active ON public.fw_plugin_device USING btree (device_kind, status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_device_command_accepted ON public.fw_plugin_device_command USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_device_command_device_status ON public.fw_plugin_device_command USING btree (device_id, status, created_at);
CREATE INDEX ix_fw_plugin_device_command_dispatched ON public.fw_plugin_device_command USING btree (status, updated_at) WHERE ((status)::text = 'DISPATCHED'::text);
CREATE INDEX ix_fw_plugin_device_command_owner_accepted ON public.fw_plugin_device_command USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_device_id ON public.fw_plugin_device USING btree (device_id);
CREATE INDEX ix_fw_plugin_device_owner_active ON public.fw_plugin_device USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_device_presence ON public.fw_plugin_device USING btree (presence, last_seen_at) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_device_use_owner_scope ON public.fw_plugin_device_use USING btree (owner_app_code, scope_ref, status);
CREATE INDEX ix_fw_plugin_device_use_relation ON public.fw_plugin_device_use USING btree (relation_id) WHERE (relation_id IS NOT NULL);
CREATE INDEX ix_fw_plugin_device_use_scope ON public.fw_plugin_device_use USING btree (scope_ref, status);
CREATE UNIQUE INDEX ux_fw_plugin_device_framework_node ON public.fw_plugin_device USING btree (framework_node_id) WHERE (framework_node_id IS NOT NULL);
ALTER TABLE ONLY public.fw_plugin_device_command
    ADD CONSTRAINT fk_fw_plugin_device_command_device FOREIGN KEY (owner_app_code, device_id) REFERENCES public.fw_plugin_device(owner_app_code, device_id);
ALTER TABLE ONLY public.fw_plugin_device_use
    ADD CONSTRAINT fk_fw_plugin_device_use_device FOREIGN KEY (owner_app_code, device_id) REFERENCES public.fw_plugin_device(owner_app_code, device_id);
