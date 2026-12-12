-- Optional content-free link from an observed provider attempt to its workflow step execution.
-- This does not change the durable workflow-attempt or governance authority records.
ALTER TABLE model_attempt_observations
    ADD COLUMN IF NOT EXISTS step_execution_id TEXT;
