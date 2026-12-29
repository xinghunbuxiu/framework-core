CREATE TABLE fw_plugin_node_binding (
    plugin_id VARCHAR(200) NOT NULL,
    contribution_key VARCHAR(80) NOT NULL,
    node_id UUID NOT NULL,
    node_type_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'BOUND',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revision BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT pk_fw_plugin_node_binding PRIMARY KEY (plugin_id, contribution_key),
    CONSTRAINT uq_fw_plugin_node_binding_node UNIQUE (node_id),
    CONSTRAINT ck_fw_plugin_node_binding_status CHECK (status IN ('BOUND','RELEASED')),
    CONSTRAINT ck_fw_plugin_node_binding_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_node_binding_status
    ON fw_plugin_node_binding(status, plugin_id);
