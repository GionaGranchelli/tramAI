# TASK-0.7.8b — Typed Headless Control-Plane Client & Minimal HTTP Adapter Specification

**Title:** Implementation-Ready Specification for Dashboard 2.0 Typed Control-Plane Client and Required Headless HTTP Read Adapters
**Milestone:** `0.7.8b`
**Epic:** `0.7.8` — Dashboard 2.0 & Release Integration
**Target Integration Branch:** `epic/0.7.8-dashboard-integration` (targeting `release/0.7.0`)
**Working Branch:** `task/0.7.8b-control-plane-client`
**Dependencies:** `TASK-0.7.8a` (`AUDIT-0.7.8a-DASHBOARD-BASELINE.md`, `CONTRACT-0.7.8a-HEADLESS-API-MATRIX.md`, `DESIGN-0.7.8a-DASHBOARD-ARCHITECTURE.md`)
**Status:** Implementation-Ready Specification

---

## 1. Mission

Implement the typed, authority-preserving control-plane client layer in `tramai-dashboard` and the minimal, thin HTTP read/security adapters identified as `0.7.8b_REQUIRED` / `SECURITY_BLOCKER` in `CONTRACT-0.7.8a-HEADLESS-API-MATRIX.md` §4 (Gaps G1–G4), so that subsequent UI screen slices (`0.7.8c` Workloads, `0.7.8d` Policy/Routing/Evidence, `0.7.8e` Timeline/Reconstruction, `0.7.8f` Approvals/Cancellation) can be built purely against typed, tested client contracts without touching backend persistence or inventing client-side governance logic.

---

## 2. Explicit Scope & Non-Goals

### In Scope for `0.7.8b`
1. **Minimal Backend HTTP Read Adapters & Security Enrollment (`CONTRACT-0.7.8a-HEADLESS-API-MATRIX.md` §4 Gaps G1–G3):**
   - **G1:** Thin REST controller in `tramai-spring-boot-starter-sovereign-ops-rest` exposing read-only `GovernanceQueryService` (`0.7.4e`), `SemanticTimelineQuery` (`0.7.5c`), and `EvidenceBackedReconstructor` (`0.7.5d`) under `/tramai/sovereign/governance/runs/{workflowRunId}` behind `OperatorSecurityFilterChain` and `OperatorCapability.INSPECT_GOVERNANCE`.
   - **G2:** Read-only `listAuthoritative(): List<ClassifiedRead>` on `WorkloadControlPlaneQueries` (`findAll()` on `WorkloadRegistrationStore` / `InMemoryWorkloadRegistrationStore`) + `GET /control-plane/workloads` on `WorkloadControlPlaneController`, plus optional `OperatorAuthority` (`INSPECT_GOVERNANCE` for `GET`, `ADMINISTER_WORKLOAD` for `POST`/`PUT`) enforcement when operator security is active.
   - **G3:** `OperatorCapability.INSPECT_GOVERNANCE` (or `DECIDE_APPROVAL`) verification on `ApprovalInboxController` (`GET /tramai/sovereign/approvals`, `GET /tramai/sovereign/approvals/{approvalId}/work-item`) and `ApprovalControlPlaneController.getApproval` (`GET /tramai/sovereign/approvals/{approvalId}`) when `OperatorAuthority` resolution is active.
   - **Settings Escaping (`R-0.7.8a-06`):** Proper JSON/JS escaping of configuration strings in `DashboardSettingsController`.
2. **Typed Frontend Control-Plane Client Layer (`tramai-dashboard/src/main/frontend/src/api/`):**
   - Exact TypeScript domain models mirroring B1–B6 backend DTOs.
   - Authenticated HTTP transport supporting Bearer token injection, `ETag` / `If-Match` headers, body version/revision preconditions, and `AbortSignal`.
   - Discriminated error and result normalization (`ControlPlaneResult<T>`).
   - Typed client methods for Workloads (B1), Governance Evidence (B2/B3), Semantic Timeline & Forensic Reconstruction (B4), Approval Inbox & Decisions (B5), and Workflow Run Cancellation (B6).
