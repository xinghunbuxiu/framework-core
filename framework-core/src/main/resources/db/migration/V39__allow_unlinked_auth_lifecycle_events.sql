-- Auth lifecycle events may originate outside an HTTP request or before
-- a trusted request correlation has been established. Do not fabricate one.
ALTER TABLE fw_runtime_event
    ALTER COLUMN correlation_id DROP NOT NULL;
