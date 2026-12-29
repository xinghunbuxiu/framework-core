-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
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
ALTER TABLE ONLY public.fw_plugin_reporting_export
    ADD CONSTRAINT pk_fw_plugin_reporting_export PRIMARY KEY (owner_app_code, export_id);
ALTER TABLE ONLY public.fw_plugin_reporting_report
    ADD CONSTRAINT pk_fw_plugin_reporting_report PRIMARY KEY (owner_app_code, report_id);
CREATE INDEX ix_fw_plugin_reporting_export_accepted ON public.fw_plugin_reporting_export USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_reporting_export_owner_accepted ON public.fw_plugin_reporting_export USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_reporting_export_report ON public.fw_plugin_reporting_export USING btree (report_id, created_at);
CREATE INDEX ix_fw_plugin_reporting_report_active ON public.fw_plugin_reporting_report USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_reporting_report_owner_active ON public.fw_plugin_reporting_report USING btree (owner_app_code, status);
ALTER TABLE ONLY public.fw_plugin_reporting_export
    ADD CONSTRAINT fk_fw_plugin_reporting_export_report FOREIGN KEY (owner_app_code, report_id) REFERENCES public.fw_plugin_reporting_report(owner_app_code, report_id);
