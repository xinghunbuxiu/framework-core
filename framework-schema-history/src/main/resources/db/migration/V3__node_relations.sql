CREATE TABLE fw_node_relation (
    id UUID PRIMARY KEY,
    source_node_id UUID NOT NULL,
    relation_type VARCHAR(120) NOT NULL,
    target_node_id UUID NOT NULL,
    declared_by_node_id UUID NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    uniqueness_key JSONB NOT NULL,
    valid_from TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    valid_until TIMESTAMPTZ,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_node_relation_distinct_nodes CHECK(source_node_id <> target_node_id),
    CONSTRAINT ck_fw_node_relation_status CHECK(status IN ('ACTIVE','SUSPENDED','REVOKED','EXPIRED')),
    CONSTRAINT ck_fw_node_relation_validity CHECK(valid_until IS NULL OR valid_until > valid_from),
    CONSTRAINT ck_fw_node_relation_key_object CHECK(jsonb_typeof(uniqueness_key) = 'object'),
    CONSTRAINT ck_fw_node_relation_revision CHECK(revision > 0)
);

CREATE UNIQUE INDEX uq_fw_node_relation_live_key
    ON fw_node_relation(uniqueness_key)
    WHERE status IN ('ACTIVE','SUSPENDED');
CREATE INDEX ix_fw_node_relation_source_status
    ON fw_node_relation(source_node_id,status,relation_type);
CREATE INDEX ix_fw_node_relation_target_status
    ON fw_node_relation(target_node_id,status,relation_type);
CREATE INDEX ix_fw_node_relation_declarer_status
    ON fw_node_relation(declared_by_node_id,status);
