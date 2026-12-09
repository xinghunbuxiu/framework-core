ALTER TABLE fw_node_relation
    ADD COLUMN allow_self BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE fw_node_relation
    ALTER COLUMN allow_self DROP DEFAULT;

ALTER TABLE fw_node_relation
    DROP CONSTRAINT ck_fw_node_relation_distinct_nodes;

ALTER TABLE fw_node_relation
    ADD CONSTRAINT ck_fw_node_relation_self_policy
    CHECK (allow_self OR source_node_id <> target_node_id);
