# DESIGN-0.7.8a — Dashboard 2.0 Architecture & Authority-Boundary Specification

**Title:** Dashboard 2.0 Replaceable Client Architecture, Security Boundaries, Concurrency Strategy, and Provenance Model
**Task:** `TASK-0.7.8a`
**Epic:** `0.7.8` — Dashboard 2.0 & Release Integration
**Release:** `0.7.0`
**Baseline SHA:** `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7`
**Date:** 2026-11-30
**Status:** Authoritative Architecture Specification (Production behavior changes: None)

---

## 1. Architectural Principle: First-Party, Replaceable Control-Plane Client

TramAI Dashboard 2.0 is a **replaceable, first-party browser client** of the authoritative headless control plane. It owns **zero governance authority**:

1. **No policy or routing evaluation in browser code:** Effective classification, trust-zone eligibility, provider/model candidate authorization, candidate viability, and model selection are computed exclusively in `tramai-security` / `tramai-engine` and read by the dashboard as immutable historical facts (`GovernanceProjectionView`, `SemanticTimeline`, `ReconstructionResult`).
2. **No direct store access or private persistence backdoors:** The dashboard communicates solely through published, authenticated HTTP control-plane adapters that delegate to headless JVM contracts (`WorkloadControlPlaneQueries`, `WorkloadControlPlaneCommands`, `GovernanceQueryService`, `SemanticTimelineQuery`, `EvidenceBackedReconstructor`, `ApprovalInboxQueryService`, `ApprovalDecisionControlPlane`, `WorkflowCancellationControlPlane`).
3. **Removing `tramai-dashboard` changes zero governance behavior:** An external CLI, customer operator portal, or JVM integration test calling the same HTTP or JVM contracts receives identical data, identical concurrency enforcement, and identical authorization outcomes.

---

## 2. Module Dependency & Boundary Diagram

```mermaid
flowchart TD
    subgraph Browser["Browser Client (tramai-dashboard frontend)"]
        Views["Dashboard 2.0 Views (0.7.8c-f)"]
        TypedClient["Typed Control-Plane Client (0.7.8b)\nsrc/api/controlPlaneClient.ts"]
        AuthProvider["Bearer Token / Session Provider\nsrc/api/authContext.ts"]
        Views --> TypedClient
        TypedClient --> AuthProvider
    end

    subgraph HttpAdapters["HTTP Control-Plane Adapters (Spring WebMVC)"]
        SecChain["OperatorSecurityFilterChain (0.7.6c/e)\nOAuth2 RS256 JWT + OperatorAuthority Resolver"]
        GovRest["Governance, Timeline & Reconstruction REST Adapter (0.7.8b)\n/tramai/sovereign/governance/**"]
        AppRest["Approval Inbox & Decision Controllers (0.7.6)\n/tramai/sovereign/approvals/**"]
        CancelRest["Workflow Cancellation Controller (0.7.7m)\n/tramai/sovereign/workflows/**/cancel"]
        WorkloadRest["Workload Control-Plane Controller (0.7.1e / 0.7.8b)\n/control-plane/workloads/**"]
        DashStatic["DashboardAutoConfiguration & DashboardSettingsController\n/dashboard/** & /tramai-settings.js"]
    end

    subgraph HeadlessContracts["Authoritative Headless JVM Contracts"]
        CP["tramai-control-plane (0.7.1)\nWorkloadControlPlaneQueries\nWorkloadControlPlaneCommands\nWorkloadExposure"]
        SecGov["tramai-security (0.7.2-0.7.5)\nGovernanceQueryService (0.7.4e)\nSemanticTimelineQuery (0.7.5c)\nEvidenceBackedReconstructor (0.7.5d)"]
        SovOps["tramai-spring-boot-starter-sovereign-ops (0.7.6-0.7.7)\nApprovalInboxQueryService\nApprovalDecisionControlPlane\nWorkflowCancellationControlPlane\nOperatorAuthority"]
        Core["tramai-core\nWorkloadDeploymentIdentity\nGovernedRunScope\nOperatorPrincipal / OperatorCapability"]
    end

    TypedClient -->|"HTTPS + Authorization: Bearer <JWT>\nIf-Match / expectedVersion / expectedRevision"| SecChain
    SecChain --> GovRest
    SecChain --> AppRest
    SecChain --> CancelRest
    SecChain --> WorkloadRest

    GovRest --> SecGov
    AppRest --> SovOps
    CancelRest --> SovOps
    WorkloadRest --> CP

    CP --> Core
    SecGov --> Core
    SovOps --> Core
    SovOps --> SecGov
```

