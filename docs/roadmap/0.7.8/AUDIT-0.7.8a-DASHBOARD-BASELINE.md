# AUDIT-0.7.8a — Dashboard Baseline & Authority-Boundary Audit

**Title:** Dashboard 2.0 Baseline Architecture, Existing Functionality, and Authority-Boundary Audit
**Task:** `TASK-0.7.8a`
**Epic:** `0.7.8` — Dashboard 2.0 & Release Integration
**Release:** `0.7.0`
**Baseline Branch:** `release/0.7.0` (synchronized into `epic/0.7.8-dashboard-integration`)
**Exact Baseline SHA:** `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7` (includes PR #603, `TASK-0.7.0-P0A-RELEASE-AUDIT-CLOSURE`)
**Date:** 2026-11-30
**Status:** Authoritative Baseline Record (Production behavior changes: None)

---

## 1. Baseline & Prerequisite Verification

| Item | Verified Fact | Evidence |
|---|---|---|
| Release branch baseline | `release/0.7.0` at commit `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7` | `git rev-parse origin/release/0.7.0` |
| Epic branch | `epic/0.7.8-dashboard-integration` synchronized at `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7` | `git rev-parse origin/epic/0.7.8-dashboard-integration` |
| Task branch | `task/0.7.8a-dashboard-api-inventory` branched from `epic/0.7.8-dashboard-integration` | `git rev-parse HEAD` |
| PR #603 (`TASK-0.7.0-P0A-RELEASE-AUDIT-CLOSURE`) | Merged into `release/0.7.0` at `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7` (commit `78157a2ef05a32eea9443b65c6209122f873f8e6`) | `docs/roadmap/0.7.0/AUDIT-0.7.0-P0A-CLOSURE.md` |
| P0-A5 status | `NOT_REQUIRED` — `ProviderInputReleaseEvidence` remains a pure-JVM content-free diagnostic/recorder seam and is not projected into 0.7.4/0.7.5/0.7.8 contracts | `docs/roadmap/0.7.0/AUDIT-0.7.0-P0A-CLOSURE.md` §3–§4 |
| Epic 0.7.1–0.7.7 dependencies | All merged into `release/0.7.0` prior to `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7` | `docs/roadmap/0.7.0/README.md` |

---

## 2. Current Frontend Architecture & Build System (`tramai-dashboard`)

### 2.1 Build and Packaging

- **Gradle module:** `:tramai-dashboard` (`tramai-dashboard/build.gradle.kts`)
- **Gradle plugins:** `tramai.kotlin-conventions`, `tramai.publishing-conventions`, `com.github.node-gradle.node` (`7.1.0`)
- **JVM runtime dependencies:**
  - `project(":tramai-core")`
  - `org.springframework.boot:spring-boot-autoconfigure` (`compileOnly`)
  - `org.springframework:spring-webmvc` (`compileOnly`)
- **Node/Frontend toolchain:**
  - Node.js `22.12.0` (`download = true`), npm `10.9.2`
  - Working directory: `tramai-dashboard/src/main/frontend`
  - Build task: `buildDashboard` runs `npm run build` (`vite build`), outputting static assets into `tramai-dashboard/build/frontend-dist`, which `processResources` packages under `META-INF/tramai-dashboard/` inside the published JAR.
- **Frontend dependencies (`tramai-dashboard/src/main/frontend/package.json`):**
  - Runtime: `vue` (`^3.4.21`), `vue-router` (`^4.3.0`), `pinia` (`^2.1.7`)
  - Dev: `typescript` (`^5.4.2`), `vite` (`^5.2.0`), `@vitejs/plugin-vue` (`^5.0.4`)
  - **Testing gap:** `package.json` defines only `"dev": "vite"`, `"build": "vite build"`, and `"preview": "vite preview"`. No unit/component test runner (`vitest`, `@vue/test-utils`) or typecheck script (`vue-tsc`) is configured in `package.json`, and `tramai-dashboard/src/test` does not exist (`:tramai-dashboard:test` reports `NO-SOURCE`).

### 2.2 Spring Boot Serving & Runtime Configuration Injection

1. **`DashboardAutoConfiguration` (`tramai-dashboard/src/main/kotlin/dev/tramai/dashboard/DashboardAutoConfiguration.kt`):**
   - Activated when Spring `WebMvcConfigurer` is on the classpath and `tramai.dashboard.enabled=true` (`matchIfMissing = true`).
   - Maps `/dashboard/**` to `classpath:/META-INF/tramai-dashboard/`.
   - Registers view controllers forwarding `/dashboard` and `/dashboard/` to `/dashboard/index.html`.
   - Registers `DashboardMarker` bean (`DashboardAutoConfiguration.DashboardMarker`).
2. **`DashboardSettingsController` (`tramai-dashboard/src/main/kotlin/dev/tramai/dashboard/DashboardSettingsController.kt`):**
   - Exposes `GET /tramai-settings.js` (`application/javascript`).
   - Loaded synchronously by `tramai-dashboard/src/main/frontend/index.html` via `<script src="/tramai-settings.js"></script>` before `/src/main.ts`.
   - Injects `window.__TRAMAI__`:
     ```javascript
     window.__TRAMAI__ = {
       apiBaseUrl: "<tramai.dashboard.api-base-url, default ''>",
       features: {
         auditLog: true,
         workerManagement: true,
         scheduleManagement: true
       },
       auth: {
         required: <tramai.dashboard.auth-required, default false>,
         provider: "<tramai.dashboard.auth-provider, default 'none'>"
       }
     };
     ```
   - **Security note on `DashboardSettingsController`:** `apiBaseUrl` and `authProvider` are interpolated into a multi-line JavaScript string literal (`"$apiBaseUrl"`, `"$authProvider"`) without JSON/JS string escaping. While derived from server configuration properties rather than request parameters, configuration values containing quotes or newlines could break script syntax.

### 2.3 Application Entry Points, Routing, and State Management

- **HTML Entry Point:** `tramai-dashboard/src/main/frontend/index.html` (mounts `#app`, loads `/tramai-settings.js` and `/src/main.ts`).
- **JS Entry Point:** `tramai-dashboard/src/main/frontend/src/main.ts`:
  - Creates the Vue application from `App.vue`.
  - Installs Pinia (`createPinia()`) — **note:** no Pinia stores exist anywhere in `src/main/frontend/src/`; all state is held in component-local `ref(...)` variables.
  - Installs Vue Router (`src/router/index.ts`).
- **Router (`tramai-dashboard/src/main/frontend/src/router/index.ts`):**
  - Uses `createWebHashHistory()` with 7 routes:
    1. `/` (`workflows` -> `WorkflowListView.vue`)
    2. `/workflows/:name/runs` (`run-history` -> `RunHistoryView.vue`)
    3. `/workflows/:name/runs/:id` (`run-detail` -> `RunDetailView.vue`)
    4. `/workers` (`workers` -> `WorkerListView.vue`)
    5. `/schedules` (`schedules` -> `ScheduleListView.vue`)
    6. `/settings` (`settings` -> `SettingsView.vue`)
    7. `/audit` (`audit` -> `AuditLogView.vue`)
- **Navigation Layout (`tramai-dashboard/src/main/frontend/src/App.vue`):**
  - Static sidebar linking unconditionally to `/`, `/workers`, `/schedules`, `/audit`, and `/settings`.
  - Does not read `window.__TRAMAI__.features` or `window.__TRAMAI__.auth` to hide or gate navigation links.

### 2.4 HTTP Client, SSE Client, Authentication, and Error Handling

1. **HTTP Client (`tramai-dashboard/src/main/frontend/src/composables/useApi.ts`):**
   - Implements only a single function: `apiGet<T>(path: string, params?: Record<string, string>): Promise<ApiResponse<T>>`.
   - **No mutation methods (`POST`, `PUT`, `DELETE`) exist in `useApi.ts`.**
   - **No authentication headers:** `fetch(buildUrl(path, params))` sends no `Authorization: Bearer <token>` header, no CSRF token, and does not inspect `window.__TRAMAI__.auth`.
   - **No concurrency/ETag handling:** Does not read `ETag` response headers or send `If-Match` / `expectedVersion` / `expectedRevision`.
   - **Error normalization:** Collapses all non-2xx HTTP responses into `{ data: null, error: "HTTP ${res.status}: ${res.statusText}", status: res.status }`, discarding RFC 7807 `ProblemDetail` bodies (`type`, `title`, `detail`) and typed control-plane refusal payloads (`status`, `message`, `currentVersion`, `expectedVersion`).
   - **No caching, request cancellation, or retry control:** Every view calls `apiGet` inside `onMounted` with no `AbortController` on unmount.
2. **Server-Sent Events Client (`tramai-dashboard/src/main/frontend/src/composables/useSSE.ts`):**
   - Wraps browser `EventSource(`${window.__TRAMAI__?.apiBaseUrl ?? ''}${url}`)`.
   - Listens for unnamed events plus a hardcoded list of named events: `workerOnline`, `workerOffline`, `workerList`, `scheduleTick`, `scheduleMisfire`.
   - Reconnects automatically every 3,000 ms on any error (`eventSource.onerror`), indefinitely until component unmount, without backoff or HTTP 401/403 terminal detection.
   - Note: Browser `EventSource` cannot send custom `Authorization: Bearer` headers.

### 2.5 Separate Preview Approval Reviewer UI (`tramai-spring-boot-starter-sovereign-ops-rest`)

In addition to `tramai-dashboard`, a standalone single-file HTML preview UI exists in `tramai-spring-boot-starter-sovereign-ops-rest`:
- **Controller:** `ApprovalReviewerUiController` (`GET /tramai/sovereign/reviewer`, returning `reviewer-ui.html`).
- **Source:** `tramai-spring-boot-starter-sovereign-ops-rest/src/main/resources/dev/tramai/spring/sovereign/ops/rest/reviewer-ui.html`.
- **Behavior:** Calls `GET /tramai/sovereign/approvals?status=...&limit=50` and `POST /tramai/sovereign/approvals/{id}/approve|deny`.
- **Authority-boundary defect in `reviewer-ui.html` (lines 165–174):**
  - Sends no `Authorization` header (relies on ambient browser state or `tramai.sovereign.ops.security.enabled=false`).
  - Still sends legacy untrusted fields `actorId: 'reviewer:local'` and `actorRole: item?.requiredRole || 'reviewer'` in the JSON POST body alongside `expectedVersion`. (The backend `ApproveDenyRequest` in 0.7.6e removed `actorId` and `actorRole` and resolves `OperatorAuthority` strictly from the verified JWT, so those body fields are ignored when Jackson `FAIL_ON_UNKNOWN_PROPERTIES` is false or rejected when true.)

---

## 3. Per-Surface Baseline Audit Table

Every existing UI surface across `tramai-dashboard` and the preview reviewer UI is recorded below.

| Surface | Source | Backend dependency | Data authority | Authentication | Authorization | Risk | Action |
|---|---|---|---|---|---|---|---|
| App Shell & Sidebar (`App.vue`) | `tramai-dashboard/src/main/frontend/src/App.vue` (`default`) | `GET /tramai-settings.js` (`DashboardSettingsController.settingsJs`) | Configuration-derived (`window.__TRAMAI__`) | None (`GET /tramai-settings.js` is unauthenticated) | None (all nav links rendered unconditionally; ignores `features` & `auth`) | Exposes unauthenticated navigation to legacy prototype routes (`/workers`, `/schedules`, `/audit`) that are not part of governed 0.7.0 control plane | **Adapt** — Replace navigation with 0.7.8 governed surfaces (Workloads, Governed Runs & Governance Evidence, Timeline & Reconstruction, Approvals & Runtime Controls) and operator auth session indicator |
| Workflows List (`/` -> `WorkflowListView`) | `tramai-dashboard/src/main/frontend/src/views/WorkflowListView.vue` (`default`) | `GET /workflows` (`WorkflowController.listWorkflows`) | Observed in-process registry (`WorkflowRegistry.list()`, returns only `[{ name }]`) | None (`WorkflowController` has no authentication boundary; 0.7.6 F3) | None | Conflates in-memory `WorkflowRegistry` executable definitions with 0.7.1 authoritative `RegisteredWorkload` deployments; shows zero workload identity, owner, purpose, environment, lifecycle, or configuration version/fingerprint facts | **Replace** — Replace with 0.7.8c Workload Inventory & Detail view backed by 0.7.1 `WorkloadControlPlaneQueries` (`WorkloadExposure`) while keeping workflow definition association explicit |
| Run History (`/workflows/:name/runs` -> `RunHistoryView`) | `tramai-dashboard/src/main/frontend/src/views/RunHistoryView.vue` (`default`) | `GET /workflows/{name}/runs` (`WorkflowController.listRuns`) | Observed in-memory runtime store (`WorkflowRunStore.list`, bounded ring buffer of 1,000 runs) | None (`WorkflowController` unauthenticated; 0.7.6 F3) | None | Displays ephemeral in-memory `WorkflowRunStore` summaries (`workflowId`, `status`, `definitionVersion`, `currentStep`) without governed run attribution (`GovernedRunIdentity` / `WorkloadDeploymentIdentity`) or durability status | **Adapt** — Clarify data provenance (`OBSERVED_RUNTIME` vs `AUTHORITATIVE_GOVERNANCE`), surface governed deployment identity and run revision, and link to 0.7.4 governance projection and 0.7.5 semantic timeline |
| Run Detail (`/workflows/:name/runs/:id` -> `RunDetailView`) | `tramai-dashboard/src/main/frontend/src/views/RunDetailView.vue` (`default`) | `GET /workflows/{name}/runs/{id}` (`WorkflowController.getRun`) | Observed in-memory runtime store (`WorkflowRunStore.get`) | None (`WorkflowController` unauthenticated; 0.7.6 F3) | None | **Critical Protected-Data & Provenance Risk:** `WorkflowRunDetail` returns `result: Any?` and `error: String?` directly from in-memory workflow execution (`WorkflowController.kt:446-447`, `RunDetailView.vue:15,48-49`). While `RunDetailView.vue` currently renders `run.error` and holds `run.result` in reactive state, raw workflow results or exception messages can carry protected output or sensitive strings. Also lacks 0.7.4 governance projection, 0.7.5 attempt timeline, and 0.7.7 authoritative cancellation controls. | **Replace** — Replace raw `WorkflowRunDetail` rendering with safe governed run detail consuming 0.7.4 `GovernanceProjectionView`, 0.7.5 `SemanticTimeline` / `ReconstructionResult`, and 0.7.7 `WorkflowCancellationControlPlane` |
| Workers List (`/workers` -> `WorkerListView`) | `tramai-dashboard/src/main/frontend/src/views/WorkerListView.vue` (`default`) | `GET /workers`, `GET /workers/events` (SSE) (`WorkerController.listWorkers`, `WorkerController.workerEvents`) | Observed ephemeral in-memory registry (`InMemoryWorkerRegistry`, populated only in tests or in-process calls) | None (`WorkerController` unauthenticated) | None | Prototype 0.6.x surface backed by `InMemoryWorkerRegistry`; not connected to 0.7.x sovereign worker lease/status stores (`ApprovedContinuationResumeWorkerStatusStore` / `SovereignOpsAuditOutboxWorkerStatusStore`) and computes relative heartbeat freshness using browser `Date.now()` | **Remove / Demote** — Remove from primary 0.7.0 governance navigation (or gate behind explicit non-governed runtime diagnostics flag) so it cannot be mistaken for governed workload or deployment health |
| Schedules List (`/schedules` -> `ScheduleListView`) | `tramai-dashboard/src/main/frontend/src/views/ScheduleListView.vue` (`default`) | `GET /schedules` (`ScheduleController.listSchedules`) | Observed scheduler store (`WorkflowSchedulerStore.listScheduleStatus()`) | None (`ScheduleController` unauthenticated) | None | Prototype 0.6.x surface; `ScheduleStatusView.toSummary()` in `ScheduleController.kt:125` hardcodes `enabled = true` regardless of actual schedule state (`fabricated` status badge) | **Remove / Demote** — Outside 0.7.0 governance release cut; remove from primary 0.7.8 governed dashboard navigation or mark explicitly as non-governed operational schedule view |
| Audit Log (`/audit` -> `AuditLogView`) | `tramai-dashboard/src/main/frontend/src/views/AuditLogView.vue` (`default`) | `GET /audit` (`AuditController.queryAuditLog`) | Mock / Unconnected in-memory store (`InMemoryAuditLogStore`) | None (`AuditController` unauthenticated) | None | **High Governance Misrepresentation Risk:** `AuditController` reads `InMemoryAuditLogStore` (`tramai-server`), which has **zero production writers** in the repository (only populated in `AuditControllerTest` / `AuditLogStoreTest`). It is completely disconnected from `tramai-security` `AuditStore` (hash-chained audit events), `SovereignAuditOperations`, and 0.7.4 `GovernanceQueryService`. Always renders `"No audit entries."` in production, misleading operators into believing no governance/audit events exist. | **Replace** — Replace completely in 0.7.8d/e with authoritative 0.7.4 `GovernanceQueryService` (`GovernanceProjectionView`) and 0.7.5 `SemanticTimeline` / `EvidenceBackedReconstructor` views |
| Settings (`/settings` -> `SettingsView`) | `tramai-dashboard/src/main/frontend/src/views/SettingsView.vue` (`default`) | `window.__TRAMAI__.features` (injected by `GET /tramai-settings.js`) | Client-side global object | None | UI-only display | Displays placeholder `"API key management will be available in a future update"` (API key management is out of scope and contrary to 0.7.6 OAuth2/JWT operator auth) and dumps `window.__TRAMAI__.features` JSON | **Replace** — Replace with read-only operator session, authentication status, and control-plane endpoint/capability posture diagnostics |
| Sovereign Approval Reviewer Preview (`/tramai/sovereign/reviewer` -> `reviewer-ui.html`) | `tramai-spring-boot-starter-sovereign-ops-rest/src/main/resources/dev/tramai/spring/sovereign/ops/rest/reviewer-ui.html` (`ApprovalReviewerUiController.reviewerPage`) | `GET /tramai/sovereign/approvals`, `POST /tramai/sovereign/approvals/{id}/approve`, `POST /tramai/sovereign/approvals/{id}/deny` | Authoritative (`ApprovalInboxQueryService`, `ApprovalDecisionControlPlane`) | Server-enforced when `tramai.sovereign.ops.security.enabled=true` (OAuth2 JWT `SecurityFilterChain`), but HTML script sends no `Authorization` header | UI disables buttons when `item.status !== 'PENDING'`, while server enforces `OperatorAuthority` (`DECIDE_APPROVAL` + `OperatorApprovalPolicy`) | Script sends dead legacy body fields (`actorId: 'reviewer:local'`, `actorRole`) and lacks bearer token acquisition/injection, failing with `401 Unauthorized` when 0.7.6c security is enabled | **Replace / Consolidate** — Consolidate approval inbox and decision controls into Dashboard 2.0 (0.7.8f) using the typed 0.7.8b control-plane client with proper Bearer token auth and `expectedVersion` handling |

---

## 4. Phase A Authority-Boundary & Security Inspection Findings

Each mandatory inspection question from Phase A is answered below with concrete repository evidence.

### A.1 Does frontend code determine governance decisions locally?
- **Finding:** **NO** in `tramai-dashboard` (because it currently has zero governance screens), and **NO** in `reviewer-ui.html` (which delegates approve/deny to `POST /tramai/sovereign/approvals/{id}/approve|deny`).
- **Evidence:** `tramai-dashboard/src/main/frontend/src/views/*.vue` contain no policy, classification, trust-zone, or candidate-selection code.
- **Guardrail for 0.7.8b–f:** Dashboard 2.0 must never evaluate `WorkloadGovernanceResolver`, `TrustZonePolicy`, `CandidateAuthorization`, `CandidateViability`, or `CandidateSelection` in TypeScript. It must only render pre-computed authoritative projections and decision facts returned by the backend.

### A.2 Does frontend code compute effective policy?
- **Finding:** **NO.**
- **Evidence:** Neither `tramai-dashboard` nor `reviewer-ui.html` inspects `ClassificationRoutingRule` or `TrustZonePolicy`.
- **Backend Gap Identified:** As detailed in `CONTRACT-0.7.8a-HEADLESS-API-MATRIX.md` (B2), 0.7.2 and 0.7.3 policy/selection evaluators (`WorkloadGovernanceResolver`, `effectiveRoutingRules`, `CandidateAuthorization`, `CandidateViability`, `CandidateSelection`) are pure JVM functions in `tramai-security`, and their runtime execution outputs are recorded as audit/governance decision facts (`POLICY_DECISION`, `MODEL_SELECTION`, `DLP_REDACTION`, `APPROVAL_LIFECYCLE`) folded into 0.7.4 `GovernanceProjectionView`. There is no standalone HTTP endpoint exposing static policy configuration or candidate authorization matrices outside of recorded governance evidence.

### A.3 Does frontend code derive authorization or permission from client-controlled state?
- **Finding:** **YES — Two concrete issues identified:**
  1. **Unconditional UI exposure in `tramai-dashboard`:** `DashboardSettingsController.kt:23-37` injects `window.__TRAMAI__.auth = { required, provider }` and `features = { auditLog, workerManagement, scheduleManagement }`, but `App.vue`, `router/index.ts`, and `useApi.ts` never check `auth.required` or operator capabilities.
  2. **Legacy caller-claimed identity in `reviewer-ui.html`:** `reviewer-ui.html:168-173` constructs `body: JSON.stringify({ actorId: 'reviewer:local', actorRole: item?.requiredRole || 'reviewer', ... })`, attempting to assert the required role from client state. (Mitigated on the server by 0.7.6e `ApprovalControlPlaneController.kt:76-122`, which ignores caller-supplied actor fields and requires an authenticated `OperatorAuthority` parameter resolved by `OperatorPrincipalArgumentResolver`.)

### A.4 Does frontend code read or mutate authoritative persistence directly?
- **Finding:** **NO.**
- **Evidence:** The frontend is a browser SPA communicating exclusively over HTTP (`fetch` in `useApi.ts` and `EventSource` in `useSSE.ts`). It has no direct JDBC, filesystem, or in-process store access.

### A.5 Does frontend code treat cached data as authoritative after server-side state changes?
- **Finding:** **PARTIAL RISK identified in existing code:**
  1. `WorkerListView.vue:78-95` mutates its local `workers.value` array incrementally from SSE deltas (`workerOnline`, `workerOffline`) alongside a 15-second `setInterval` poll (`WorkerListView.vue:68`), and computes relative age (`just now`, `Xs ago`) using client-side `Date.now()` against server timestamps (`WorkerListView.vue:53`), which drifts under client/server clock skew.
  2. `reviewer-ui.html:86,127-164` caches `workItems` in memory on `loadInbox()` and reads `item.version` from that in-memory array when clicking Approve/Deny (`const expectedVersion = item?.version ?? 0;`). If `item.version` were missing, `?? 0` would synthesize version `0` (a fabricated precondition). On the server, `ApprovalDecisionControlPlane` rejects stale versions with HTTP `409 Conflict` (`status = "STALE"`, `expectedVersion`, `currentVersion`), and `reviewer-ui.html:184` reloads the inbox after every action.
  - **Guardrail for 0.7.8b:** The typed client must never default a missing version/revision to `0` (`?? 0` is forbidden); it must require an explicit server-supplied `version` / `revision` / `ETag` and surface `409 Conflict` / `412 Precondition Failed` with the server's `currentVersion` / `currentRevision`.

### A.6 Does frontend code conflate external workload observation with TramAI enforcement?
- **Finding:** **YES — Architectural conflation in `tramai-dashboard` & `tramai-server`:**
  1. `WorkflowListView.vue`, `RunHistoryView.vue`, and `RunDetailView.vue` render `WorkflowController` endpoints (`/workflows`, `/workflows/{name}/runs`, `/workflows/{name}/runs/{id}`). In `tramai-server`, `WorkflowController` executes workflows in-memory (`WorkflowRunStore`), optionally attaching a `GovernedRun` if `ServerGovernance` (`tramai.server.governance.workload-id`, etc.) is configured (`WorkflowController.kt:59,258`). However, the HTTP responses (`WorkflowRunSummary`, `WorkflowRunDetail`) do **not** include whether the run was governed (`GovernedRunIdentity`), which `WorkloadDeploymentIdentity` admitted it, or whether governance evidence is `AUTHORITATIVE_TRAMAI` vs `EXTERNAL_RUNTIME` vs ungoverned!
  2. `AuditLogView.vue` renders `GET /audit` (`InMemoryAuditLogStore`), which is completely disconnected from 0.7.4 `GovernanceQueryService` and does not carry `GovernanceProjectionView.sourceCurrency`, `rawCoverage`, `completeness`, or `GovernanceDecisionSummary.provenance` (`AUTHORITATIVE_TRAMAI` vs `EXTERNAL_RUNTIME`).

### A.7 Does frontend code construct governance reasons that are not returned by the backend?
- **Finding:** **YES (in `ScheduleController` / `ScheduleListView` and `AuditLogView`):**
  1. `ScheduleController.kt:125` hardcodes `enabled = true` on every `ScheduleSummary` mapped from `ScheduleStatusView`, and `ScheduleListView.vue:12-14` renders `Enabled` / `Disabled` badges from that fabricated boolean.
  2. `AuditLogView.vue:13` renders `"No audit entries."` when `GET /audit` returns `{ entries: [] }` from the unwired `InMemoryAuditLogStore`, conflating "audit projection not wired / not materialized" with "zero audit events occurred".

### A.8 Does frontend code expose protected payloads through debugging, logs, or default rendering?
- **Finding:** **YES — Concrete risk in `WorkflowController.getRun` + `RunDetailView.vue`:**
  - `WorkflowController.kt:170-177,440-448` (`GET /workflows/{name}/runs/{id}`) serializes `WorkflowRunDetail`, which includes `val result: Any?` (the raw workflow return value) and `val error: String?` (the raw `Throwable.message`, `WorkflowRunStore.kt`).
  - `RunDetailView.vue:15,48-49,69-76` fetches `WorkflowRunDetail` into reactive memory (`run.value = res.data`, exposing `run.value.result` in Vue DevTools / browser memory) and renders `run.error` directly in the DOM (`<p v-if="run.error" class="error-message">Error: {{ run.error }}</p>`).
  - By contrast, the 0.7.1 (`WorkloadExposure`), 0.7.4 (`GovernanceProjectionView`), 0.7.5 (`SemanticTimeline`, `ReconstructionResult`), 0.7.6 (`ApprovalInboxItemResponse`, `ApprovalStatusResponse`, `ApprovalControlPlaneResponse`), and 0.7.7 (`WorkflowCancellationResponse`) models strictly enforce closed allowlists that exclude raw prompts, model responses, tool arguments/results, replay envelopes, resume tokens, and raw exception messages.

---

## 5. Summary of Existing Security & Governance Risks Requiring Closure in 0.7.8

| Existing Risk ID | Severity | Description | Affected Surface / File | Required 0.7.8 Remediation |
|---|---|---|---|---|
| `R-0.7.8a-01` | **HIGH (`SECURITY_BLOCKER`)** | Unauthenticated `tramai-server` routes (`/workflows/**`, `/audit`, `/schedules/**`, `/workers/**`) and `/control-plane/workloads/**` are outside `OperatorAuthenticationAutoConfiguration`'s default `protectedPaths` (`["/tramai/sovereign/**"]`), and `WorkflowController` exposes unauthenticated `DELETE /workflows/{name}/runs/{id}` (in-memory coroutine cancel bypassing 0.7.7 `WorkflowCancellationControlPlane`). Matches Risk F3 in `ACCEPTANCE-0.7.6-SECURITY-RISKS.md`. | `WorkflowController.kt`, `WorkloadControlPlaneController.kt`, `OperatorSecurityProperties.kt` | Dashboard 2.0 must never call `DELETE /workflows/{name}/runs/{id}` (must use `POST /tramai/sovereign/workflows/{workflowName}/runs/{runId}/cancel`). All new 0.7.8 headless HTTP adapters (governance query, timeline, reconstruction, workload inventory) must sit under `/tramai/sovereign/**` (or be enrolled in `OperatorSecurityFilterChain` with required `OperatorCapability` enforcement). |
| `R-0.7.8a-02` | **HIGH (`0.7.8c_f_REQUIRED`)** | `AuditLogView.vue` calls `GET /audit` backed by `InMemoryAuditLogStore`, which has zero production producers and always returns empty in real deployments. | `AuditLogView.vue`, `AuditController.kt`, `InMemoryAuditLogStore.kt` | Replace `/audit` consumption in Dashboard 2.0 with typed HTTP adapters over 0.7.4 `GovernanceQueryService` and 0.7.5 `SemanticTimelineQuery` / `EvidenceBackedReconstructor`. |
| `R-0.7.8a-03` | **HIGH (`SECURITY_BLOCKER`)** | `GET /workflows/{name}/runs/{id}` (`WorkflowRunDetail`) exposes raw `result: Any?` and raw `error: String?` to `RunDetailView.vue`. | `WorkflowController.kt:440-448`, `RunDetailView.vue:15,48-49` | Dashboard 2.0 client (`0.7.8b`) and views (`0.7.8d/e`) must exclude raw `result` and unredacted `error` strings from governed run inspection models, consuming safe allowlisted projections (`GovernanceProjectionView`, `SemanticTimeline`, `ReconstructionResult`). |
| `R-0.7.8a-04` | **MEDIUM (`0.7.8b_REQUIRED`)** | `useApi.ts` supports only unauthenticated `GET`, strips structured error responses (`ProblemDetail`, `ApprovalControlPlaneResponse`, `WorkflowCancellationResponse`), and ignores `ETag` / `If-Match` / `expectedVersion` / `expectedRevision`. | `tramai-dashboard/src/main/frontend/src/composables/useApi.ts` | Replace `useApi.ts` in `0.7.8b` with a typed control-plane client supporting Bearer token injection, `ETag`/`If-Match` and payload version preconditions, and discriminated result/error unions. |
| `R-0.7.8a-05` | **MEDIUM (`0.7.8b_REQUIRED`)** | `tramai-dashboard` has zero frontend unit/contract tests (`package.json` has no test runner; `:tramai-dashboard:test` is `NO-SOURCE`), and `tsconfig.json` references `./tsconfig.node.json` where `tsconfig.node.json` has `"noEmit": true` and lacks `"composite": true` (`TS6306` / `TS6310` when running standalone `tsc -p tsconfig.json --noEmit` because Vite build skips `tsc`). | `tramai-dashboard/src/main/frontend/package.json`, `tsconfig.json`, `tsconfig.node.json`, `tramai-dashboard/build.gradle.kts` | Fix `tsconfig.node.json` project reference settings, add `vue-tsc --noEmit` type-checking and Vitest unit/contract tests in `0.7.8b`, and wire them into Gradle verification. |
| `R-0.7.8a-06` | **LOW (`0.7.8b_REQUIRED`)** | `DashboardSettingsController` interpolates `apiBaseUrl` and `authProvider` into JS without escaping. | `DashboardSettingsController.kt:23-38` | Escape or JSON-serialize configuration values in `DashboardSettingsController` when extending settings in `0.7.8b`. |

---

## 6. Baseline Characterization & Qualification Record (Phase F)

All existing dashboard, control-plane, and server builds and test suites were executed against baseline `26185dc57fe4f2f39a50be1aaf5e6412fbe03ab7`:

| Verification Target | Command | Result | Status |
|---|---|---|---|
| Frontend Vite build & JAR packaging | `./gradlew :tramai-dashboard:buildDashboard :tramai-dashboard:assemble --no-daemon` | `vite v5.4.21 building for production... built in 757ms` (`index.html` + 9 JS/CSS chunks in `build/frontend-dist`); JAR packaged | `VERIFIED` |
| Frontend TypeScript compiler check (`tsc`) | `./tramai-dashboard/.gradle/nodejs/node-v22.12.0-linux-x64/bin/node tramai-dashboard/src/main/frontend/node_modules/typescript/bin/tsc -p tramai-dashboard/src/main/frontend/tsconfig.json --noEmit` | Fails with exit code `2` (`TS6306` & `TS6310` on `tsconfig.json:20` referencing `tsconfig.node.json` which lacks `"composite": true` and sets `"noEmit": true`, undetected by `vite build` because `package.json` `"build"` runs only `vite build` without `tsc` / `vue-tsc`; recorded in `R-0.7.8a-05`) | `VERIFIED` |
| 0.7.1 Workload Control Plane unit & TCK tests | `./gradlew :tramai-control-plane:test --no-daemon` | `BUILD SUCCESSFUL` (all tests in `InMemoryWorkloadRegistrationStoreTckTest`, `WorkloadControlPlaneContractTest`, `WorkloadExposureModelTest`, `WorkloadRegistrationAuthorityTest` passed) | `VERIFIED` |
| `tramai-server` HTTP controller & attribution tests | `./gradlew :tramai-server:test --no-daemon` | `BUILD SUCCESSFUL` (all tests in `WorkloadControlPlaneControllerTest`, `WorkloadPreconditionTest`, `ServerGovernedRunAttributionTest`, `WorkflowControllerTest`, `AuditControllerTest`, `ScheduleControllerTest`, `WorkerControllerTest` passed) | `VERIFIED` |
| 0.7.6 / 0.7.7 Sovereign Ops REST & Security tests | `./gradlew :tramai-spring-boot-starter-sovereign-ops-rest:test --no-daemon` | `BUILD SUCCESSFUL` (all 14 test classes including `ApprovalControlPlaneControllerTest`, `ApprovalInboxControllerTest`, `WorkflowCancellationControlPlaneControllerTest`, `OperatorAuthenticationHttpTest`, `PrivilegedControlBoundaryRestAdversarialTest`, `PrivilegedWorkflowCancellationRestAdversarialTest` passed) | `VERIFIED` |
| Existing frontend test suite (`:tramai-dashboard:test`) | `./gradlew :tramai-dashboard:test --no-daemon` | `:tramai-dashboard:test NO-SOURCE` (no JVM or frontend test runner exists in `tramai-dashboard` at baseline; recorded as gap `R-0.7.8a-05`) | `VERIFIED` |
