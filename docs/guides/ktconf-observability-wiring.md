# Consumer Wiring Guide: Sovereign Workflow Observability & Dashboard 3.0 (KTConf Contract)

This guide documents how an external Spring Boot application (such as the KTConf reimbursement demo) wires TramAI Sovereign Runtime observability, run retention, governance projection, and Dashboard 3.0 without relying on internal or private classes.

## 1. Installation and distribution status

The headless REST, persistence, and Spring integration modules can be consumed
as TramAI artifacts. `tramai-dashboard` itself is classified as **internal** in
the module catalog and is not published to Maven Central or included as an
external Maven coordinate. Therefore this guide's Studio UI setup is currently
a source integration example, not a supported clean install from public
artifacts. A public release cannot claim external dashboard installation until
the project owner changes that distribution decision.

In a source checkout, compose the dashboard from the same TramAI revision:

```kotlin
dependencies {
    implementation(project(":tramai-dashboard"))
    implementation(project(":tramai-spring-boot-starter-sovereign-ops-rest"))
}
```

For modules that are published, consume the exact same release version from
the configured repository. Do not substitute `0.7.0-SNAPSHOT` or a branch name
as a release coordinate. The repository's release verification repository
proves published-style resolution for publishable modules; it does not stage
the internal dashboard module.

## 2. Dependency Coordinates

Add the compatible published TramAI modules using the release version selected
by your application. For an in-repository qualification, use project
dependencies for modules built from that checkout. The dashboard dependency is
internal and is described in the distribution note above.

```kotlin
dependencies {
    // Core sovereign Spring Boot starter
    implementation("dev.tramai:tramai-spring-boot-starter:<version>")
    implementation("dev.tramai:tramai-spring:<version>")

    // Workflow orchestration & structured step/branch trace events
    implementation("dev.tramai:tramai-orchestration:<version>")

    // Authenticated REST control plane (/tramai/sovereign/runs, /governance/.../spans and /timeline)
    implementation("dev.tramai:tramai-spring-boot-starter-sovereign-ops-rest:<version>")

    // Studio SPA is internal and has no external Maven coordinate.
    // In a TramAI source checkout only:
    // implementation(project(":tramai-dashboard"))

    // Spring Security OAuth2 resource server (required when rest-control-plane-enabled=true)
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")

    // Durable PostgreSQL stores for model attempts and workflow execution evidence
    // implementation("dev.tramai:tramai-spring-boot-starter-sovereign-persistence-jdbc:<version>")
}
```

## 3. Configuration (`application.yml`)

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
          workflow-canceller: [cancel-workflow]
        approver-role-mappings:
          approval-reviewer: [claim-reviewer]
          workflow-canceller: [triage-admin]
        approval-policies:
          v1: [claim-reviewer]
        workflow-cancellation-policies:
          ktconf-reimbursement: [triage-admin]
