-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_storage_object
    ADD CONSTRAINT pk_fw_plugin_storage_object PRIMARY KEY (owner_app_code, object_id);
ALTER TABLE ONLY public.fw_plugin_storage_provider
    ADD CONSTRAINT pk_fw_plugin_storage_provider PRIMARY KEY (owner_app_code, provider_id);
CREATE INDEX ix_fw_plugin_storage_object_owner ON public.fw_plugin_storage_object USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_storage_object_pending_expires ON public.fw_plugin_storage_object USING btree (expires_at) WHERE ((status)::text = 'PENDING'::text);
CREATE INDEX ix_fw_plugin_storage_object_provider ON public.fw_plugin_storage_object USING btree (provider_id, status);
CREATE INDEX ix_fw_plugin_storage_object_sha ON public.fw_plugin_storage_object USING btree (content_sha256);
CREATE INDEX ix_fw_plugin_storage_provider_connection ON public.fw_plugin_storage_provider USING btree (connection_id) WHERE (connection_id IS NOT NULL);
CREATE INDEX ix_fw_plugin_storage_provider_id ON public.fw_plugin_storage_provider USING btree (provider_id);
CREATE INDEX ix_fw_plugin_storage_provider_owner ON public.fw_plugin_storage_provider USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_storage_provider_status ON public.fw_plugin_storage_provider USING btree (status, provider_type);
CREATE UNIQUE INDEX ux_fw_plugin_storage_provider_default_per_app ON public.fw_plugin_storage_provider USING btree (COALESCE(owner_app_code, ''::character varying)) WHERE ((is_default = true) AND ((status)::text = 'ACTIVE'::text));
