-- Search durable query-accept ledger (ADR-0054). No query engine in this slice.

CREATE TABLE fw_plugin_search_query (
    query_id VARCHAR(64) NOT NULL,
    index_id VARCHAR(128) NOT NULL,
    query_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(16) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_fw_plugin_search_query PRIMARY KEY (query_id),
    CONSTRAINT fk_fw_plugin_search_query_index
        FOREIGN KEY (index_id) REFERENCES fw_plugin_search_index (index_id),
    CONSTRAINT ck_fw_plugin_search_query_status
        CHECK (status IN ('ACCEPTED', 'FAILED')),
    CONSTRAINT ck_fw_plugin_search_query_revision CHECK (revision > 0)
);

CREATE INDEX ix_fw_plugin_search_query_index
    ON fw_plugin_search_query (index_id, created_at);