### Module Dependency Rules

- `tramai-dashboard` (JVM artifact) packages only static frontend assets (`META-INF/tramai-dashboard/**`), `DashboardAutoConfiguration`, `DashboardMarker`, and `DashboardSettingsController`. It depends only on `tramai-core`, `spring-boot-autoconfigure` (`compileOnly`), and `spring-webmvc` (`compileOnly`).
- `tramai-control-plane` and `tramai-security` **never** depend on `tramai-dashboard`, `tramai-server`, or `tramai-spring-boot-starter-sovereign-ops-rest`.
- HTTP adapters live in `tramai-spring-boot-starter-sovereign-ops-rest` (and `tramai-server` for workload registration) and are thin translation layers over the headless interfaces.

---

## 3. Typed API Client Architecture (`0.7.8b`)

The legacy 37-line `useApi.ts` composable (`apiGet<T>` only) is replaced in `0.7.8b` by a framework-agnostic TypeScript control-plane client layer under `tramai-dashboard/src/main/frontend/src/api/`:

1. **Transport & Request Builder (`httpTransport.ts`):**
   - Resolves `apiBaseUrl` from `window.__TRAMAI__?.apiBaseUrl ?? ''`.
   - Injects `Authorization: Bearer <token>` when an operator bearer token is present in the session auth context (never persists bearer tokens to `localStorage`; holds token in memory / `sessionStorage` or delegates to host auth proxy).
   - Supports `GET`, `POST`, and `PUT` (`DELETE` is deliberately omitted so legacy `DELETE /workflows/{name}/runs/{id}` cannot be called).
   - Accepts an optional `AbortSignal` on every request so route transitions cancel in-flight requests cleanly.
   - Extracts response headers (`ETag`, `Content-Type`) alongside parsed JSON bodies.
2. **Discriminated Result & Error Model (`types/errors.ts`):**
   - Every client operation returns a discriminated union `ControlPlaneResult<T>` rather than throwing untyped exceptions or collapsing errors into a generic string:
     - `Ok<T>(data: T, etag?: string)`
     - `Unauthenticated(status: 401, message: string)`
     - `Unauthorized(status: 403, reasonCode: string, message: string)` — preserves `ApprovalUnauthorizedReason.wireName` / `WorkflowUnauthorizedReason.wireName` (`missing-capability`, `role-not-permitted`, `approval-policy-unavailable`, `workflow-policy-unavailable`)
     - `NotFound(status: 404, reasonCode: string, detail?: string)` — distinguishes `workload-not-found`, `NOT_MATERIALIZED`, `NOT_AVAILABLE`, `tramai-workflow-not-found`
     - `PreconditionFailed(status: 409 | 412 | 428, kind: 'STALE' | 'PRECONDITION_REQUIRED' | 'INVALID_PRECONDITION', expectedVersion?: number, currentVersion?: number, detail: string)` — surfaces exact `expectedVersion` / `currentVersion` (or `expectedRevision` / `currentRevision`) for deterministic conflict recovery
     - `DomainConflict(status: 409, reasonCode: string, detail: string)` — e.g. `SCOPE_MISMATCH`, `UNSUPPORTED_FORMAT`, `INVALID_STORED_PROJECTION`, `CORRUPTED_EVIDENCE`, `EXPIRED`, `invalid-lifecycle-transition`, `configuration-rebinding`
     - `BadRequest(status: 400, reasonCode: string, detail: string)`
     - `TransportError(status: number, detail: string)`
