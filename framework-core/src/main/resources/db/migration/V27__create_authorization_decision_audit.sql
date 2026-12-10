CREATE TABLE fw_authz_decision_event (
    id UUID PRIMARY KEY,
    target_node_id UUID NOT NULL REFERENCES fw_node(id),
    action_id VARCHAR(255) NOT NULL,
    service_identity_node_id UUID REFERENCES fw_node(id),
    app_node_id UUID REFERENCES fw_node(id),
    human_node_id UUID REFERENCES fw_node(id),
    client_id VARCHAR(255),
    decision VARCHAR(8) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    evaluated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_fw_authz_decision_event_decision
        CHECK (decision IN ('ALLOW', 'DENY')),
    CONSTRAINT ck_fw_authz_decision_event_reason
        CHECK (reason_code ~ '^[A-Z][A-Z0-9_]{1,63}$'),
    CONSTRAINT ck_fw_authz_decision_event_principal
        CHECK (service_identity_node_id IS NOT NULL
            OR app_node_id IS NOT NULL
            OR human_node_id IS NOT NULL
            OR reason_code = 'NO_REQUIRED_PRINCIPAL')
);

CREATE INDEX idx_fw_authz_decision_target_time
    ON fw_authz_decision_event (target_node_id, action_id, evaluated_at DESC, id);

CREATE INDEX idx_fw_authz_decision_human_time
    ON fw_authz_decision_event (human_node_id, evaluated_at DESC, id)
    WHERE human_node_id IS NOT NULL;

CREATE INDEX idx_fw_authz_decision_app_time
    ON fw_authz_decision_event (app_node_id, evaluated_at DESC, id)
    WHERE app_node_id IS NOT NULL;