3. **Frontend Test & Typecheck Infrastructure (`R-0.7.8a-05`):**
   - Configure deterministic TypeScript type-checking (`tsc --noEmit` / `vue-tsc`) and unit/contract tests (`vitest`) in `tramai-dashboard/src/main/frontend/package.json` and wire them into Gradle verification (`:tramai-dashboard:check`).
   - Contract fixture tests proving exact wire compatibility between backend Jackson serialization and frontend TypeScript client parsing/error normalization.

### Explicit Non-Goals for `0.7.8b`
- **Do NOT** build or redesign the Vue views/components for `0.7.8c` (Workload Inventory UI), `0.7.8d` (Governance/Policy UI), `0.7.8e` (Timeline/Reconstruction UI), or `0.7.8f` (Approval/Cancellation UI). Existing `.vue` views remain intact until their respective 0.7.8c–f tasks.
- **Do NOT** modify any domain governance logic in `tramai-security`, `tramai-engine`, or `tramai-control-plane` (beyond adding the read-only `listAuthoritative()` / `findAll()` query method for workload inventory).
- **Do NOT** reopen P0-A5 (`ProviderInputReleaseEvidence` projection) or add prompt/response/tool-payload capture.
- **Do NOT** introduce a second authentication or authorization mechanism.

---

## 3. Minimal Server Adapter Specification (Gaps G1–G3)

### 3.1 Gap G1 — `GovernanceInspectionRestController` (`tramai-spring-boot-starter-sovereign-ops-rest`)

- **Package:** `dev.tramai.spring.sovereign.ops.rest`
- **Activation:**
  - `@ConditionalOnProperty(prefix = "tramai.sovereign.ops", name = ["rest-control-plane-enabled"], havingValue = "true")`
  - Individual sub-controllers or bean conditions for `GovernanceQueryService`, `SemanticTimelineQuery`, and `EvidenceBackedReconstructor` so applications that wire a subset still start cleanly.
- **Base Route:** `@RequestMapping("/tramai/sovereign/governance/runs")` (covered by default `OperatorSecurityProperties.protectedPaths = listOf("/tramai/sovereign/**")`; also add `"/tramai/sovereign/governance/**"` to `effectiveProtectedPaths` in `OperatorAuthenticationAutoConfiguration` so custom `protectedPaths` cannot exclude it).
- **Mandatory Scope Parameters on all 3 endpoints:**
  - `@PathVariable workflowRunId: String`
  - `@RequestParam workloadId: String`
  - `@RequestParam environmentId: String`
  - `@RequestParam deploymentId: String`
  - `@RequestParam configurationId: String`
  - `@RequestParam configurationVersion: String`
  - Validated into `GovernedRunScope(WorkloadId(workloadId), EnvironmentId(environmentId), DeploymentId(deploymentId), ConfigurationId(configurationId), ConfigurationVersion(configurationVersion))`; any `IllegalArgumentException` maps to `400 Bad Request` (`invalid-governance-query-scope`) before service invocation.
- **Mandatory Capability Check on all 3 endpoints:**
  - Handler parameter `authority: OperatorAuthority`.
  - Check `authority.authorize(OperatorCapability.INSPECT_GOVERNANCE)`; if `OperatorAuthorizationResult.Denied`, return `403 Forbidden` with `{ "status": "UNAUTHORIZED", "workflowRunId": workflowRunId, "message": "missing-capability" }`.
