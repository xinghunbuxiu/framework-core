-- Plugin-owned initial schema; future changes use forward migrations in this JAR.
CREATE TABLE public.fw_plugin_payment_account (
    account_id character varying(128) NOT NULL,
    display_name character varying(200) NOT NULL,
    channel character varying(32) NOT NULL,
    merchant_no character varying(128) NOT NULL,
    channel_app_id character varying(128),
    notify_url character varying(500),
    api_secret_ref character varying(200) NOT NULL,
    certificate_secret_ref character varying(200),
    owner_app_code character varying(200) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    framework_node_id character varying(64),
    CONSTRAINT ck_fw_plugin_payment_account_channel CHECK (((channel)::text = ANY ((ARRAY['WECHAT'::character varying, 'ALIPAY'::character varying])::text[]))),
    CONSTRAINT ck_fw_plugin_payment_account_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_account_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_payment_account_use (
    scope_ref character varying(128) NOT NULL,
    account_id character varying(128) NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    source_node_id character varying(64),
    target_node_id character varying(64),
    relation_id uuid,
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_payment_account_use_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_account_use_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'DISABLED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_payment_order (
    order_id character varying(64) NOT NULL,
    account_id character varying(128) NOT NULL,
    amount_minor bigint NOT NULL,
    currency character varying(3) NOT NULL,
    subject character varying(200),
    biz_ref character varying(128),
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    channel_trade_id character varying(128),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_payment_order_amount CHECK ((amount_minor > 0)),
    CONSTRAINT ck_fw_plugin_payment_order_currency CHECK (((currency)::text ~ '^[A-Z]{3}$'::text)),
    CONSTRAINT ck_fw_plugin_payment_order_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_order_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);
CREATE TABLE public.fw_plugin_payment_refund (
    refund_id character varying(64) NOT NULL,
    order_id character varying(64) NOT NULL,
    amount_minor bigint NOT NULL,
    reason character varying(500),
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(16) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    channel_refund_id character varying(128),
    owner_app_code character varying(200) NOT NULL,
    CONSTRAINT ck_fw_plugin_payment_refund_amount CHECK ((amount_minor > 0)),
    CONSTRAINT ck_fw_plugin_payment_refund_revision CHECK ((revision > 0)),
    CONSTRAINT ck_fw_plugin_payment_refund_status CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);
ALTER TABLE ONLY public.fw_plugin_payment_account
    ADD CONSTRAINT pk_fw_plugin_payment_account PRIMARY KEY (owner_app_code, account_id);
ALTER TABLE ONLY public.fw_plugin_payment_account_use
    ADD CONSTRAINT pk_fw_plugin_payment_account_use PRIMARY KEY (owner_app_code, scope_ref, account_id);
ALTER TABLE ONLY public.fw_plugin_payment_order
    ADD CONSTRAINT pk_fw_plugin_payment_order PRIMARY KEY (owner_app_code, order_id);
ALTER TABLE ONLY public.fw_plugin_payment_refund
    ADD CONSTRAINT pk_fw_plugin_payment_refund PRIMARY KEY (owner_app_code, refund_id);
CREATE INDEX ix_fw_plugin_payment_account_channel ON public.fw_plugin_payment_account USING btree (channel, status);
CREATE INDEX ix_fw_plugin_payment_account_id ON public.fw_plugin_payment_account USING btree (account_id);
CREATE INDEX ix_fw_plugin_payment_account_owner_active ON public.fw_plugin_payment_account USING btree (owner_app_code, status);
CREATE INDEX ix_fw_plugin_payment_account_use_nodes ON public.fw_plugin_payment_account_use USING btree (source_node_id, target_node_id) WHERE ((source_node_id IS NOT NULL) AND (target_node_id IS NOT NULL));
CREATE INDEX ix_fw_plugin_payment_account_use_owner_scope ON public.fw_plugin_payment_account_use USING btree (owner_app_code, scope_ref, status);
CREATE INDEX ix_fw_plugin_payment_account_use_relation ON public.fw_plugin_payment_account_use USING btree (relation_id) WHERE (relation_id IS NOT NULL);
CREATE INDEX ix_fw_plugin_payment_account_use_scope ON public.fw_plugin_payment_account_use USING btree (scope_ref, status);
CREATE INDEX ix_fw_plugin_payment_order_accepted ON public.fw_plugin_payment_order USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_payment_order_account ON public.fw_plugin_payment_order USING btree (account_id, created_at);
CREATE INDEX ix_fw_plugin_payment_order_owner_accepted ON public.fw_plugin_payment_order USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_payment_refund_accepted ON public.fw_plugin_payment_refund USING btree (status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE INDEX ix_fw_plugin_payment_refund_order ON public.fw_plugin_payment_refund USING btree (order_id, created_at);
CREATE INDEX ix_fw_plugin_payment_refund_owner_accepted ON public.fw_plugin_payment_refund USING btree (owner_app_code, status, created_at) WHERE ((status)::text = 'ACCEPTED'::text);
CREATE UNIQUE INDEX ux_fw_plugin_payment_account_framework_node ON public.fw_plugin_payment_account USING btree (framework_node_id) WHERE (framework_node_id IS NOT NULL);
ALTER TABLE ONLY public.fw_plugin_payment_order
    ADD CONSTRAINT fk_fw_plugin_payment_order_account FOREIGN KEY (owner_app_code, account_id) REFERENCES public.fw_plugin_payment_account(owner_app_code, account_id);
ALTER TABLE ONLY public.fw_plugin_payment_refund
    ADD CONSTRAINT fk_fw_plugin_payment_refund_order FOREIGN KEY (owner_app_code, order_id) REFERENCES public.fw_plugin_payment_order(owner_app_code, order_id);
