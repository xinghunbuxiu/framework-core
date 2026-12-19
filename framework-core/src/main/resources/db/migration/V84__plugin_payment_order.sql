-- Payment durable order-accept ledger (ADR-0064). No channel charge in this slice.

CREATE TABLE fw_plugin_payment_order (
    order_id VARCHAR(64) NOT NULL,
    account_id VARCHAR(128) NOT NULL,
    amount_minor BIGINT NOT NULL,
    currency VARCHAR(3) NOT NULL,
    subject VARCHAR(200),
    biz_ref VARCHAR(128),
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_payment_order PRIMARY KEY (order_id),
    CONSTRAINT fk_fw_plugin_payment_order_account
        FOREIGN KEY (account_id) REFERENCES fw_plugin_payment_account (account_id),
    CONSTRAINT ck_fw_plugin_payment_order_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_fw_plugin_payment_order_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_fw_plugin_payment_order_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_payment_order_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_payment_order_account
    ON fw_plugin_payment_order (account_id, created_at);