- **Endpoint 1 — Governance Projection (`0.7.4e`):**
  - `GET /tramai/sovereign/governance/runs/{workflowRunId}`
  - Calls `governanceQueryService.query(GovernanceQueryRequest(workflowRunId, scope))`
  - Mapping:
    - `GovernanceQueryResult.Found(projection)` -> `200 OK` with `GovernanceQueryHttpResponse(status = "FOUND", workflowRunId = workflowRunId, projection = projection.toDto())`
    - `GovernanceQueryResult.NotMaterialized(runId, scope)` -> `404 Not Found` with `GovernanceQueryHttpResponse(status = "NOT_MATERIALIZED", workflowRunId = runId)`
    - `GovernanceQueryResult.UnsupportedFormat(runId, storedFormatVersion)` -> `409 Conflict` with `GovernanceQueryHttpResponse(status = "UNSUPPORTED_FORMAT", workflowRunId = runId, storedFormatVersion = storedFormatVersion)`
    - `GovernanceQueryResult.InvalidStoredProjection(runId, reason)` -> `409 Conflict` with `GovernanceQueryHttpResponse(status = "INVALID_STORED_PROJECTION", workflowRunId = runId, message = reason)`
- **Endpoint 2 — Semantic Execution Timeline (`0.7.5c`):**
  - `GET /tramai/sovereign/governance/runs/{workflowRunId}/timeline`
  - Calls `semanticTimelineQuery.timeline(TimelineRequest(workflowRunId, scope))`
  - Mapping:
    - `SemanticTimeline.Found(...)` -> `200 OK` with `SemanticTimelineHttpResponse(status = "FOUND", ...)`
    - `SemanticTimeline.NotMaterialized(...)` -> `404 Not Found` with `status = "NOT_MATERIALIZED"`
    - `SemanticTimeline.ScopeMismatch(runId, requestedScope)` -> `409 Conflict` with `status = "SCOPE_MISMATCH"` (never leaks the stored mismatched scope or entries)
    - `SemanticTimeline.UnsupportedFormat(runId, storedFormatVersion)` -> `409 Conflict` with `status = "UNSUPPORTED_FORMAT"`
    - `SemanticTimeline.InvalidStoredProjection(runId, reason)` -> `409 Conflict` with `status = "INVALID_STORED_PROJECTION"`, `message = reason`
- **Endpoint 3 — Forensic Reconstruction (`0.7.5d`):**
  - `GET /tramai/sovereign/governance/runs/{workflowRunId}/reconstruction`
  - Calls `evidenceBackedReconstructor.reconstruct(workflowRunId, scope)`
  - Mapping:
    - `ReconstructionResult.Reconstructed(...)` -> `200 OK` with `ReconstructionHttpResponse(status = "RECONSTRUCTED", ...)`
    - `ReconstructionResult.NotAvailable(runId, scope, reason)` -> `404 Not Found` with `status = "NOT_AVAILABLE"`, `message = reason.name`
    - `ReconstructionResult.ScopeMismatch(runId, requestedScope)` -> `409 Conflict` with `status = "SCOPE_MISMATCH"`
    - `ReconstructionResult.CorruptedEvidence(runId, scope, reason, detail)` -> `409 Conflict` with `status = "CORRUPTED_EVIDENCE"`, `reasonCode = reason.name`, `message = detail`

### 3.2 Gap G2 — Workload Inventory Read Query (`tramai-control-plane` & `tramai-server`)

1. **`WorkloadRegistrationStore.findAll()` (`tramai-control-plane`):**
   - Add `suspend fun findAll(): List<RegisteredWorkload>` to `WorkloadRegistrationStore`.
   - Implement in `InMemoryWorkloadRegistrationStore` returning `byScope.values.sortedWith(compareBy({ it.identity.workloadId.value }, { it.identity.environmentId.value }, { it.identity.deploymentId.value }))`.
2. **`WorkloadControlPlaneQueries.listAuthoritative()` (`tramai-control-plane`):**
   - Add `suspend fun listAuthoritative(): List<ClassifiedRead>` to `WorkloadControlPlaneQueries`.
   - Implement in `WorkloadRegistrationAuthority` mapping each `RegisteredWorkload` via `ClassifiedRead(exposure = WorkloadExposure.from(it), consistency = QueryConsistency.AUTHORITATIVE, observedVersion = it.stateVersion)`.
