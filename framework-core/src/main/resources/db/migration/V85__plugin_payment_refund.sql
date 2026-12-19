-- Payment durable refund-accept ledger (ADR-0065). No channel refund in this slice.

CREATE TABLE fw_plugin_payment_refund (
    refund_id VARCHAR(64) NOT NULL,
    order_id VARCHAR(64) NOT NULL,
    amount_minor BIGINT NOT NULL,
    reason VARCHAR(500),
    payload_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_payment_refund PRIMARY KEY (refund_id),
    CONSTRAINT fk_fw_plugin_payment_refund_order
        FOREIGN KEY (order_id) REFERENCES fw_plugin_payment_order (order_id),
    CONSTRAINT ck_fw_plugin_payment_refund_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_fw_plugin_payment_refund_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_payment_refund_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_payment_refund_order
    ON fw_plugin_payment_refund (order_id, created_at);
