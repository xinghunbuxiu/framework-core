-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
CREATE TABLE public.fw_plugin_event_delivery (
    delivery_id character varying(64) NOT NULL,
    event_id character varying(64) NOT NULL,
    subscription_id character varying(128) NOT NULL,
    consumer_ref character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    attempt_count integer DEFAULT 0 NOT NULL,
    last_error character varying(1000),
    CONSTRAINT ck_fw_plugin_event_delivery_attempt CHECK ((attempt_count >= 0)),
    CONSTRAINT ck_fw_plugin_event_delivery_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_event_delivery_status CHECK (((status)::text = ANY ((ARRAY['CLAIMED'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_event_outbox (
    event_id character varying(64) NOT NULL,
    event_type_id character varying(200) NOT NULL,
    payload_json jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    schema_version integer DEFAULT 1 NOT NULL,
    producer_ref character varying(200),
    occurred_at timestamp with time zone,
    correlation_id character varying(128),
    attempt_count integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    last_error character varying(1000),
    CONSTRAINT ck_fw_plugin_event_outbox_attempt CHECK ((attempt_count >= 0)),
    CONSTRAINT ck_fw_plugin_event_outbox_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_event_outbox_schema_version CHECK ((schema_version >= 1)),
    CONSTRAINT ck_fw_plugin_event_outbox_status CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_event_subscription (
    subscription_id character varying(128) NOT NULL,
    event_type_id character varying(200) NOT NULL,
    consumer_ref character varying(200) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_event_subscription_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_event_subscription_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_event_type (
    event_type_id character varying(200) NOT NULL,
    display_name character varying(200) NOT NULL,
    schema_version integer DEFAULT 1 NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    retention_days integer,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_fw_plugin_event_type_retention CHECK (((retention_days IS NULL) OR (retention_days > 0))),
    CONSTRAINT ck_fw_plugin_event_type_schema_version CHECK ((schema_version >= 1)),
    CONSTRAINT ck_fw_plugin_event_type_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);
ALTER TABLE ONLY public.fw_plugin_event_delivery
    ADD CONSTRAINT pk_fw_plugin_event_delivery PRIMARY KEY (delivery_id);
ALTER TABLE ONLY public.fw_plugin_event_outbox
    ADD CONSTRAINT pk_fw_plugin_event_outbox PRIMARY KEY (event_id);
ALTER TABLE ONLY public.fw_plugin_event_subscription
    ADD CONSTRAINT pk_fw_plugin_event_subscription PRIMARY KEY (subscription_id);
ALTER TABLE ONLY public.fw_plugin_event_type
    ADD CONSTRAINT pk_fw_plugin_event_type PRIMARY KEY (event_type_id);
ALTER TABLE ONLY public.fw_plugin_event_delivery
    ADD CONSTRAINT ux_fw_plugin_event_delivery_event_sub UNIQUE (event_id, subscription_id);
CREATE INDEX ix_fw_plugin_event_delivery_event ON public.fw_plugin_event_delivery USING btree (event_id);
CREATE INDEX ix_fw_plugin_event_outbox_failed ON public.fw_plugin_event_outbox USING btree (updated_at DESC, created_at DESC) WHERE ((status)::text = 'FAILED'::text);
CREATE INDEX ix_fw_plugin_event_outbox_pending ON public.fw_plugin_event_outbox USING btree (next_attempt_at, created_at) WHERE ((status)::text = 'PENDING'::text);
CREATE INDEX ix_fw_plugin_event_subscription_active_type ON public.fw_plugin_event_subscription USING btree (event_type_id) WHERE ((status)::text = 'ACTIVE'::text);
