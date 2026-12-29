-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_search_document
    ADD CONSTRAINT pk_fw_plugin_search_document PRIMARY KEY (owner_app_code, index_id, document_id);
ALTER TABLE ONLY public.fw_plugin_search_index
    ADD CONSTRAINT pk_fw_plugin_search_index PRIMARY KEY (owner_app_code, index_id);
ALTER TABLE ONLY public.fw_plugin_search_query
    ADD CONSTRAINT pk_fw_plugin_search_query PRIMARY KEY (owner_app_code, query_id);
CREATE INDEX ix_fw_plugin_search_document_index_updated ON public.fw_plugin_search_document USING btree (index_id, updated_at DESC);
CREATE INDEX ix_fw_plugin_search_index_active ON public.fw_plugin_search_index USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_search_index_id ON public.fw_plugin_search_index USING btree (index_id);
CREATE INDEX ix_fw_plugin_search_index_owner_active ON public.fw_plugin_search_index USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_search_query_accepted ON public.fw_plugin_search_query USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_search_query_index ON public.fw_plugin_search_query USING btree (index_id, created_at);
CREATE INDEX ix_fw_plugin_search_query_owner_accepted ON public.fw_plugin_search_query USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
ALTER TABLE ONLY public.fw_plugin_search_document
    ADD CONSTRAINT fk_fw_plugin_search_document_index FOREIGN KEY (owner_app_code, index_id) REFERENCES public.fw_plugin_search_index(owner_app_code, index_id);
ALTER TABLE ONLY public.fw_plugin_search_query
    ADD CONSTRAINT fk_fw_plugin_search_query_index FOREIGN KEY (owner_app_code, index_id) REFERENCES public.fw_plugin_search_index(owner_app_code, index_id);