3. **`WorkloadControlPlaneController.listAuthoritative()` (`tramai-server`):**
   - Expose `@GetMapping fun listAuthoritative(): List<WorkloadRegistrationResponse>` on `WorkloadControlPlaneController` (`/control-plane/workloads`), mapping `queries.listAuthoritative().map(ClassifiedRead::toResponse)`.

### 3.3 Gap G3 — Capability Check on Approval Read Endpoints (`tramai-spring-boot-starter-sovereign-ops-rest`)

- Update `ApprovalInboxController.search`, `ApprovalInboxController.getWorkItem`, and `ApprovalControlPlaneController.getApproval` to accept `authority: OperatorAuthority` and verify:
  ```kotlin
  if (!authority.holds(OperatorCapability.INSPECT_GOVERNANCE) && !authority.holds(OperatorCapability.DECIDE_APPROVAL)) {
      // return 403 Forbidden with non-sensitive missing-capability response
  }
  ```

---

## 4. Typed Frontend Client & Model Specification (`tramai-dashboard/src/main/frontend/src/api/`)

### 4.1 Directory Structure

```text
tramai-dashboard/src/main/frontend/src/api/
  index.ts
  httpTransport.ts
  authContext.ts
  types/
    common.ts          # GovernedRunScope, WorkloadDeploymentIdentity, ControlPlaneResult<T>, ControlPlaneError
    workload.ts        # WorkloadRegistrationResponse, WorkloadLifecycleState, UpdateMetadataRequest, TransitionLifecycleRequest
    governance.ts      # GovernanceProjectionView, GovernanceDecisionSummary, GovernanceQueryHttpResponse, etc.
    timeline.ts        # SemanticTimelineHttpResponse, TimelineEntry, TimelineCausalLink, TimelineCompleteness
    reconstruction.ts  # ReconstructionHttpResponse, ReconstructedDecision, ReconstructionAuditChainStatus
    approval.ts        # ApprovalInboxItemResponse, ApprovalInboxListResponse, ApprovalStatusResponse, ApproveDenyRequest, ApprovalControlPlaneResponse
    cancellation.ts    # CancelWorkflowRunRequest, WorkflowCancellationResponse
  clients/
    workloadsClient.ts
    governanceClient.ts
    timelineClient.ts
    approvalsClient.ts
    cancellationClient.ts
```

### 4.2 Core Identity & Discriminated Result Types (`types/common.ts`)

```typescript
export interface GovernedRunScope {
  readonly workloadId: string
  readonly environmentId: string
  readonly deploymentId: string
  readonly configurationId: string
  readonly configurationVersion: string
}

export type ControlPlaneError =
  | { readonly kind: 'UNAUTHENTICATED'; readonly status: 401; readonly message: string }
  | { readonly kind: 'UNAUTHORIZED'; readonly status: 403; readonly reasonCode: string; readonly message: string }
  | { readonly kind: 'NOT_FOUND'; readonly status: 404; readonly reasonCode: string; readonly message: string }
  | {
      readonly kind: 'PRECONDITION_FAILED'
      readonly status: 400 | 409 | 412 | 428
      readonly reasonCode: 'STALE' | 'PRECONDITION_REQUIRED' | 'INVALID_PRECONDITION'
      readonly expectedVersion?: number
      readonly currentVersion?: number
      readonly message: string
    }
  | {
      readonly kind: 'DOMAIN_CONFLICT'
      readonly status: 409
      readonly reasonCode: string
      readonly message: string
      readonly storedFormatVersion?: number
    }
  | { readonly kind: 'BAD_REQUEST'; readonly status: 400; readonly reasonCode: string; readonly message: string }
  | { readonly kind: 'TRANSPORT_ERROR'; readonly status: number; readonly message: string }

export type ControlPlaneResult<T> =
  | { readonly ok: true; readonly data: T; readonly etag?: string }
  | { readonly ok: false; readonly error: ControlPlaneError }
```