3. **Domain-Scoped Client Modules:**
   - `workloadsApi.ts` — B1 operations (`listWorkloads`, `getWorkloadAuthoritative`, `updateWorkloadMetadata`, `transitionWorkloadLifecycle`)
   - `governanceApi.ts` — B2/B3 operations (`getGovernanceProjection`)
   - `timelineApi.ts` — B4 operations (`getSemanticTimeline`, `getForensicReconstruction`)
   - `approvalsApi.ts` — B5 operations (`searchApprovalInbox`, `getApprovalWorkItem`, `getApprovalStatus`, `approveRequest`, `denyRequest`)
   - `cancellationApi.ts` — B6 operations (`cancelWorkflowRun`)

---

## 4. Authentication and Authorization Boundaries

### 4.1 Authentication Boundary
- **Server Authority:** `OperatorAuthenticationAutoConfiguration` (`0.7.6c`) in `tramai-spring-boot-starter-sovereign-ops-rest` is the sole authentication enforcement point. It validates RS256 JWTs against server-configured `issuer`, `audience`, required `exp`, and `jwkSetUri` / `publicKey`, and resolves an immutable `OperatorPrincipal` -> `OperatorAuthority`.
- **No Caller-Claimed Identity:** No request DTO in Dashboard 2.0 may send `actorId`, `actorRole`, `resumedBy`, or `cancelledBy`. Actor attribution is derived exclusively on the server from `OperatorAuthority.subject` and `OperatorAuthority.issuer`.
- **Dashboard Token Handling:**
  - `window.__TRAMAI__.auth` (`required: boolean`, `provider: string`) informs the UI whether an operator bearer token must be supplied.
  - Even if a malicious user tampers with `window.__TRAMAI__.auth.required = false` in browser DevTools, every backend `/tramai/sovereign/**` (and protected `/control-plane/**`) endpoint independently rejects unauthenticated requests with `401 Unauthorized`.

### 4.2 Authorization Boundary
- **Server-Side Enforcement:**
  - Read operations (`GET /tramai/sovereign/governance/**`, `GET /tramai/sovereign/approvals/**`, `GET /control-plane/workloads/**`) require `OperatorCapability.INSPECT_GOVERNANCE` (or `DECIDE_APPROVAL` for approval inbox).
  - Workload mutations (`POST`/`PUT /control-plane/workloads/**`) require `OperatorCapability.ADMINISTER_WORKLOAD`.
  - Approval decisions (`POST /tramai/sovereign/approvals/{id}/approve|deny`) require `OperatorCapability.DECIDE_APPROVAL` **and** a matching `ApproverRole` in `OperatorApprovalPolicy` for the approval's `policyVersion`.
  - Workflow run cancellation (`POST /tramai/sovereign/workflows/{workflowName}/runs/{runId}/cancel`) requires `OperatorCapability.CANCEL_WORKFLOW` (or `CANCEL_RUN`) **and** a matching `ApproverRole` in `OperatorWorkflowCancellationPolicy` for `workflowName`.
- **UI Presentation vs Enforcement:**
  - Dashboard 2.0 views may disable action buttons when a resource is already terminal (`APPROVED`, `DENIED`, `CANCELLED`, `RETIRED`) or when a previous response indicated `403 Forbidden`, for operator ergonomics only.
  - UI button states are **never** an authorization control. When the server returns `403 Forbidden`, the dashboard displays the exact typed refusal code (`missing-capability`, `role-not-permitted`, `approval-policy-unavailable`, `workflow-policy-unavailable`).

---

## 5. Data Provenance & Completeness Model

Every datum rendered by Dashboard 2.0 must carry and display its authoritative backend provenance classification so operators never confuse observed telemetry with TramAI policy enforcement or incomplete projections with clean history:

