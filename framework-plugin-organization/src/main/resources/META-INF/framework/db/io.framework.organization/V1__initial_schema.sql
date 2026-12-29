-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_organization_data_scope
    ADD CONSTRAINT pk_fw_plugin_organization_data_scope PRIMARY KEY (scope_id);
ALTER TABLE ONLY public.fw_plugin_organization_member
    ADD CONSTRAINT pk_fw_plugin_organization_member PRIMARY KEY (member_id);
ALTER TABLE ONLY public.fw_plugin_organization_unit
    ADD CONSTRAINT pk_fw_plugin_organization_unit PRIMARY KEY (unit_id);
CREATE INDEX ix_fw_plugin_organization_member_human ON public.fw_plugin_organization_member USING btree (human_ref, status);
CREATE INDEX ix_fw_plugin_organization_unit_kind ON public.fw_plugin_organization_unit USING btree (unit_kind, status);
CREATE INDEX ix_fw_plugin_organization_unit_parent ON public.fw_plugin_organization_unit USING btree (parent_unit_id, status);
CREATE UNIQUE INDEX ux_fw_plugin_organization_data_scope_active_member ON public.fw_plugin_organization_data_scope USING btree (member_id) WHERE ((status)::text = 'ACTIVE'::text);
CREATE UNIQUE INDEX ux_fw_plugin_organization_member_active_pair ON public.fw_plugin_organization_member USING btree (human_ref, unit_id) WHERE ((status)::text = 'ACTIVE'::text);
CREATE UNIQUE INDEX ux_fw_plugin_organization_unit_framework_node ON public.fw_plugin_organization_unit USING btree (framework_node_id) WHERE (framework_node_id IS NOT NULL);
ALTER TABLE ONLY public.fw_plugin_organization_data_scope
    ADD CONSTRAINT fk_fw_plugin_organization_data_scope_member FOREIGN KEY (member_id) REFERENCES public.fw_plugin_organization_member(member_id);
ALTER TABLE ONLY public.fw_plugin_organization_member
    ADD CONSTRAINT fk_fw_plugin_organization_member_unit FOREIGN KEY (unit_id) REFERENCES public.fw_plugin_organization_unit(unit_id);
ALTER TABLE ONLY public.fw_plugin_organization_unit
    ADD CONSTRAINT fk_fw_plugin_organization_unit_parent FOREIGN KEY (parent_unit_id) REFERENCES public.fw_plugin_organization_unit(unit_id);
