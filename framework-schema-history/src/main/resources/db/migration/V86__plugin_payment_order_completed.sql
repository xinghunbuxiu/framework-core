-- Payment order LOCAL completion statuses (ADR-0066).

ALTER TABLE fw_plugin_payment_order
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_payment_order_status;

ALTER TABLE fw_plugin_payment_order
    ADD CONSTRAINT ck_fw_plugin_payment_order_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_order_accepted
    ON fw_plugin_payment_order (status, created_at)
    WHERE status = 'ACCEPTED';