### 4.3 Domain Model Contracts

1. **Workload Models (`types/workload.ts`):**
   - `WorkloadLifecycleState = 'ACTIVE' | 'SUSPENDED' | 'RETIRED'`
   - `QueryConsistency = 'AUTHORITATIVE' | 'PROJECTION'`
   - `WorkloadRegistrationView`: `workloadId`, `environmentId`, `deploymentId`, `configurationId`, `configurationVersion`, `owner`, `purpose`, `lifecycle: WorkloadLifecycleState`, `stateVersion: number`, `consistency: QueryConsistency` (never includes `configurationFingerprint`).
   - `UpdateWorkloadMetadataInput`: `workloadId`, `environmentId`, `deploymentId`, `expectedVersion: number`, `owner: string`, `purpose: string`.
   - `TransitionWorkloadLifecycleInput`: `workloadId`, `environmentId`, `deploymentId`, `expectedVersion: number`, `lifecycle: WorkloadLifecycleState`.
2. **Governance Projection Models (`types/governance.ts`):**
   - `GovernanceFactCategory = 'POLICY_DECISION' | 'DLP_REDACTION' | 'APPROVAL_LIFECYCLE' | 'MODEL_SELECTION' | 'TOOL_PERMISSION'`
   - `GovernanceFactProvenance = 'AUTHORITATIVE_TRAMAI' | 'EXTERNAL_RUNTIME'`
   - `GovernanceDecisionOutcome = 'ALLOW' | 'DENY' | 'ALLOW_WITH_REDACTION' | 'REQUIRE_APPROVAL' | 'APPROVED' | 'DENIED' | 'EXPIRED' | 'CANCELLED' | 'UNKNOWN'`
   - `GovernanceIncompletenessReason = 'EMPTY_AUDIT_STREAM' | 'UNCLASSIFIED_AUDIT_EVENTS_SKIPPED' | 'UNKNOWN_DECISION_OUTCOME_OBSERVED' | 'AUDIT_SEQUENCE_GAP_DETECTED'`
   - `GovernanceDecisionSummary`: `eventId`, `sequenceNumber`, `timestampEpochMillis`, `category`, `provenance`, `enforcementPoint`, `outcome`, `reasonCode`, `policyId: string | null`, `policyVersion: string | null`, `ruleId: string | null`.
   - `GovernanceProjectionView`: `formatVersion`, `workflowRunId`, `governanceScope: GovernedRunScope`, `materializedAtEpochMillis`, `sourceCurrency`, `rawCoverage`, `completeness`, `decisions: readonly GovernanceDecisionSummary[]`.
3. **Timeline & Reconstruction Models (`types/timeline.ts`, `types/reconstruction.ts`):**
   - `TimelineCausalLink`: discriminated by `type: 'ROOT' | 'FOLLOWS_SEQUENCE' | 'UNLINKED'` (`previousSequenceNumber?: number`, `gapReason?: 'MISSING_PREDECESSOR' | 'NON_CONTIGUOUS_SEQUENCE' | 'UNSUPPORTED_SOURCE_ORDER'`).
   - `TimelineAuditVerification`: discriminated by `status: 'NOT_PERFORMED' | 'VERIFIED' | 'INCOMPLETE' | 'CORRUPTED'` (`verifiedEventCount?: number`, `reason?: string`).
   - `TimelineEntry`: `sequenceNumber`, `eventId`, `occurredAtEpochMillis`, `category`, `provenance`, `enforcementPoint`, `outcome`, `reasonCode`, `policyRef: { policyId: string | null; policyVersion: string | null; ruleId: string | null } | null`, `causalLink: TimelineCausalLink`.
   - `ReconstructedAuditVerification`: discriminated by `status: 'VERIFIED' | 'UNVERIFIED'` (`eventHash?: string`, `previousEventHash?: string | null`, `reason?: 'AUDIT_EVENT_MISSING' | 'AUDIT_CHAIN_CORRUPTED' | 'EVENT_IDENTITY_MISMATCH'`).
   - `ReconstructedDecision`: `timelineEntry: TimelineEntry`, `auditVerification: ReconstructedAuditVerification`.
   - `ReconstructionAuditChainStatus`: discriminated by `status: 'VERIFIED' | 'INCOMPLETE' | 'CORRUPTED'` (`verifiedEventCount?: number`, `missingEventIds?: readonly string[]`, `reason?: string`).
