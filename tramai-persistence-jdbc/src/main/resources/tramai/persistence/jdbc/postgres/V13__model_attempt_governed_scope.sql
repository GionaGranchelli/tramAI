-- Content-free capture-time provenance. Legacy observations remain unbound.
CREATE TABLE IF NOT EXISTS model_attempt_governed_scope (
    invocation_id VARCHAR(255) NOT NULL,
    attempt INTEGER NOT NULL,
    workload_id VARCHAR(255) NOT NULL,
    environment_id VARCHAR(255) NOT NULL,
    deployment_id VARCHAR(255) NOT NULL,
    configuration_id VARCHAR(255) NOT NULL,
    configuration_version VARCHAR(255) NOT NULL,
    PRIMARY KEY (invocation_id, attempt),
    FOREIGN KEY (invocation_id, attempt) REFERENCES model_attempt_observations(invocation_id, attempt) ON DELETE CASCADE
);
