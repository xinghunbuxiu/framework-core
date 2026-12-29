-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
CREATE TABLE public.fw_plugin_messaging_channel (
    channel_id character varying(128) NOT NULL,
    channel_kind character varying(16) NOT NULL,
    display_name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_messaging_channel_kind CHECK (((channel_kind)::text = ANY ((ARRAY['EMAIL'::character varying, 'SMS'::character varying, 'IN_APP'::character varying, 'PUSH'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_messaging_channel_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_messaging_channel_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_messaging_inbox (
    inbox_id character varying(64) NOT NULL,
    message_id character varying(64) NOT NULL,
    recipient_ref character varying(200) NOT NULL,
    subject character varying(500),
    body_json jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL
);
CREATE TABLE public.fw_plugin_messaging_message (
    message_id character varying(64) NOT NULL,
    channel_id character varying(128) NOT NULL,
    recipient_ref character varying(200) NOT NULL,
    subject character varying(500),
    body_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    provider_ref character varying(64),
    provider_message_id character varying(128),
    last_error character varying(1000),
    locked_until timestamp with time zone,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_messaging_message_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_messaging_message_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'SENDING'::character varying, 'SENT'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_messaging_receipt (
    receipt_id character varying(64) NOT NULL,
    message_id character varying(64) NOT NULL,
    provider_ref character varying(64) NOT NULL,
    outcome character varying(16) NOT NULL,
    provider_message_id character varying(128),
    raw_payload_json jsonb,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_messaging_receipt_outcome CHECK (((outcome)::text = ANY ((ARRAY['SENT'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying, 'UNKNOWN'::character varying, 'BOUNCED'::character varying])::text[])))
);
ALTER TABLE ONLY public.fw_plugin_messaging_channel
    ADD CONSTRAINT pk_fw_plugin_messaging_channel PRIMARY KEY (owner_app_code, channel_id);
ALTER TABLE ONLY public.fw_plugin_messaging_inbox
    ADD CONSTRAINT pk_fw_plugin_messaging_inbox PRIMARY KEY (owner_app_code, inbox_id);
ALTER TABLE ONLY public.fw_plugin_messaging_message
    ADD CONSTRAINT pk_fw_plugin_messaging_message PRIMARY KEY (owner_app_code, message_id);
ALTER TABLE ONLY public.fw_plugin_messaging_receipt
    ADD CONSTRAINT pk_fw_plugin_messaging_receipt PRIMARY KEY (owner_app_code, receipt_id);
ALTER TABLE ONLY public.fw_plugin_messaging_inbox
    ADD CONSTRAINT uq_fw_plugin_messaging_inbox_message UNIQUE (owner_app_code, message_id);
ALTER TABLE ONLY public.fw_plugin_messaging_receipt
    ADD CONSTRAINT uq_fw_plugin_messaging_receipt_idempotent UNIQUE (owner_app_code, message_id, provider_ref, outcome);
CREATE INDEX ix_fw_plugin_messaging_channel_active ON public.fw_plugin_messaging_channel USING btree (status) WHERE ((status)::text = 'ACTIVE'::text);
CREATE INDEX ix_fw_plugin_messaging_channel_id ON public.fw_plugin_messaging_channel USING btree (channel_id);
CREATE INDEX ix_fw_plugin_messaging_channel_owner_active ON public.fw_plugin_messaging_channel USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_messaging_inbox_recipient ON public.fw_plugin_messaging_inbox USING btree (recipient_ref, created_at DESC);
CREATE INDEX ix_fw_plugin_messaging_message_accepted ON public.fw_plugin_messaging_message USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_messaging_message_channel ON public.fw_plugin_messaging_message USING btree (channel_id, created_at);
CREATE INDEX ix_fw_plugin_messaging_message_dead ON public.fw_plugin_messaging_message USING btree (updated_at DESC, created_at DESC) WHERE ((status)::text = ANY (ARRAY['FAILED'::text, 'UNKNOWN'::text]));
CREATE INDEX ix_fw_plugin_messaging_message_owner_accepted ON public.fw_plugin_messaging_message USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_messaging_receipt_message ON public.fw_plugin_messaging_receipt USING btree (message_id, created_at DESC);
ALTER TABLE ONLY public.fw_plugin_messaging_inbox
    ADD CONSTRAINT fk_fw_plugin_messaging_inbox_message FOREIGN KEY (owner_app_code, message_id) REFERENCES public.fw_plugin_messaging_message(owner_app_code, message_id);
ALTER TABLE ONLY public.fw_plugin_messaging_message
    ADD CONSTRAINT fk_fw_plugin_messaging_message_channel FOREIGN KEY (owner_app_code, channel_id) REFERENCES public.fw_plugin_messaging_channel(owner_app_code, channel_id);
ALTER TABLE ONLY public.fw_plugin_messaging_receipt
    ADD CONSTRAINT fk_fw_plugin_messaging_receipt_message FOREIGN KEY (owner_app_code, message_id) REFERENCES public.fw_plugin_messaging_message(owner_app_code, message_id);