4. **Approval & Cancellation Models (`types/approval.ts`, `types/cancellation.ts`):**
   - `ApprovalInboxItemView` / `ApprovalWorkItemView` (`14` safe fields + `version: number`).
   - `ApprovalStatusView` (`approvalId`, `status`, `version`, `requestedBy`, `requestedAt`, `expiresAt`, `decidedBy`, `decidedAt`, `continuationStatus`).
   - `ApprovalDecisionInput`: `approvalId: string`, `expectedVersion: number`, `comment?: string`, `correlationId?: string` (no `actorId` or `actorRole`).
   - `CancelWorkflowRunInput`: `workflowName: string`, `runId: string`, `expectedRevision: number`, `reason: string`, `correlationId?: string`.

### 4.4 Mandatory Client Precondition Guards

Before issuing any HTTP request, the client functions must enforce:
1. `updateWorkloadMetadata` / `transitionWorkloadLifecycle`: if `!Number.isInteger(input.expectedVersion) || input.expectedVersion < 1`, return `{ ok: false, error: { kind: 'PRECONDITION_FAILED', status: 428, reasonCode: 'PRECONDITION_REQUIRED', message: 'Valid positive expectedVersion is required' } }` without calling `fetch`. Sets header `If-Match: "${input.expectedVersion}"`.
2. `approveRequest` / `denyRequest`: if `!Number.isInteger(input.expectedVersion) || input.expectedVersion < 0`, return `{ ok: false, error: { kind: 'PRECONDITION_FAILED', status: 400, reasonCode: 'INVALID_PRECONDITION', message: 'tramai-approval-invalid-expected-version' } }` without calling `fetch`.
3. `cancelWorkflowRun`: if `!Number.isInteger(input.expectedRevision) || input.expectedRevision < 0`, return `{ ok: false, error: { kind: 'PRECONDITION_FAILED', status: 400, reasonCode: 'INVALID_PRECONDITION', message: 'tramai-cancellation-invalid-expected-revision' } }` without calling `fetch`; if `!input.reason || input.reason.trim().length === 0`, return `BAD_REQUEST` (`tramai-cancellation-blank-reason`) without calling `fetch`.
4. `getGovernanceProjection` / `getSemanticTimeline` / `getForensicReconstruction`: if any of the 5 `GovernedRunScope` fields or `workflowRunId` is blank, return `BAD_REQUEST` (`invalid-governance-query-scope`) without calling `fetch`.

---

## 5. Required Test Doubles, Contract Fixtures, and Verification Suite (`0.7.8b`)

### 5.1 Backend Adapter & Security Tests (`tramai-spring-boot-starter-sovereign-ops-rest`, `tramai-control-plane`, `tramai-server`)