| Surface / Contract | Provenance & Currency Fields | Mandatory UI Rendering Rule |
|---|---|---|
| **0.7.1 Workload Registration (`WorkloadRegistrationResponse`)** | `consistency: "AUTHORITATIVE" \| "PROJECTION"`, `stateVersion: number` | Render consistency badge (`AUTHORITATIVE` vs `PROJECTION`) and `stateVersion` (`v1`, `v2`, ...). |
| **0.7.4 Governance Read Model (`GovernanceProjectionView`)** | `decision.provenance: "AUTHORITATIVE_TRAMAI" \| "EXTERNAL_RUNTIME"`, `completeness.status: "COMPLETE" \| "INCOMPLETE"`, `completeness.reasons: string[]`, `sourceCurrency` (`EMPTY` vs `POPULATED`, `lastFoldedSequenceNumber`), `rawCoverage` (`rawEventsObserved`, `decisionFactsFolded`, `unclassifiedEventsSkipped`) | 1. Every decision row must badge `AUTHORITATIVE_TRAMAI` vs `EXTERNAL_RUNTIME` distinctly.<br>2. When `completeness.status === "INCOMPLETE"`, render a prominent warning banner listing every `GovernanceIncompletenessReason`.<br>3. When `GovernanceQueryResult` is `NOT_MATERIALIZED`, render `"Governance projection not materialized for this run"` — **never** `"No governance decisions / 0 violations"`. |
| **0.7.5 Semantic Timeline (`SemanticTimeline`)** | `entry.provenance: "AUTHORITATIVE_TRAMAI" \| "EXTERNAL_RUNTIME"`, `entry.causalLink` (`ROOT`, `FOLLOWS_SEQUENCE`, `UNLINKED(gapReason)`), `completeness.status: "COMPLETE" \| "INCOMPLETE"`, `completeness.auditVerification` (`NOT_PERFORMED`, `VERIFIED`, `INCOMPLETE`, `CORRUPTED`) | 1. Render explicit causal links and highlight any `UNLINKED` entry with its `TimelineCausalGapReason` (`MISSING_PREDECESSOR`, `NON_CONTIGUOUS_SEQUENCE`, `UNSUPPORTED_SOURCE_ORDER`).<br>2. Display `auditVerification` status explicitly (`NOT_PERFORMED` vs `VERIFIED` vs `INCOMPLETE` vs `CORRUPTED`).<br>3. Never fabricate per-attempt token counts, TTFT, or cost when absent from the backend contract (`DESIGN-0.7.5-MODEL-INVOCATION-TIMELINE.md` §4/§8). |
| **0.7.5 Forensic Reconstruction (`ReconstructionResult`)** | `entry.auditVerification` (`VERIFIED(eventHash, previousEventHash)` vs `UNVERIFIED(reason)`), `auditChainStatus` (`VERIFIED`, `INCOMPLETE`, `CORRUPTED`), `completeness` (`COMPLETE` vs `INCOMPLETE(reasons)`) | 1. Show per-entry cryptographic hash-chain verification (`eventHash`, `previousEventHash`, or `UnverifiedReason`).<br>2. Render `CORRUPTED_EVIDENCE` or `SCOPE_MISMATCH` as explicit forensic alert states, never as generic network errors. |

---

## 6. Concurrency, Version Preconditions, and Stale-Data Strategy

Dashboard 2.0 enforces optimistic concurrency across all three mutable control-plane domains. **Unconditional mutations and client-synthesized default versions (such as `version ?? 0`) are strictly forbidden.**

