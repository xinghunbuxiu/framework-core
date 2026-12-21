-- Search LOCAL completion statuses (ADR-0061).

ALTER TABLE fw_plugin_search_query
    DROP CONSTRAINT IF EXISTS ck_fw_plugin_search_query_status;

ALTER TABLE fw_plugin_search_query
    ADD CONSTRAINT ck_fw_plugin_search_query_status
        CHECK (status IN ('ACCEPTED', 'COMPLETED', 'FAILED'));

CREATE INDEX IF NOT EXISTS ix_fw_plugin_search_query_accepted
    ON fw_plugin_search_query (status, created_at)
    WHERE status = 'ACCEPTED';