1. **`GovernanceInspectionControllerTest` & `GovernanceInspectionSecurityAdversarialTest`:**
   - Unauthenticated requests to `/tramai/sovereign/governance/runs/{id}`, `/timeline`, and `/reconstruction` are rejected with `401 Unauthorized`.
   - Requests with a valid JWT lacking `OperatorCapability.INSPECT_GOVERNANCE` (e.g. holding only `DECIDE_APPROVAL` or `CANCEL_WORKFLOW`) are rejected with `403 Forbidden` (`missing-capability`).
   - Requests with blank/invalid `GovernedRunScope` parameters fail closed with `400 Bad Request`.
   - `Found` / `Reconstructed` responses serialize all fields accurately and pass canary checks proving zero secret/prompt/tool-argument leakage.
   - `NotMaterialized` / `NotAvailable` map to `404 Not Found` with typed status payload.
   - `ScopeMismatch` / `UnsupportedFormat` / `InvalidStoredProjection` / `CorruptedEvidence` map to `409 Conflict` with typed status payload and never leak data from another scope.
   - Reconstruction endpoint test with failing provider/tool/approval traps proves zero external side effects during HTTP invocation.
2. **Approval Read Capability Tests (`ApprovalInboxControllerTest`, `PrivilegedControlBoundaryRestAdversarialTest`):**
   - Authenticated operator without `INSPECT_GOVERNANCE` or `DECIDE_APPROVAL` receives `403 Forbidden` on `GET /tramai/sovereign/approvals`, `GET /tramai/sovereign/approvals/{id}/work-item`, and `GET /tramai/sovereign/approvals/{id}`.
3. **Workload Inventory Tests (`WorkloadControlPlaneContractTest`, `WorkloadControlPlaneControllerTest`):**
   - `listAuthoritative()` returns deterministic sorted list of `ClassifiedRead` exposures and never reflects `ConfigurationFingerprint`.
   - `GET /control-plane/workloads` returns `200 OK` JSON array of `WorkloadRegistrationResponse`.

### 5.2 Frontend Client Contract & Boundary Tests (`tramai-dashboard`)

1. **Contract Fixture Parity Tests (`src/api/__tests__/contractFixtures.spec.ts`):**
   - Golden JSON fixtures matching the exact wire payloads produced by backend controllers for B1–B6 (`WorkloadRegistrationResponse`, `GovernanceQueryHttpResponse`, `SemanticTimelineHttpResponse`, `ReconstructionHttpResponse`, `ApprovalInboxListResponse`, `ApprovalControlPlaneResponse`, `WorkflowCancellationResponse`, and RFC 7807 `ProblemDetail`).
2. **Precondition & Error Normalization Tests (`src/api/__tests__/errorNormalization.spec.ts`):**
   - Verifies that missing/negative `expectedVersion` or `expectedRevision` fails closed before network dispatch.
   - Verifies that `409 STALE` (approvals/cancellation) and `412 Precondition Failed` (workloads) map to `PRECONDITION_FAILED` preserving `expectedVersion` and `currentVersion`.
   - Verifies that `401` maps to `UNAUTHENTICATED`, `403` maps to `UNAUTHORIZED` with exact `reasonCode` (`missing-capability`, `role-not-permitted`, etc.), and `404` / `409` domain outcomes (`NOT_MATERIALIZED`, `SCOPE_MISMATCH`, `CORRUPTED_EVIDENCE`) preserve their exact discriminator.
3. **Authentication Header & AbortSignal Tests (`src/api/__tests__/httpTransport.spec.ts`):**
   - Verifies `Authorization: Bearer <token>` injection when token is configured and omission when unset.
   - Verifies `If-Match: "<version>"` header formatting on workload mutations.
   - Verifies `AbortController` cancellation propagation.

---

## 6. Acceptance Criteria for `0.7.8b`

1. All Gaps G1–G3 HTTP adapters and security checks are implemented and covered by discriminating MockMvc/HTTP tests (including adversarial `401`/`403`/`409`/`412` cases).
2. Typed TypeScript client under `tramai-dashboard/src/main/frontend/src/api/` covers B1–B6 operations with zero `any` types in public client contracts.
3. Frontend typecheck (`tsc --noEmit` / `vue-tsc`) and Vitest unit/contract suite execute cleanly and are wired into `./gradlew :tramai-dashboard:check`.
4. `./gradlew verifyPr` and all repository quality gates pass with zero new baseline deviations.