| Mutation Domain | Precondition Mechanism | Stale / Conflict Response | Client & UI Recovery Protocol |
|---|---|---|---|
| **0.7.1 Workload Metadata & Lifecycle (`PUT /control-plane/workloads/.../metadata\|lifecycle`)** | HTTP header `If-Match: "<stateVersion>"` (strong ETag obtained from `WorkloadRegistrationResponse.stateVersion` / `ETag` header) | `412 Precondition Failed` (`ProblemDetail` with `type = .../precondition-failed`, `currentVersion`, `expectedVersion`) or `428 Precondition Required` | 1. Client refuses to send `PUT` if `expectedVersion` is null/undefined/non-positive.<br>2. On `412`, client surfaces `PreconditionFailed(expectedVersion, currentVersion)`, prompts operator that state advanced to `currentVersion`, and triggers an authoritative `GET` re-read before allowing retry. |
| **0.7.6 Approval Decisions (`POST /tramai/sovereign/approvals/{id}/approve\|deny`)** | JSON body field `expectedVersion: number` (non-negative `Long` obtained from `ApprovalInboxItemResponse.version`, `ApprovalWorkItemResponse.version`, or `ApprovalStatusResponse.version`) | `409 Conflict` with `ApprovalControlPlaneResponse(status = "STALE", expectedVersion, currentVersion, message = "tramai-approval-version-stale")` (or `400 INVALID_PRECONDITION` if missing) | 1. Client validates `Number.isInteger(expectedVersion) && expectedVersion >= 0` before dispatch.<br>2. On `409 STALE`, client surfaces both `expectedVersion` and `currentVersion`, marks the local view stale, and reloads the approval work item (`GET /tramai/sovereign/approvals/{id}/work-item`). |
| **0.7.7 Workflow Run Cancellation (`POST /tramai/sovereign/workflows/{workflowName}/runs/{runId}/cancel`)** | JSON body field `expectedRevision: number` (non-negative `Long` from run checkpoint revision) + non-blank `reason: string` | `409 Conflict` with `WorkflowCancellationResponse(status = "STALE", expectedRevision, currentRevision, message = "tramai-workflow-version-conflict")` | 1. Client validates `Number.isInteger(expectedRevision) && expectedRevision >= 0` and `reason.trim().length > 0` before dispatch.<br>2. On `409 STALE`, client surfaces `expectedRevision` vs `currentRevision` and refreshes the run state before re-enabling cancellation. |

---

## 7. Protected-Data Exposure Rules (Quality Gate G3)

To preserve 0.7.0 Quality Gate G3 across the HTTP boundary and browser DOM/memory:

1. **Closed Allowlist DTOs Only:** Every response DTO consumed by `0.7.8b` (`WorkloadRegistrationResponse`, `GovernanceProjectionView`, `SemanticTimeline`, `ReconstructionResult`, `ApprovalInboxItemResponse`, `ApprovalWorkItemResponse`, `ApprovalStatusResponse`, `ApprovalControlPlaneResponse`, `WorkflowCancellationResponse`) uses a closed schema with zero `Any?`, `Map<String, Any?>`, or `JsonNode` payload properties.
2. **Forbidden Fields:** The client and HTTP adapters must never transmit, parse, store in Pinia/Vue state, log to `console`, or render:
   - Raw prompts, system instructions, or model completions
   - Tool call arguments or tool execution results (`argumentsDigest` only where part of internal store; excluded from REST projections)
   - `ConfigurationFingerprint` on any read or command-outcome response (`WorkloadExposure` invariant)
   - Approval `resumeToken` or `approvalTokenDigest`
   - Suspended invocation `replayEnvelope` bytes
   - Raw `WorkflowRunDetail.result` or unredacted `Throwable` stack traces / exception messages
3. **Scope Binding Enforcement:** Every governance, timeline, and reconstruction query from the dashboard must supply the full 5-part `GovernedRunScope` (`workloadId`, `environmentId`, `deploymentId`, `configurationId`, `configurationVersion`) alongside `workflowRunId`. If the stored record belongs to a different scope, the backend returns `ScopeMismatch` (`409 Conflict`) and the dashboard renders a scope-mismatch error without leaking the mismatched record's contents.

---

## 8. Read-Only vs Privileged Operations Classification

| Operation | Classification | Required `OperatorCapability` | Additional Policy Check | Side-Effect Guarantee |
|---|---|---|---|---|
| Read workload inventory / registration detail | **Read-Only** | `INSPECT_GOVERNANCE` | None | Zero state mutation |
| Query 0.7.4 governance projection | **Read-Only** | `INSPECT_GOVERNANCE` | Exact `GovernedRunScope` match | Zero state mutation |
| Query 0.7.5 semantic execution timeline | **Read-Only** | `INSPECT_GOVERNANCE` | Exact `GovernedRunScope` match | Zero state mutation |
| Execute 0.7.5 forensic reconstruction | **Read-Only** | `INSPECT_GOVERNANCE` | Exact `GovernedRunScope` match | **Side-effect-free** (zero provider, tool, approval, or network calls) |
| Search approval inbox / read work item | **Read-Only** | `INSPECT_GOVERNANCE` or `DECIDE_APPROVAL` | None | Zero state mutation |
| Register workload / update metadata / transition lifecycle | **Privileged Mutation** | `ADMINISTER_WORKLOAD` | Strong `If-Match` version CAS + lifecycle graph rules | Advances `WorkloadStateVersion` atomically |
| Approve / deny approval request | **Privileged Mutation** | `DECIDE_APPROVAL` | `OperatorApprovalPolicy` (`policyVersion` -> `ApproverRole`) + `expectedVersion` CAS | Commits approval decision + transactional audit outbox record |
| Cancel governed workflow run | **Privileged Mutation** | `CANCEL_WORKFLOW` (or `CANCEL_RUN`) | `OperatorWorkflowCancellationPolicy` (`workflowName` -> `ApproverRole`) + `expectedRevision` CAS | Commits terminal checkpoint cancellation + transactional audit outbox record |

