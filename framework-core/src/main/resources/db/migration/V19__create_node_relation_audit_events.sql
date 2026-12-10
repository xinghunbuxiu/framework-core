CREATE TABLE fw_node_relation_audit_event (
    id UUID PRIMARY KEY,
    relation_id UUID REFERENCES fw_node_relation(id),
    actor_kind VARCHAR(16) NOT NULL,
    actor_node_id UUID NOT NULL REFERENCES fw_node(id),
    declared_by_node_id UUID REFERENCES fw_node(id),
    operation VARCHAR(32) NOT NULL,
    decision VARCHAR(8) NOT NULL,
    decision_context JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_fw_node_relation_audit_actor_kind
        CHECK (actor_kind IN ('HUMAN', 'SERVICE', 'FRAMEWORK')),
    CONSTRAINT ck_fw_node_relation_audit_operation
        CHECK (operation IN (
            'CREATE', 'UPDATE_VALIDITY', 'SUSPEND', 'ACTIVATE', 'REVOKE', 'EXPIRE'
        )),
    CONSTRAINT ck_fw_node_relation_audit_decision
        CHECK (decision IN ('ALLOW', 'DENY')),
    CONSTRAINT ck_fw_node_relation_audit_context_object
        CHECK (jsonb_typeof(decision_context) = 'object')
);

CREATE INDEX idx_fw_node_relation_audit_relation_time
    ON fw_node_relation_audit_event (relation_id, occurred_at DESC, id);

CREATE INDEX idx_fw_node_relation_audit_actor_time
    ON fw_node_relation_audit_event (actor_node_id, occurred_at DESC, id);
