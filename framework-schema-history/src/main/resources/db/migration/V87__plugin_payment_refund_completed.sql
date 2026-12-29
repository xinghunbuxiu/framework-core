-- Payment refund LOCAL completion statuses (ADR-0067).

ALTER TABLE fw_plugin_payment_refund
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_payment_refund_status;

ALTER TABLE fw_plugin_payment_refund
    ADD CONSTRAINT ck_fw_plugin_payment_refund_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_payment_refund_accepted
    ON fw_plugin_payment_refund (status, created_at)
    WHERE status = 'ACCEPTED';