---

## 9. Verification of Mandatory Architectural Invariants (Phase D)

| Invariant | How Preserved & Defended in Dashboard 2.0 Architecture | Verification Mechanism |
|---|---|---|
| **I1:** Dashboard is a replaceable client of headless APIs | All HTTP endpoints sit in `tramai-spring-boot-starter-sovereign-ops-rest` / `tramai-server` over headless JVM ports (`tramai-control-plane`, `tramai-security`, `tramai-spring-boot-starter-sovereign-ops`). `tramai-dashboard` contains only static UI assets and `/tramai-settings.js`. | Module dependency graph check (`verifyModuleMatrixDrift`) + headless contract tests run without `tramai-dashboard` on classpath. |
| **I2:** No governance rule is evaluated only in frontend code | Frontend contains zero policy, classification, trust-zone, candidate-authorization, viability, or role-mapping evaluation logic; it renders backend enum/reason codes verbatim. | Frontend unit tests verifying verbatim rendering of backend decision/refusal fixtures + absence of policy evaluation logic. |
| **I3:** No UI action bypasses server-side authentication or authorization | Every control-plane route is enrolled in `OperatorSecurityFilterChain` (OAuth2 RS256 JWT) and resolves `OperatorAuthority` server-side; legacy unauthenticated `DELETE /workflows/{name}/runs/{id}` is excluded from the client. | Spring MockMvc / HTTP adversarial tests (`401` on missing/invalid JWT, `403` on missing `OperatorCapability` or `ApproverRole`). |
| **I4:** No UI mutation executes without version/revision preconditions | Client TypeScript signatures require `expectedVersion: number` / `expectedRevision: number` and reject negative/NaN values before fetch; server controllers enforce `If-Match` (`412`/`428`) or body `expectedVersion`/`expectedRevision` (`400`/`409 STALE`). | Client precondition unit tests + controller CAS conflict discrimination tests (`409 STALE` / `412 Precondition Failed`). |
| **I5:** Observed, authoritative, derived, and incomplete data remain visibly distinct | Typed models preserve `QueryConsistency`, `GovernanceFactProvenance`, `TimelineFactProvenance`, `GovernanceProjectionCompleteness`, `TimelineCompleteness`, `ReconstructionCompleteness`, and `ReconstructionAuditChainStatus`. | Contract serialization tests + component rendering tests for `AUTHORITATIVE_TRAMAI` vs `EXTERNAL_RUNTIME` and `COMPLETE` vs `INCOMPLETE` / `NOT_MATERIALIZED`. |
| **I6:** Protected payloads are not exposed by default or through error paths | Response DTOs are closed allowlists; error responses return stable reason codes (`ProblemDetail` / typed status DTOs) without raw prompts, tool args, resume tokens, fingerprints, or raw `WorkflowRunDetail.result`. | Canary secret-leakage tests across all REST endpoints and client error normalizers. |
| **I7:** Forensic reconstruction remains side-effect-free | `GET /tramai/sovereign/governance/runs/{workflowRunId}/reconstruction` delegates solely to `EvidenceBackedReconstructor.reconstruct(...)`, which reads `SemanticTimelineQuery` and `AuditStore` with zero provider/tool/approval dependencies. | Reconstruction REST test with provider/tool/approval/network invocation traps proving zero external side effects. |
