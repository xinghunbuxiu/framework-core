-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_workflow_definition
    ADD CONSTRAINT pk_fw_plugin_workflow_definition PRIMARY KEY (owner_app_code, definition_id);
ALTER TABLE ONLY public.fw_plugin_workflow_instance
    ADD CONSTRAINT pk_fw_plugin_workflow_instance PRIMARY KEY (owner_app_code, instance_id);
ALTER TABLE ONLY public.fw_plugin_workflow_step
    ADD CONSTRAINT pk_fw_plugin_workflow_step PRIMARY KEY (owner_app_code, step_id);
ALTER TABLE ONLY public.fw_plugin_workflow_task
    ADD CONSTRAINT pk_fw_plugin_workflow_task PRIMARY KEY (owner_app_code, task_id);
CREATE INDEX ix_fw_plugin_workflow_definition_active ON public.fw_plugin_workflow_definition USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_workflow_definition_id ON public.fw_plugin_workflow_definition USING btree (definition_id);
CREATE INDEX ix_fw_plugin_workflow_definition_owner_active ON public.fw_plugin_workflow_definition USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_workflow_instance_accepted ON public.fw_plugin_workflow_instance USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_workflow_instance_definition ON public.fw_plugin_workflow_instance USING btree (definition_id, created_at);
CREATE INDEX ix_fw_plugin_workflow_instance_owner_accepted ON public.fw_plugin_workflow_instance USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_workflow_instance_running ON public.fw_plugin_workflow_instance USING btree (status, updated_at) WHERE ((status)::text = ANY ((ARRAY['RUNNING'::character varying, 'WAITING'::character varying])::text[]));
CREATE INDEX ix_fw_plugin_workflow_step_instance ON public.fw_plugin_workflow_step USING btree (instance_id, created_at);
CREATE INDEX ix_fw_plugin_workflow_task_instance ON public.fw_plugin_workflow_task USING btree (instance_id, created_at DESC);
CREATE INDEX ix_fw_plugin_workflow_task_open ON public.fw_plugin_workflow_task USING btree (status, created_at) WHERE ((status)::text = 'OPEN'::text);
CREATE INDEX ix_fw_plugin_workflow_task_owner_open ON public.fw_plugin_workflow_task USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'OPEN'::text);
ALTER TABLE ONLY public.fw_plugin_workflow_instance
    ADD CONSTRAINT fk_fw_plugin_workflow_instance_definition FOREIGN KEY (owner_app_code, definition_id) REFERENCES public.fw_plugin_workflow_definition(owner_app_code, definition_id);
ALTER TABLE ONLY public.fw_plugin_workflow_step
    ADD CONSTRAINT fk_fw_plugin_workflow_step_instance FOREIGN KEY (owner_app_code, instance_id) REFERENCES public.fw_plugin_workflow_instance(owner_app_code, instance_id);
ALTER TABLE ONLY public.fw_plugin_workflow_task
    ADD CONSTRAINT fk_fw_plugin_workflow_task_instance FOREIGN KEY (owner_app_code, instance_id) REFERENCES public.fw_plugin_workflow_instance(owner_app_code, instance_id);
