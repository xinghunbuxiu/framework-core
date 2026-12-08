CREATE TABLE fw_node_attr (
    node_id UUID PRIMARY KEY,
    attributes JSONB NOT NULL DEFAULT '{}'::jsonb,
    version BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_fw_node_attr_attributes_object CHECK (jsonb_typeof(attributes) = 'object'),
    CONSTRAINT ck_fw_node_attr_version CHECK (version > 0)
);

INSERT INTO fw_node_attr(node_id)
SELECT id FROM fw_node
ON CONFLICT (node_id) DO NOTHING;
