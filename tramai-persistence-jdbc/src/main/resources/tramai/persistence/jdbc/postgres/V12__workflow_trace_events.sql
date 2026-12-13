CREATE TABLE IF NOT EXISTS workflow_trace_events (
    append_sequence BIGSERIAL NOT NULL UNIQUE,
    event_id TEXT PRIMARY KEY,
    workflow_run_id TEXT NOT NULL,
    workflow_name TEXT NOT NULL,
    kind TEXT NOT NULL,
    step_name TEXT,
    step_kind TEXT,
    parent_step_id TEXT,
    branch_target TEXT,
    outcome TEXT,
    reason_code TEXT,
    occurred_at TEXT NOT NULL,
    duration_millis BIGINT,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT workflow_trace_events_non_negative_duration
        CHECK (duration_millis IS NULL OR duration_millis >= 0)
);

CREATE INDEX IF NOT EXISTS workflow_trace_events_run_order_idx
    ON workflow_trace_events (workflow_run_id, append_sequence);
