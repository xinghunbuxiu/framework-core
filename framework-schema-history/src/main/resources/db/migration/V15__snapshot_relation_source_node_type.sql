DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM fw_node_relation r
        LEFT JOIN fw_node n ON n.id = r.source_node_id
        WHERE n.id IS NULL
    ) THEN
        RAISE EXCEPTION 'Cannot snapshot source NodeType: relation has no source Node';
    END IF;
END $$;

ALTER TABLE fw_node_relation
    ADD COLUMN source_node_type_id UUID;

UPDATE fw_node_relation r
SET source_node_type_id = n.type_id
FROM fw_node n
WHERE n.id = r.source_node_id;

ALTER TABLE fw_node_relation
    ALTER COLUMN source_node_type_id SET NOT NULL;

ALTER TABLE fw_node_relation
    ADD CONSTRAINT fk_fw_node_relation_source_node_type
    FOREIGN KEY (source_node_type_id) REFERENCES fw_node_type(id);

CREATE INDEX ix_fw_node_relation_source_type_relation_status
    ON fw_node_relation(source_node_type_id, relation_type, status, source_node_id);

CREATE INDEX ix_fw_node_relation_target_type_relation_status
    ON fw_node_relation(source_node_type_id, relation_type, status, target_node_id);
