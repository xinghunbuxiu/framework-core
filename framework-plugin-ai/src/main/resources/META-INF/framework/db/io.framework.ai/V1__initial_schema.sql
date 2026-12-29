-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_ai_invocation
    ADD CONSTRAINT pk_fw_plugin_ai_invocation PRIMARY KEY (owner_app_code, invocation_id);
ALTER TABLE ONLY public.fw_plugin_ai_model
    ADD CONSTRAINT pk_fw_plugin_ai_model PRIMARY KEY (owner_app_code, model_id);
CREATE INDEX ix_fw_plugin_ai_invocation_accepted ON public.fw_plugin_ai_invocation USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_ai_invocation_model ON public.fw_plugin_ai_invocation USING btree (model_id, created_at);
CREATE INDEX ix_fw_plugin_ai_invocation_owner_accepted ON public.fw_plugin_ai_invocation USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_ai_model_active ON public.fw_plugin_ai_model USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_ai_model_id ON public.fw_plugin_ai_model USING btree (model_id);
CREATE INDEX ix_fw_plugin_ai_model_owner_active ON public.fw_plugin_ai_model USING btree (owner_app_code, status);
ALTER TABLE ONLY public.fw_plugin_ai_invocation
    ADD CONSTRAINT fk_fw_plugin_ai_invocation_model FOREIGN KEY (owner_app_code, model_id) REFERENCES public.fw_plugin_ai_model(owner_app_code, model_id);
