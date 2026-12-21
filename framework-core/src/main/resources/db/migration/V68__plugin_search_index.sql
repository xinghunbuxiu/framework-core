-- Plugin-owned search indexes for io.framework.search (ADR-0048).

CREATE TABLE fw_plugin_search_index (
    index_id VARCHAR(128) NOT NULL,
    display_name VARCHAR(200) NOT NULL,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_search_index PRIMARY KEY (index_id),
    CONSTRAINT ck_fw_plugin_search_index_status
        CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_fw_plugin_search_index_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_search_index_active
    ON fw_plugin_search_index (status)
    WHERE status = 'ACTIVE';