```

## 4. Explicit governed routing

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

## 5. Public Integration Contracts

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

## 6. Operator Authentication in Dashboard 3.0

- `/dashboard/index.html` reads `window.__TRAMAI__.auth` from `/tramai-settings.js`.
- Use the **Operator Token** / **Sign In Required** button in the Studio topbar (or **Settings -> Operator Authentication**) to paste a Bearer JWT holding `inspect-governance` (from `governance-reader` role).
- Tokens are held strictly in memory (`authContext.ts`) and never persisted to `localStorage`, `sessionStorage`, or `indexedDB`.

The browser's auth bootstrap is not an authorization boundary. The secured
server must validate the JWT and enforce capabilities on every control-plane
request. Map a role to the minimum needed capability: `inspect-governance` for
Runs Explorer, graph, waterfall, and reconstruction reads; `inspect-payload`
is a separate permission for payload inspection. Sign-out clears the in-memory
token. When a role loses a capability, the token remains present but a denied
request invalidates the affected sensitive view state; the server remains the
authorization boundary even if a stale browser request is attempted.

## 7. Runs Explorer, workflow traces, and reconstruction

Runs Explorer reads persisted checkpoints through the authenticated control
plane. Its HTTP page size is bounded to 100 and offsets are limited to 10,000.
The file catalog scans at most 10,000 entries per query and refuses a larger
scan; use an indexed bounded catalog for larger installations. The dashboard
does not manufacture workflow history when no checkpoint or observation store
is configured.

Workflow trace events require the workflow observer and a
`WorkflowTraceEventStore`. Attempt details require an
`AttemptObservationStore`. To retain trace evidence across restarts, configure
the JDBC store and apply unapplied schema migrations using the deployment's
migration runner before upgrading the application. The SQL files are packaged
under `tramai/persistence/jdbc/postgres/`; schema migration execution and DDL
privileges belong to the host deployment; the starter does not run schema
migrations at startup. A new schema needs the required migrations from V1
through the current version applied in version order. An existing database
must use its migration history to apply only the missing versions. For the
Studio 3.0 trace surface, verify that V11 step attribution, V12 workflow trace
events, and V13 governed scope are applied before enabling these reads. Do not
rerun migrations already recorded as applied, and test the upgrade against a
copy of the prior schema before deployment.

Every governed observation must carry the full workload, environment,
deployment, configuration, and run identity. Legacy unscoped observations are
not attributed to a governed run and do not appear in scoped timelines or
forensic reconstruction. Graph and waterfall edges are shown only when the
stored evidence records parent, predecessor, branch, retry, resume, or
invocation relationships. Ordering by timestamp alone does not establish a
causal edge.

Reconstruction is a read of recorded evidence. `SUPPORTED` means the sources
answered for the requested scope; it does not prove that the historical
configuration was authentic, that execution happened, or that event coverage
was complete. `Unavailable` configuration provenance remains distinct from a
completed lookup that found no recorded identity. See the [API migration
record](../../config/quality/api-migrations.yml) before upgrading exhaustive
Kotlin `when` expressions over reconstruction types.

## 8. Verification Commands

```bash
# Run the executable KTConf integration TCK
./gradlew :examples:spring-sovereign-starter:test --tests '*KtconfReimbursementObservabilityIntegrationTest*' --no-daemon

# Run Dashboard 3.0 frontend tests & typecheck
cd tramai-dashboard/src/main/frontend && npm test -- --run && npx vue-tsc --noEmit

# Run repository architecture, API compatibility, and PR gates
./gradlew verify060Architecture apiCheck verifyPr --no-daemon
```

## 9. Explicitly Unsupported Capabilities & Honesty Boundaries

- **Application Logs**: Raw application/stdout logs are **not** exposed by the Sovereign Governance API and are kept strictly distinct from hash-chained `AuditEvent` / policy evidence in Dashboard 3.0.
- **Causal Edges**: Step execution IDs are distinct from definition names. The runtime records parent containment, completed predecessors, selected branch, retry/resume links, and model invocation attribution only when it can establish them. The dashboard renders those explicit relationships and shows unavailable links as incomplete evidence; timestamps never create causal edges. Independent invocations are never chained without evidence.
- **Workflow Duration**: `WORKFLOW_RUN.durationMillis` is populated only from workflow-level lifecycle events (`WORKFLOW_STARTED` -> `WORKFLOW_COMPLETED`/`FAILED`/`CANCELLED`), never fabricated from model-attempt durations. When unavailable, the UI displays `—`.
- **Restart Retention**: `InMemoryWorkflowCheckpointStore`, `InMemoryAttemptObservationStore`, and `InMemoryTracePayloadStore` are process-local. Workflow execution evidence uses the JDBC store when the JDBC persistence starter and schema migrations are configured. The audit-backed query factory requires every event in a run stream to carry the same complete workload, configuration, environment, deployment, and run identity. Mixed or missing attribution is refused. Durable projection materialization is not provided by this wiring.
- **Payload Access**: The payload endpoint is disabled by default and requires the separate `inspect-payload` capability, a `TracePayloadDisclosurePolicy`, scoped capture records, matching governed observations, and current workload registration. Installing the starter does not capture payloads. Follow the [payload disclosure guide](./dashboard-payload-disclosure.md) for host responsibilities.
