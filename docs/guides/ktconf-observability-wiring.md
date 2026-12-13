# Consumer Wiring Guide: Sovereign Workflow Observability & Dashboard 3.0 (KTConf Contract)

This guide documents how an external Spring Boot application (such as the KTConf reimbursement demo) wires TramAI Sovereign Runtime observability, run retention, governance projection, and Dashboard 3.0 without relying on internal or private classes.

## 1. Dependency Coordinates

Add the TramAI published modules (`0.7.0-SNAPSHOT` from `feat/dashboard-3.0-phase1`, or the pinned release/commit):

```kotlin
dependencies {
    // Core sovereign Spring Boot starter
    implementation("dev.tramai:tramai-spring-boot-starter:<version>")
    implementation("dev.tramai:tramai-spring:<version>")

    // Workflow orchestration & structured step/branch trace events
    implementation("dev.tramai:tramai-orchestration:<version>")

    // Authenticated REST control plane (/tramai/sovereign/runs, /governance/.../spans and /timeline)
    implementation("dev.tramai:tramai-spring-boot-starter-sovereign-ops-rest:<version>")

    // Dashboard 3.0 SPA (/dashboard/index.html)
    implementation("dev.tramai:tramai-dashboard:<version>")

    // Spring Security OAuth2 resource server (required when rest-control-plane-enabled=true)
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // Durable PostgreSQL stores for model attempts and workflow execution evidence
    // implementation("dev.tramai:tramai-spring-boot-starter-sovereign-persistence-jdbc:<version>")
}
```

## 2. Configuration (`application.yml`)

```yaml
tramai:
  profile: sovereign
  sovereign:
    enabled: true
    allowed-models:
      - ktconf-local-model
    allowed-providers:
      - ktconf-local-provider
    provider-zones:
      ktconf-local-provider: LOCAL
    models:
      ktconf-local-model: ktconf-local-provider

    # Deployment identity (auto-configures WorkloadDeploymentIdentity bean)
    # Routing and permission to release data are configured explicitly in code below.
    identity:
      workload-id: ktconf-reimbursement
      configuration-id: reimbursement-policy
      configuration-version: "1"
      environment-id: demo
      deployment-id: local

    # Retain completed workflow checkpoints for Runs Explorer & Span projection
    workflow:
      retain-completed-checkpoints: true

    ops:
      rest-control-plane-enabled: true
      security:
        enabled: true
        issuer: https://ktconf-idp.local/
        audience: ktconf-dashboard
        public-key: ${TRAMAI_OPERATOR_PUBLIC_KEY}
        role-claim: roles
        role-mappings:
          governance-reader: [inspect-governance]
          approval-reviewer: [decide-approval]
```

## 3. Explicit governed routing

A governed run requires explicit workload and provider zones, an allowed zone
pair, and a minimization decision. Identity configuration alone never grants
routing or release authority. Supply a `ProviderRoutingConfiguration` Spring
bean (or set `SovereignProfileConfiguration.governedRouting` before building
the runtime). For example, a local test provider can use:

```kotlin
@Bean
fun governedRouting(identity: WorkloadDeploymentIdentity): ProviderRoutingConfiguration {
    val zone = ProviderTrustZone.LOCAL
    val provider = "ktconf-local-provider"
    return ProviderRoutingConfiguration(
        workloadZones = mapOf(identity to zone),
        providerDeployments = mapOf(provider to ProviderDeployment(
            deploymentId = provider,
            providerId = provider,
            trustZone = NamedTrustZone(TrustZoneName("LOCAL"), zone),
        )),
        allowedZonePairs = setOf(zone to zone),
    ).apply {
        minimizationPolicy = ProviderMinimizationPolicy { _, _ -> MinimizationRequirement.RawPermitted }
    }
}
```

A cloud provider requires its actual zone and an explicitly authorized release
policy; this local-only example does not authorize cloud access. The runtime
rejects a provider deployment whose category differs from the profile's
configured provider zone. Since governed routing is a body property, Kotlin
`copy()` does not preserve it; configure it on the profile passed to the builder.

## 4. Public Integration Contracts

When `tramai-spring-boot-starter-sovereign-ops-rest` and `tramai-orchestration` are on the classpath, Spring Boot auto-configures:

- `WorkloadDeploymentIdentity` (from `tramai.sovereign.identity.*`); governed routing is a separate explicit application bean
- `AttemptObservationStore` + automatic `AttemptRecordingObserver` (content-free model attempt recording)
- `WorkflowCheckpointStore` + `WorkflowCheckpointCatalog` (`InMemoryWorkflowCheckpointStore` by default; `JdbcWorkflowCheckpointStore` when JDBC persistence is configured)
- `WorkflowTraceEventStore` + `WorkflowObserver` (`WorkflowTraceRecordingObserver` recording `WORKFLOW_*`, `STEP_*`, and `BRANCH_EVALUATED` events with wall-clock timestamps and parent relationships)
- `GovernanceQueryService` (`GovernanceQueryService.fromAuditStore(...)` for in-memory `AuditStore`, or `GovernanceQueryService.jdbc(...)` reads existing materialized snapshots when a `DataSource` is present)
- `SemanticTimelineQuery`
- Authenticated REST endpoints:
  - `GET /tramai/sovereign/runs`
  - `GET /tramai/sovereign/governance/runs/{workflowRunId}/timeline`
  - `GET /tramai/sovereign/governance/runs/{workflowRunId}/spans`
