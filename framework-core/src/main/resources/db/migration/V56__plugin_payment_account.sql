-- Plugin-owned payment account catalog for io.framework.payment (ADR-0033).
-- New minimal shape — not a port of monolith fw_payment_account.

CREATE TABLE fw_plugin_payment_account (
    account_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    account_type VARCHAR(32) NOT NULL,
    merchant_unit_id VARCHAR(128),
    store_unit_id VARCHAR(128),
    channel VARCHAR(32) NOT NULL,
    merchant_no VARCHAR(128) NOT NULL,
    channel_app_id VARCHAR(128),
    notify_url VARCHAR(500),
    api_secret_ref VARCHAR(200) NOT NULL,
    certificate_secret_ref VARCHAR(200),
    owner_app_code VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_payment_account PRIMARY KEY (account_id),
    CONSTRAINT ck_fw_plugin_payment_account_type
        CHECK (account_type IN ('PLATFORM', 'MERCHANT', 'STORE')),
    CONSTRAINT ck_fw_plugin_payment_account_channel
        CHECK (channel IN ('WECHAT', 'ALIPAY')),
    CONSTRAINT ck_fw_plugin_payment_account_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_payment_account_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_payment_account_resolve
    ON fw_plugin_payment_account (channel, account_type, store_unit_id, merchant_unit_id, status);

CREATE INDEX ix_fw_plugin_payment_account_merchant
    ON fw_plugin_payment_account (merchant_unit_id, channel, status);
