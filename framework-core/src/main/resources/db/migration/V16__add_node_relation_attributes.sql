ALTER TABLE fw_node_relation
    ADD COLUMN attributes JSONB NOT NULL DEFAULT '{}'::jsonb;

ALTER TABLE fw_node_relation
    ADD CONSTRAINT ck_fw_node_relation_attributes_object
    CHECK (jsonb_typeof(attributes) = 'object');

ALTER TABLE fw_node_relation
    ALTER COLUMN attributes DROP DEFAULT;
