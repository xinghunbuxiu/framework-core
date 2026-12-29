-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_scheduler_job
    ADD CONSTRAINT pk_fw_plugin_scheduler_job PRIMARY KEY (owner_app_code, job_id);
ALTER TABLE ONLY public.fw_plugin_scheduler_run
    ADD CONSTRAINT pk_fw_plugin_scheduler_run PRIMARY KEY (owner_app_code, run_id);
CREATE INDEX ix_fw_plugin_scheduler_job_active ON public.fw_plugin_scheduler_job USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_scheduler_job_id ON public.fw_plugin_scheduler_job USING btree (job_id);
CREATE INDEX ix_fw_plugin_scheduler_job_owner_active ON public.fw_plugin_scheduler_job USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_scheduler_run_job_started ON public.fw_plugin_scheduler_run USING btree (job_id, started_at DESC);
CREATE INDEX ix_fw_plugin_scheduler_run_owner_job_started ON public.fw_plugin_scheduler_run USING btree (owner_app_code, job_id, started_at DESC);
ALTER TABLE ONLY public.fw_plugin_scheduler_run
    ADD CONSTRAINT fk_fw_plugin_scheduler_run_job FOREIGN KEY (owner_app_code, job_id) REFERENCES public.fw_plugin_scheduler_job(owner_app_code, job_id);