- Raw interaction payloads are not exposed by this wiring. They require a separate authorization capability and a verified run-scope binding before the endpoint can be enabled.
- OpenTelemetry export is optional. `OpenTelemetryWorkflowTraceEventStore` decorates the configured trace store and records evidence as timestamped events on the active workflow span. Pass the same `OpenTelemetryWorkflowObserver` to the store decorator and as the `WorkflowTraceRecordingObserver` delegate. Core workflow execution does not depend on the observability module.
- The JDBC persistence starter provides `JdbcWorkflowTraceEventStore` when a `DataSource` is configured. Apply `V11__model_attempt_step_attribution.sql`, `V12__workflow_trace_events.sql`, and `V13__model_attempt_governed_scope.sql` to existing schemas. Governed dashboards show only observations recorded with the full governed run identity; legacy unbound observations remain unavailable for scoped inspection. Applications without JDBC can provide their own `WorkflowTraceEventStore`; test-only in-memory fixtures are not a production default.

### Propagating One Run ID Per Request

Workflow run IDs are caller-supplied and are not globally unique across workloads. Governed inspection binds attempts and trace events to the full workload deployment and configuration identity; unbound legacy observations are not projected into a governed timeline.

```kotlin
val runId = "run-${UUID.randomUUID()}"
val governedRun = GovernedRunIdentity(deploymentIdentity, runId)
val persistence = WorkflowPersistence(
    checkpointStore = checkpointStore,
    stateCodec = stateCodec,
    deleteCheckpointOnCompletion = !sovereignProperties.workflow.retainCompletedCheckpoints,
)

workflow.run(
    initialState = initialState,
    context = WorkflowContext(workflowId = runId),
    observer = workflowObserver,
    persistence = persistence,
    governedRunIdentity = governedRun,
)
```

## 5. Operator Authentication in Dashboard 3.0

- `/dashboard/index.html` reads `window.__TRAMAI__.auth` from `/tramai-settings.js`.
- Use the **Operator Token** / **Sign In Required** button in the Studio topbar (or **Settings -> Operator Authentication**) to paste a Bearer JWT holding `inspect-governance` (from `governance-reader` role).
- Tokens are held strictly in memory (`authContext.ts`) and never persisted to `localStorage`, `sessionStorage`, or `indexedDB`.

## 6. Verification Commands

```bash
# Run the executable KTConf integration TCK
./gradlew :examples:spring-sovereign-starter:test --tests '*KtconfReimbursementObservabilityIntegrationTest*' --no-daemon

# Run Dashboard 3.0 frontend tests & typecheck
cd tramai-dashboard/src/main/frontend && npm test -- --run && npx vue-tsc --noEmit

# Run repository architecture, API compatibility, and PR gates
./gradlew verify060Architecture apiCheck verifyPr --no-daemon
```

## 7. Explicitly Unsupported Capabilities & Honesty Boundaries

- **Application Logs**: Raw application/stdout logs are **not** exposed by the Sovereign Governance API and are kept strictly distinct from hash-chained `AuditEvent` / policy evidence in Dashboard 3.0.
- **Causal Edges**: Step execution IDs are distinct from definition names. The runtime records parent containment, completed predecessors, selected branch, retry/resume links, and model invocation attribution only when it can establish them. The dashboard renders those explicit relationships and shows unavailable links as incomplete evidence; timestamps never create causal edges. Independent invocations are never chained without evidence.
- **Workflow Duration**: `WORKFLOW_RUN.durationMillis` is populated only from workflow-level lifecycle events (`WORKFLOW_STARTED` -> `WORKFLOW_COMPLETED`/`FAILED`/`CANCELLED`), never fabricated from model-attempt durations. When unavailable, the UI displays `—`.
- **Restart Retention**: `InMemoryWorkflowCheckpointStore`, `InMemoryAttemptObservationStore`, and `InMemoryTracePayloadStore` are process-local. Workflow execution evidence uses the JDBC store when the JDBC persistence starter and schema migrations are configured. The audit-backed query factory requires every event in a run stream to carry the same complete workload, configuration, environment, deployment, and run identity. Mixed or missing attribution is refused. Durable projection materialization is not provided by this wiring.
- **Raw Payload Access**: The raw-payload REST handler is not registered, even if payload storage is enabled. Its prior authorization did not establish a separate permission or bind the run to the requested scope.
