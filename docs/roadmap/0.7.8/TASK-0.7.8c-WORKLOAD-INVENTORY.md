# TASK-0.7.8c — Workload inventory and detail

The dashboard reads registered deployments through the typed 0.7.8b workload client. The detail route uses the workload, environment, and deployment identifiers, and separately displays configuration version, registration state version, and registration read consistency.

Workload registration provides no workload-level governance posture, runtime or framework identity, enforcement evidence, or recent run state. The detail view shows these fields as unavailable. Governance evidence requires an independently known run ID and the full historical deployment and configuration scope. A workload-scoped recent-run query or an authoritative deployment attribution contract would require separate API work.

With operator security enabled, the server evaluates workload read access. Hosts that require a bearer token must supply the verified credential to the dashboard’s existing in-memory auth context through their integration. The workload view provides no credential storage or controls.
