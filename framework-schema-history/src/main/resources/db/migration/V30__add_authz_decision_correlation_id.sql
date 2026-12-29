ALTER TABLE fw_authz_decision_event
    ADD COLUMN correlation_id UUID;

CREATE INDEX idx_fw_authz_decision_correlation
    ON fw_authz_decision_event (correlation_id)
    WHERE correlation_id IS NOT NULL;
