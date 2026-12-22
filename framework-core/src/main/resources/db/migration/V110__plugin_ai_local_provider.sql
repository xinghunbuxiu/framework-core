-- AI local provider output (ADR-0136).
-- Replaces ACCEPTED→COMPLETED noop with durable output_json / last_error.

ALTER TABLE fw_plugin_ai_invocation
    ADD COLUMN IF NOT EXISTS output_json JSONB,
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(1000);
