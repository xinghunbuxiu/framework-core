CREATE TABLE fw_app_action_request_review (
    request_relation_id UUID PRIMARY KEY REFERENCES fw_node_relation(id),
    decision VARCHAR(8) NOT NULL,
    reviewed_by_human_node_id UUID NOT NULL REFERENCES fw_node(id),
    decision_reason VARCHAR(1000),
    grant_relation_id UUID UNIQUE REFERENCES fw_node_relation(id),
    reviewed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_fw_app_action_request_review_decision
        CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT ck_fw_app_action_request_review_grant
        CHECK (
            (decision = 'APPROVED' AND grant_relation_id IS NOT NULL)
            OR (decision = 'REJECTED' AND grant_relation_id IS NULL)
        ),
    CONSTRAINT ck_fw_app_action_request_review_reason
        CHECK (decision_reason IS NULL OR length(btrim(decision_reason)) > 0)
);

CREATE INDEX idx_fw_app_action_request_review_human_time
    ON fw_app_action_request_review (reviewed_by_human_node_id, reviewed_at DESC);
