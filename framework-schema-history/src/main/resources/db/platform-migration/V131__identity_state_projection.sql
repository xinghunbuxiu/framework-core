-- Published identity-state projection; read and row locks only.
CREATE VIEW fw_identity_state AS SELECT id, type_id, status, revision FROM fw_node;
